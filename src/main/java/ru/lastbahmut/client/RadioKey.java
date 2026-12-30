package ru.lastbahmut.client;

import ru.lastbahmut.voice.RadioSwitch;

import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.network.PacketDistributor;
import org.lwjgl.glfw.GLFW;

/** The key changes routing only. The voice client exclusively manages push-to-talk and muting. */
public final class RadioKey {
    private static final KeyMapping KEY = new KeyMapping("key.lastbahmut.radio", GLFW.GLFW_KEY_R, "key.categories.lastbahmut");
    private static boolean pressed;
    private static int refresh;
    private static String tuned = "";
    private static long acknowledgedAt;

    private RadioKey() {}
    public static void register(IEventBus modBus) {
        if (!ModList.get().isLoaded("voicechat")) return;
        modBus.addListener((RegisterKeyMappingsEvent event) -> event.register(KEY));
        RadioSwitch.onReply(frequency -> {
            if (!pressed) {
                if (frequency.isEmpty()) RadioSwitch.endRelease();
                return;
            }
            tuned = frequency;
            acknowledgedAt = System.nanoTime();
            RadioSwitch.acknowledged(tuned.isEmpty() ? acknowledgedAt : acknowledgedAt + RadioSwitch.timeout() / 2);
        });
        NeoForge.EVENT_BUS.addListener((ClientTickEvent.Post event) -> tick());
        NeoForge.EVENT_BUS.addListener((ClientPlayerNetworkEvent.LoggingOut event) -> {
            RadioSwitch.disconnected();
            reset();
        });
        NeoForge.EVENT_BUS.addListener((RenderGuiEvent.Post event) -> {
            var mc = Minecraft.getInstance();
            if (!pressed || mc.options.hideGui || mc.screen != null) return;
            boolean live = !tuned.isEmpty() && System.nanoTime() - acknowledgedAt < RadioSwitch.timeout() / 2;
            String label = live ? "● RADIO  " + tuned.toUpperCase(java.util.Locale.ROOT) : "○ RADIO  —";
            var gui = event.getGuiGraphics();
            int x = (gui.guiWidth()-mc.font.width(label))/2;
            gui.fill(x-4,38,x+mc.font.width(label)+4,53,0xdc101e20);
            gui.drawString(mc.font,label,x,42,live ? 0xff8df5ac : 0xffffb569,false);
        });
    }

    private static void reset() {
        RadioSwitch.reset();
        pressed = false;
        tuned = "";
        refresh = 0;
    }

    private static void tick() {
        var mc = Minecraft.getInstance();
        if (mc.player == null || mc.getConnection() == null) {
            reset();
            return;
        }
        boolean held = mc.screen == null && mc.isWindowActive() && KEY.isDown() && RadioSwitch.available();
        if (!held) {
            if (pressed) {
                PacketDistributor.sendToServer(RadioSwitch.press(false));
            }
            reset();
        } else if (!pressed || --refresh <= 0) {
            pressed = true;
            refresh = 4;
            PacketDistributor.sendToServer(RadioSwitch.press(true));
        }
    }
}
