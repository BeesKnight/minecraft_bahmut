package ru.lastbahmut.network;

import com.google.gson.Gson;
import java.util.UUID;
import java.util.function.BiConsumer;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import ru.lastbahmut.LastBahmut;
import ru.lastbahmut.api.Board;
import ru.lastbahmut.platform.MatchServer;

public final class Link {
    private static final Gson JSON = new Gson();
    // Bound by the physical client only. Never load a Screen on a dedicated server.
    public static BiConsumer<Board, Boolean> receive = (board, open) -> {};
    public static java.util.function.Consumer<String> notice = s -> {};

    private static volatile String current="";
    public record Action(String campaignId, String id, long revision, String command) implements CustomPacketPayload {
        public static final Type<Action> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(LastBahmut.ID, "action"));
        @Override public Type<Action> type() { return TYPE; }
    }
    public record Update(String json, boolean open,String message) implements CustomPacketPayload {
        public static final Type<Update> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(LastBahmut.ID, "update"));
        @Override public Type<Update> type() { return TYPE; }
    }

    public static void register(RegisterPayloadHandlersEvent event) {
        ru.lastbahmut.voice.RadioSwitch.register(event);
        var channel = event.registrar("8-"+ru.lastbahmut.core.BuildIdentity.ID);
        FacilityLink.register(channel);
        channel.playToServer(Action.TYPE, StreamCodec.composite(
                ByteBufCodecs.stringUtf8(36), Action::campaignId,
                ByteBufCodecs.stringUtf8(36), Action::id, ByteBufCodecs.VAR_LONG, Action::revision,
                ByteBufCodecs.stringUtf8(160), Action::command, Action::new), (msg, ctx) -> {
            if (ctx.player() instanceof ServerPlayer player) MatchServer.input(player, msg);
        });
        channel.playToClient(Update.TYPE, StreamCodec.composite(
                ByteBufCodecs.stringUtf8(220000), Update::json, ByteBufCodecs.BOOL, Update::open,
                ByteBufCodecs.stringUtf8(2048),Update::message,Update::new), (msg, ctx) -> {
                    Board incoming=JSON.fromJson(msg.json(), Board.class);
                    current=incoming.campaignId();
                    receive.accept(incoming, msg.open());
                    if (!msg.message().isEmpty()) notice.accept(msg.message());
                });
    }

    public static void command(long revision, String value) {
        PacketDistributor.sendToServer(new Action(current,UUID.randomUUID().toString(), revision, value));
    }

    public static void send(ServerPlayer player, Board view, boolean open) {
        send(player,view,open,"");
    }
    public static void send(ServerPlayer player, Board view, boolean open,String message) {
        PacketDistributor.sendToPlayer(player, new Update(JSON.toJson(view), open,message.substring(0,Math.min(2048,message.length()))));
    }
}
