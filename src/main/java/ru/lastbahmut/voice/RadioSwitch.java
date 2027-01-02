package ru.lastbahmut.voice;

import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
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
    static final RadioFrames FRAMES=new RadioFrames();
    private record Voice(BooleanSupplier available,BooleanSupplier keyHeld) {}
    private static volatile Voice voice;
    private static volatile long session;
    private static BiConsumer<Long,String> onReply = (pulse,channel) -> {};

    public static void onReply(BiConsumer<Long,String> listener) { onReply = listener; }
    public static boolean transmitting(UUID player) { return SERVER.transmitting(player,System.nanoTime()); }
    public static boolean available() {
        var current=voice;
        return current!=null && current.available.getAsBoolean();
    }
    public static long session() {return session;}
    static synchronized void connected(BooleanSupplier check,BooleanSupplier key) {
        voice=check==null?null:new Voice(check,key);
        FRAMES.reset(keyHeld());
        session++;
    }
    private static boolean keyHeld() {
        var current=voice;
        return current!=null && current.keyHeld.getAsBoolean();
    }
    public static boolean waiting() {return FRAMES.waiting();}
    public record Input(long session,boolean available,boolean waiting) {}
    public static synchronized Input observeInput(boolean inField) {
        // SVC may stop producing microphone callbacks immediately when PTT is released.
        FRAMES.observeInput(inField,keyHeld());
        return new Input(session,available(),FRAMES.waiting());
    }
    public static long timeout() { return RadioState.TIMEOUT; }
    public static void acknowledged(long deadline) {FRAMES.acknowledge(deadline);}
    public static void endRelease() {FRAMES.released();}
    public static void disconnected() {connected(null,null);}
    public static void reset() {FRAMES.release(keyHeld(),System.nanoTime());}
    public static Press press(long pulse,boolean held,boolean interrupted) {
        if(held)FRAMES.press();
        else FRAMES.release(interrupted || keyHeld(),System.nanoTime());
        return new Press(pulse,held);
    }

    public record Press(long pulse,boolean held) implements CustomPacketPayload {
        static final Type<Press> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(LastBahmut.ID,"ptt"));
        @Override public Type<Press> type() { return TYPE; }
    }

    private record Reply(long pulse,String channel) implements CustomPacketPayload {
        static final Type<Reply> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(LastBahmut.ID,"ptt_reply"));
        @Override public Type<Reply> type() { return TYPE; }
    }

    public static void register(RegisterPayloadHandlersEvent event) {
        var network = event.registrar("2");
        network.playToServer(Press.TYPE, StreamCodec.composite(ByteBufCodecs.VAR_LONG, Press::pulse,
                ByteBufCodecs.BOOL, Press::held, Press::new),
            (press, ctx) -> {
                if (!(ctx.player() instanceof ServerPlayer player)) return;
                var id = player.getUUID();
                String selected = SERVER.press(id, press.held(), MatchServer.radio(id), press.pulse(), System.nanoTime());
                ctx.reply(new Reply(press.pulse(),selected));
            });
        network.playToClient(Reply.TYPE, StreamCodec.composite(ByteBufCodecs.VAR_LONG, Reply::pulse,
                ByteBufCodecs.stringUtf8(16), Reply::channel, Reply::new),
            (reply, ctx) -> onReply.accept(reply.pulse(),reply.channel()));
    }
}
