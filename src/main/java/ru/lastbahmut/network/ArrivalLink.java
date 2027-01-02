package ru.lastbahmut.network;

import com.google.gson.Gson;
import com.google.gson.JsonParseException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.function.BiConsumer;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;
import ru.lastbahmut.LastBahmut;
import ru.lastbahmut.arrival.ArrivalFrame;
import ru.lastbahmut.arrival.ArrivalView;
import ru.lastbahmut.arrival.contract.Contract;
import ru.lastbahmut.core.Requests;
import ru.lastbahmut.platform.MatchServer;

/** Private station documents and convoy frames. The field board has a separate revision. */
public final class ArrivalLink {
    private ArrivalLink() {}

    public enum Transition { STATION, LANDED, CLOSE }
    @FunctionalInterface
    public interface DocumentReceiver {
        void receive(String campaign, ArrivalView view, boolean open);
    }

    public static DocumentReceiver documents = (campaign, view, open) -> {};
    public static BiConsumer<String, ArrivalFrame> frames = (campaign, frame) -> {};
    public static BiConsumer<String, Transition> transitions = (campaign, state) -> {};

    private static final Gson JSON = new Gson();
    private static final WeakHashMap<ServerPlayer, Requests.Window> windows = new WeakHashMap<>();

    private record Document(String campaign, String json, boolean open) implements CustomPacketPayload {
        static final Type<Document> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(LastBahmut.ID, "arrival_document"));
        @Override public Type<Document> type() { return TYPE; }
    }

    private record Frame(String campaign, String json) implements CustomPacketPayload {
        static final Type<Frame> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(LastBahmut.ID, "arrival_frame"));
        @Override public Type<Frame> type() { return TYPE; }
    }

    private record Change(String campaign, String state) implements CustomPacketPayload {
        static final Type<Change> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(LastBahmut.ID, "arrival_state"));
        @Override public Type<Change> type() { return TYPE; }
    }

    private record Input(String campaign, byte[] bytes) implements CustomPacketPayload {
        static final Type<Input> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(LastBahmut.ID, "arrival_input"));
        @Override public Type<Input> type() { return TYPE; }
    }

    static void register(PayloadRegistrar channel) {
        channel.playToClient(Document.TYPE, StreamCodec.composite(
                ByteBufCodecs.stringUtf8(36), Document::campaign,
                ByteBufCodecs.stringUtf8(32000), Document::json,
                ByteBufCodecs.BOOL, Document::open, Document::new), (msg, ctx) -> {
            var view = JSON.fromJson(msg.json(), ArrivalView.class);
            if (ctx.player().getUUID().equals(view.self())) documents.receive(msg.campaign(), view, msg.open());
        });
        channel.playToClient(Frame.TYPE, StreamCodec.composite(
                ByteBufCodecs.stringUtf8(36), Frame::campaign,
                ByteBufCodecs.stringUtf8(512), Frame::json, Frame::new),
                (msg, ctx) -> frames.accept(msg.campaign(), JSON.fromJson(msg.json(), ArrivalFrame.class)));
        channel.playToClient(Change.TYPE, StreamCodec.composite(
                ByteBufCodecs.stringUtf8(36), Change::campaign,
                ByteBufCodecs.stringUtf8(12), Change::state, Change::new),
                (msg, ctx) -> transitions.accept(msg.campaign(), Transition.valueOf(msg.state())));
        channel.playToServer(Input.TYPE, StreamCodec.composite(
                ByteBufCodecs.stringUtf8(36), Input::campaign,
                ByteBufCodecs.byteArray(RequestCodec.LIMIT), Input::bytes, Input::new), (msg, ctx) -> {
            if (ctx.player() instanceof ServerPlayer player && !player.hasDisconnected()) input(player, msg);
        });
    }

    private static void input(ServerPlayer player, Input msg) {
        var window = windows.computeIfAbsent(player, ignored -> new Requests.Window());
        int tick = player.serverLevel().getServer().getTickCount();
        // Limit parsing itself. A later retry with the same ID still reaches the contract journal.
        if (window.check(tick, "arrival", "contract") != Requests.Window.Result.ACCEPT) return;
        var request = RequestCodec.read(msg.bytes());
        if (request == null) {
            player.displayClientMessage(Component.translatable("lastbahmut.02.contract.invalid"), true);
            return;
        }
        MatchServer.arrivalInput(player, msg.campaign(), request);
    }

    static final class RequestCodec {
        static final int LIMIT = 2048;
        private static final Gson JSON = new Gson();

        static Contract.Request read(byte[] bytes) {
            if (bytes.length == 0 || bytes.length > LIMIT) return null;
            try {
                String json = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
                var request = JSON.fromJson(json, Contract.Request.class);
                if (request == null || request.id() == null || request.id().equals(new UUID(0, 0))
                        || request.operation() <= 0 || request.version() < 0 || request.action() == null
                        || request.kit() != null && request.kit().length() > 96) return null;
                return request;
            } catch (CharacterCodingException | JsonParseException | IllegalArgumentException ex) {
                return null;
            }
        }
    }

    public static void request(String campaign, Contract.Request request) {
        var bytes = JSON.toJson(request).getBytes(StandardCharsets.UTF_8);
        PacketDistributor.sendToServer(new Input(campaign, bytes));
    }

    public static void document(ServerPlayer reader, String campaign, ArrivalView view, boolean open) {
        PacketDistributor.sendToPlayer(reader, new Document(campaign, JSON.toJson(view), open));
    }

    public static void frame(ServerPlayer passenger, String campaign, ArrivalFrame frame) {
        PacketDistributor.sendToPlayer(passenger, new Frame(campaign, JSON.toJson(frame)));
    }

    public static void station(ServerPlayer player, String campaign) {
        PacketDistributor.sendToPlayer(player, new Change(campaign, Transition.STATION.name()));
    }

    public static void landed(ServerPlayer player, String campaign) {
        PacketDistributor.sendToPlayer(player, new Change(campaign, Transition.LANDED.name()));
    }

    public static void close(ServerPlayer player, String campaign) {
        PacketDistributor.sendToPlayer(player, new Change(campaign, Transition.CLOSE.name()));
    }
}
