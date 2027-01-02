package ru.lastbahmut.network;

import java.util.function.Consumer;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;
import ru.lastbahmut.LastBahmut;
import ru.lastbahmut.audio.BattleSound;
import ru.lastbahmut.audio.SceneSound;

/** Server-only triggers. No chat, audio samples or client-supplied recipient lists on this channel. */
public final class AudioLink {
    private AudioLink() {}
    public static Consumer<BattleSound> battle = sound -> {};
    public static Runnable order = () -> {};
    public static Consumer<SceneSound> scene = sound -> {};

    private record Report(BattleSound sound) implements CustomPacketPayload {
        static final Type<Report> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(LastBahmut.ID,"report"));
        @Override public Type<Report> type() { return TYPE; }
    }

    private record Cue(SceneSound sound) implements CustomPacketPayload {
        static final Type<Cue> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(LastBahmut.ID,"scene_sound"));
        @Override public Type<Cue> type() { return TYPE; }
    }

    private record Order() implements CustomPacketPayload {
        static final Type<Order> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(LastBahmut.ID,"intro_order"));
        @Override public Type<Order> type() { return TYPE; }
    }

    static void register(PayloadRegistrar channel) {
        channel.playToClient(Report.TYPE, StreamCodec.composite(
                ByteBufCodecs.VAR_INT, (Report report) -> report.sound.azimuth(),
                ByteBufCodecs.VAR_INT, report -> report.sound.distance(),
                ByteBufCodecs.VAR_INT, report -> report.sound.shock(),
                ByteBufCodecs.BOOL, report -> report.sound.impact(),
                (a,d,s,i) -> new Report(new BattleSound(a,d,s,i))), (report, ctx) -> battle.accept(report.sound));
        channel.playToClient(Cue.TYPE, StreamCodec.composite(
                ByteBufCodecs.VAR_INT, (Cue cue) -> cue.sound.beat().ordinal(),
                ByteBufCodecs.DOUBLE, cue -> cue.sound.x(),
                ByteBufCodecs.DOUBLE, cue -> cue.sound.y(),
                ByteBufCodecs.DOUBLE, cue -> cue.sound.z(),
                ByteBufCodecs.VAR_INT, cue -> cue.sound.radius(),
                (beat,x,y,z,radius) -> new Cue(new SceneSound(SceneSound.Beat.values()[beat],x,y,z,radius))),
                (cue,ctx) -> scene.accept(cue.sound));
        channel.playToClient(Order.TYPE, StreamCodec.unit(new Order()), (msg, ctx) -> order.run());
    }

    public static void send(ServerPlayer player, BattleSound sound) {
        PacketDistributor.sendToPlayer(player, new Report(sound));
    }

    public static void scene(ServerPlayer player, SceneSound sound) {
        PacketDistributor.sendToPlayer(player,new Cue(sound));
    }

    public static void intro(ServerPlayer player) {
        PacketDistributor.sendToPlayer(player, new Order());
    }
}
