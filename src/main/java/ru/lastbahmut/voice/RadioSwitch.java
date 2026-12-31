package ru.lastbahmut.voice;

import java.util.UUID;
import java.util.function.Consumer;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import ru.lastbahmut.LastBahmut;
import ru.lastbahmut.platform.MatchServer;

/** Dedicated control messages must not bump game revisions or trigger disk checkpoints. */
public final class RadioSwitch {
    private RadioSwitch() {}
    static final RadioState SERVER = new RadioState();
    static volatile boolean voiceAvailable;
    static volatile boolean requesting;
    static volatile long readyUntil;
    static volatile long releasingUntil;
    private static Consumer<String> onReply = ignored -> {};

    public static void onReply(Consumer<String> listener) { onReply = listener; }
    public static boolean transmitting(UUID player) { return SERVER.transmission(player,System.nanoTime())!=null; }
    public static boolean available() { return voiceAvailable; }
    public static long timeout() { return RadioState.TIMEOUT; }
    public static void acknowledged(long deadline) { readyUntil = deadline; }
    public static void endRelease() { releasingUntil = 0; }
    public static void disconnected() { voiceAvailable = false; endRelease(); }
    public static void reset() { requesting = false; readyUntil = 0; }
    public static Press press(boolean held) {
        requesting = held;
        releasingUntil = held ? 0 : System.nanoTime() + RadioState.TIMEOUT;
        return new Press(held);
    }

    public record Press(boolean held) implements CustomPacketPayload {
        static final Type<Press> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(LastBahmut.ID,"ptt"));
        @Override public Type<Press> type() { return TYPE; }
    }

    private record Reply(String channel) implements CustomPacketPayload {
        static final Type<Reply> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(LastBahmut.ID,"ptt_reply"));
        @Override public Type<Reply> type() { return TYPE; }
    }

    public static void register(RegisterPayloadHandlersEvent event) {
        var network = event.registrar("1");
        network.playToServer(Press.TYPE, StreamCodec.composite(ByteBufCodecs.BOOL, Press::held, Press::new),
            (press, ctx) -> {
                if (!(ctx.player() instanceof ServerPlayer player)) return;
                var id = player.getUUID();
                String selected = SERVER.press(id, press.held(), MatchServer.radio(id), System.nanoTime());
                ctx.reply(new Reply(selected));
            });
        network.playToClient(Reply.TYPE, StreamCodec.composite(ByteBufCodecs.stringUtf8(16), Reply::channel, Reply::new),
            (reply, ctx) -> onReply.accept(reply.channel()));
    }
}
