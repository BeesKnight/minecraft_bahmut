package ru.lastbahmut.network;

import com.google.gson.Gson;
import com.google.gson.JsonParseException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;
import org.slf4j.LoggerFactory;
import ru.lastbahmut.LastBahmut;
import ru.lastbahmut.campaign.Chronicle;

/** A finished campaign sends the recipient's filtered replay independently of the live board. */
public final class ReplayLink {
    private static final Gson JSON = new Gson();
    private static final int PART_BYTES = 32 * 1024;
    private static final int MAX_BYTES = 2 * 1024 * 1024;
    private static final long TIMEOUT = TimeUnit.SECONDS.toNanos(30);
    public static BiConsumer<String, Chronicle.PublicReplay> receive = (campaign, replay) -> {};

    private ReplayLink() {}

    private record Part(String campaign, String transfer, int total, int offset, byte[] bytes)
            implements CustomPacketPayload {
        static final Type<Part> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(LastBahmut.ID, "replay"));

        @Override public Type<Part> type() { return TYPE; }
    }

    static void register(PayloadRegistrar channel) {
        channel.playToClient(Part.TYPE, StreamCodec.composite(
                ByteBufCodecs.stringUtf8(36), Part::campaign,
                ByteBufCodecs.stringUtf8(36), Part::transfer,
                ByteBufCodecs.VAR_INT, Part::total,
                ByteBufCodecs.VAR_INT, Part::offset,
                ByteBufCodecs.byteArray(PART_BYTES), Part::bytes, Part::new),
                (part, context) -> accept(part));
    }

    public static void send(ServerPlayer player, String campaignId, Chronicle.PublicReplay replay) {
        if (replay == null || player.isFakePlayer() || player.hasDisconnected()) return;
        byte[] bytes = JSON.toJson(replay).getBytes(StandardCharsets.UTF_8);
        if (bytes.length > MAX_BYTES) {
            LoggerFactory.getLogger(ReplayLink.class).warn("Replay exceeds the {} byte limit: {}", MAX_BYTES, bytes.length);
            return;
        }
        String transfer = UUID.randomUUID().toString();
        for (int offset = 0; offset < bytes.length; offset += PART_BYTES) {
            int end = Math.min(offset + PART_BYTES, bytes.length);
            PacketDistributor.sendToPlayer(player,
                    new Part(campaignId, transfer, bytes.length, offset, Arrays.copyOfRange(bytes, offset, end)));
        }
    }

    // NeoForge dispatches these packets in order on the main client thread.
    private static final class Assembly {
        final String campaign;
        final String transfer;
        final byte[] bytes;
        final long started = System.nanoTime();
        int received;

        Assembly(Part first) {
            campaign = first.campaign();
            transfer = first.transfer();
            bytes = new byte[first.total()];
        }

        boolean matches(Part part) {
            return campaign.equals(part.campaign()) && transfer.equals(part.transfer())
                    && bytes.length == part.total() && received == part.offset();
        }
    }

    private static Assembly pending;

    /** Called on client ticks even when the last part never arrives. */
    public static void tick() {
        if (pending != null && System.nanoTime() - pending.started >= TIMEOUT) reset();
    }

    public static void reset() {
        pending = null;
    }

    private static void accept(Part part) {
        tick();
        if (part.campaign().isBlank() || part.transfer().isBlank()
                || part.total() <= 0 || part.total() > MAX_BYTES
                || part.offset() < 0 || part.offset() >= part.total()
                || part.bytes().length != Math.min(PART_BYTES, part.total() - part.offset())) return;
        if (part.offset() == 0) pending = new Assembly(part);
        if (pending == null || !pending.matches(part)) return;

        System.arraycopy(part.bytes(), 0, pending.bytes, pending.received, part.bytes().length);
        pending.received += part.bytes().length;
        if (pending.received != pending.bytes.length) return;

        byte[] data = pending.bytes;
        reset();
        Chronicle.PublicReplay replay;
        try {
            replay = JSON.fromJson(new String(data, StandardCharsets.UTF_8), Chronicle.PublicReplay.class);
        } catch (JsonParseException | IllegalArgumentException ex) {
            LoggerFactory.getLogger(ReplayLink.class).warn("Invalid replay payload", ex);
            return;
        }
        if (replay != null && replay.initial() != null && replay.changes() != null)
            receive.accept(part.campaign(), replay);
    }
}
