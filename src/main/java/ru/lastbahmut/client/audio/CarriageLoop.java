package ru.lastbahmut.client.audio;

import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.AbstractTickableSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import ru.lastbahmut.LastBahmut;

/** One sound for the listener's own vehicle. Do not start a new pair of hooves on each snapshot. */
final class CarriageLoop extends AbstractTickableSoundInstance {
    private double lastX, lastZ;
    private int moving;
    private boolean leaving;

    CarriageLoop(double x, double z) {
        super(SoundEvent.createVariableRangeEvent(ResourceLocation.fromNamespaceAndPath(LastBahmut.ID,"intro.carriage")),
                SoundSource.NEUTRAL, SoundInstance.createUnseededRandom());
        looping = relative = true;
        attenuation = Attenuation.NONE;
        volume = .02f;
        lastX = x;
        lastZ = z;
    }

    void leave() { leaving = true; }

    @Override public void tick() {
        var rider = Minecraft.getInstance().player;
        if (rider == null) { stop(); return; }
        if (Math.hypot(rider.getX()-lastX, rider.getZ()-lastZ) > .02) moving = 5;
        else if (moving > 0) moving--;
        lastX = rider.getX();
        lastZ = rider.getZ();
        float target = leaving ? 0 : moving == 0 ? .02f : FrontSoundPlayer.speaking() ? .45f : 1f;
        volume += Math.clamp(target - volume, -.08f, .05f);
        if (leaving && volume <= 0) stop();
    }
}
