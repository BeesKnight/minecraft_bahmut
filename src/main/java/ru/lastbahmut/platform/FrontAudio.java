package ru.lastbahmut.platform;

import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.registries.DeferredRegister;
import ru.lastbahmut.LastBahmut;
import ru.lastbahmut.audio.BattleSound;
import ru.lastbahmut.network.AudioLink;

/** Shared event names. Individual clients resolve the language of the spoken order. */
public final class FrontAudio {
    private FrontAudio() {}

    public static void register(IEventBus bus) {
        DeferredRegister<SoundEvent> sounds = DeferredRegister.create(Registries.SOUND_EVENT, LastBahmut.ID);
        for (String id : new String[]{"battle.distant", "battle.impact", "intro.carriage", "intro.order_ru", "intro.order_en"})
            sounds.register(id, SoundEvent::createVariableRangeEvent);
        sounds.register(bus);
    }

    /** Called once per passenger by the server's departure timeline. */
    public static void intro(ServerPlayer player) {
        if (!player.hasDisconnected() && !(player instanceof FakePlayer)) AudioLink.intro(player);
    }

    static void artillery(ServerLevel level, double x, double y, double z, int radius) {
        for (var player : level.players()) {
            if (player.hasDisconnected() || player instanceof FakePlayer) continue;
            var sound = BattleSound.at(x - player.getX(), y - player.getEyeY(), z - player.getZ(), radius);
            if (sound != null) AudioLink.send(player, sound);
        }
    }
}
