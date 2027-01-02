package ru.lastbahmut.client.audio;

import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.sounds.SoundSource;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.level.LevelEvent;
import ru.lastbahmut.voice.VoiceHearing;

/** Temporary attenuation of the Minecraft listener. All writes happen on the client thread. */
public final class BlastHearing {
    private static final HearingEnvelope envelope = new HearingEnvelope();

    private BlastHearing() {}

    public static void register() {
        NeoForge.EVENT_BUS.addListener((RenderFrameEvent.Pre event) -> update());
        // Rendering can be suspended while the sound engine is still running.
        NeoForge.EVENT_BUS.addListener((ClientTickEvent.Post event) -> update());
        NeoForge.EVENT_BUS.addListener((ClientPlayerNetworkEvent.LoggingOut event) -> clear());
        NeoForge.EVENT_BUS.addListener((LevelEvent.Unload event) -> {
            if (event.getLevel().isClientSide()) clear();
        });
    }

    /** Called only for a server-confirmed impact, on the client thread. */
    public static void hit(float intensity) {
        if (Minecraft.getInstance().level != null) envelope.hit(Util.getMillis(), intensity);
    }

    private static void clear() {
        if (!envelope.active()) return;
        envelope.clear();
        apply(1f);
    }

    private static void update() {
        if (envelope.active()) apply(envelope.gain(Util.getMillis()));
    }

    private static void apply(float gain) {
        VoiceHearing.publish(gain);
        var mc = Minecraft.getInstance();
        // Re-read the slider even on the last frame. Never persist or undo a user adjustment.
        // updateSourceVolume(MASTER, 0) stops every channel, so leave a muted engine alone.
        float volume = mc.options.getSoundSourceVolume(SoundSource.MASTER) * gain;
        if (volume > 0) mc.getSoundManager().updateSourceVolume(SoundSource.MASTER, volume);
    }
}
