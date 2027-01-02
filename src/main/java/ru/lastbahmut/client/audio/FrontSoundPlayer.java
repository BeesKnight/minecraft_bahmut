package ru.lastbahmut.client.audio;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RegisterClientCommandsEvent;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.level.LevelEvent;
import ru.lastbahmut.LastBahmut;
import ru.lastbahmut.audio.BattleSound;
import ru.lastbahmut.audio.SceneSound;
import ru.lastbahmut.network.AudioLink;

/** Runs exclusively on the main client thread, including the packet callbacks. */
public final class FrontSoundPlayer {
    private FrontSoundPlayer() {}
    private record Echo(long due, BattleSound sound) {}
    private static final List<Echo> echoes = new ArrayList<>();
    private static long orderStart;
    private static RadioOrder take;
    private static CarriageLoop ride;
    private static SoundInstance order;

    public static void register(java.util.function.BooleanSupplier aboard) {
        BlastHearing.register();
        AudioLink.battle = FrontSoundPlayer::schedule;
        AudioLink.scene = FrontSoundPlayer::scene;
        AudioLink.order = FrontSoundPlayer::intro;
        NeoForge.EVENT_BUS.addListener((ClientTickEvent.Post e) -> tick(aboard.getAsBoolean()));
        NeoForge.EVENT_BUS.addListener(FrontSoundPlayer::caption);
        NeoForge.EVENT_BUS.addListener((LevelEvent.Unload e) -> {
            if (e.getLevel().isClientSide()) {
                echoes.clear();
                if (order != null) Minecraft.getInstance().getSoundManager().stop(order);
                order = null;
                take = null;
                if (ride != null) Minecraft.getInstance().getSoundManager().stop(ride);
                ride = null;
            }
        });
        if (Boolean.getBoolean("lastbahmut.audition"))
            NeoForge.EVENT_BUS.addListener(FrontSoundPlayer::audition);
    }

    private static void audition(RegisterClientCommandsEvent e) {
        e.getDispatcher().register(Commands.literal("lbaudio")
                .then(Commands.literal("order").executes(c -> { intro(); return 1; }))
                .then(Commands.literal("distant").executes(c -> { schedule(BattleSound.at(120,0,50,0)); return 1; }))
                .then(Commands.literal("impact").executes(c -> { schedule(BattleSound.at(-4,1,1,6)); return 1; })));
    }

    private static void scene(SceneSound cue) {
        var mc = Minecraft.getInstance();
        if (mc.level==null || mc.player==null || !ru.lastbahmut.client.arrival.ArrivalClient.inScene()) return;
        var listener = mc.gameRenderer.getMainCamera().getPosition();
        double distance = listener.distanceTo(new net.minecraft.world.phys.Vec3(cue.x(),cue.y(),cue.z()));
        if (distance>=cue.radius()) return;
        float gain = (float)(1 - distance/cue.radius()) * (speaking() ? .35f : 1f);
        switch (cue.beat()) {
            case HARNESS -> {
                play(cue,"block.chain.hit",gain*.32f,1.3f);
                play(cue,"entity.horse.breathe",gain*.55f,.94f);
            }
            case AMBULANCE -> {
                play(cue,"entity.horse.gallop",gain*.72f,.88f);
                play(cue,"block.wood.hit",gain*.4f,.55f);
            }
            case HORSE -> play(cue,"entity.horse.angry",gain*.8f,1.12f);
            case GATE -> {
                play(cue,"block.iron_door.open",gain*.88f,.58f);
                play(cue,"block.chain.place",gain*.7f,.63f);
            }
            case BRAKE -> play(cue,"block.wood.hit",gain*.65f,.56f);
            case CARGO -> play(cue,"block.barrel.close",gain*.82f,.7f);
        }
    }

    private static void play(SceneSound cue,String name,float gain,float pitch) {
        Minecraft.getInstance().getSoundManager().play(new SimpleSoundInstance(
                ResourceLocation.withDefaultNamespace(name),SoundSource.NEUTRAL,gain,pitch,
                SoundInstance.createUnseededRandom(),false,0,SoundInstance.Attenuation.NONE,
                cue.x(),cue.y(),cue.z(),false));
    }

    private static void schedule(BattleSound sound) {
        var mc = Minecraft.getInstance();
        if (mc.level == null) return;
        // Nearby shock must always register, even if a salvo has filled the acoustic queue.
        if (sound.shock() > 0) BlastHearing.hit(sound.shock() / 100f);
        long due = mc.level.getGameTime() + sound.delayTicks();
        for (int i = 0; i < echoes.size(); i++) {
            var other = echoes.get(i);
            if (other.due == due && other.sound.azimuth() == sound.azimuth()
                    && other.sound.impact() == sound.impact()) {
                if (sound.distance() < other.sound.distance()) echoes.set(i, new Echo(due, sound));
                return;
            }
        }
        if (echoes.size() < 32) echoes.add(new Echo(due, sound));
        else if (sound.nearby()) {
            for (int i = 0; i < echoes.size(); i++)
                if (!echoes.get(i).sound.nearby()) { echoes.set(i, new Echo(due, sound)); break; }
        }
    }

    private static void tick(boolean aboard) {
        var player = Minecraft.getInstance().player;
        if (ride == null && aboard && player != null) {
            ride = new CarriageLoop(player.getX(), player.getZ());
            Minecraft.getInstance().getSoundManager().play(ride);
        } else if (ride != null && (!aboard || player == null)) {
            ride.leave();
            ride = null;
        }
        if (echoes.isEmpty()) return;
        var mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null) { echoes.clear(); return; }
        var listener = mc.gameRenderer.getMainCamera().getPosition();
        long tick = mc.level.getGameTime();
        echoes.removeIf(e -> {
            if (e.due > tick) return false;
            var s = e.sound;
            var id = !s.nearby() ? resource("battle.distant") : s.impact() ? resource("battle.impact")
                    : SoundEvents.GENERIC_EXPLODE.value().getLocation();
            // The server already applied distance falloff. Only spatialisation is left to OpenAL.
            float gain = s.gain() * (speaking() ? .35f : 1f);
            mc.getSoundManager().play(new SimpleSoundInstance(id, SoundSource.BLOCKS, gain,
                    s.nearby() && !s.impact() ? .65f : 1, SoundInstance.createUnseededRandom(),
                    false, 0, SoundInstance.Attenuation.NONE, listener.x + 8 * s.x(),
                    listener.y, listener.z + 8 * s.z(), false));
            return true;
        });
    }

    private static ResourceLocation resource(String name) {
        return ResourceLocation.fromNamespaceAndPath(LastBahmut.ID, name);
    }

    private static void intro() {
        var mc = Minecraft.getInstance();
        if (mc.level == null || speaking()) return;
        take = RadioOrder.forLanguage(mc.getLanguageManager().getSelected());
        order = new SimpleSoundInstance(resource(take.sound),
                SoundSource.VOICE, 1, 1, SoundInstance.createUnseededRandom(),
                false, 0, SoundInstance.Attenuation.NONE, 0, 0, 0, true);
        orderStart = Util.getMillis();
        mc.getSoundManager().play(order);
    }

    static boolean speaking() {
        return take != null && take.line(Util.getMillis() - orderStart) != 0;
    }

    private static void caption(RenderGuiEvent.Post event) {
        if (take == null) return;
        int lineNumber = take.line(Util.getMillis() - orderStart);
        if (lineNumber == 0) { take = null; return; }
        var mc = Minecraft.getInstance();
        if (mc.screen != null || mc.options.hideGui) return;
        var g = event.getGuiGraphics();
        int center = g.guiWidth() / 2;
        var lines = mc.font.split(Component.translatable("lastbahmut.06.intro.order." + lineNumber),
                Math.min(g.guiWidth() - 36, 320));
        int step = mc.font.lineHeight + 2;
        int y = g.guiHeight() - 56 - lines.size() * step;
        for (var line : lines) {
            int half = mc.font.width(line) / 2;
            g.fill(center - half - 4, y - 2, center + half + 5, y + step - 2, 0xc0181b19);
            g.drawString(mc.font, line, center - half, y, 0xfff8edda);
            y += step;
        }
    }
}
