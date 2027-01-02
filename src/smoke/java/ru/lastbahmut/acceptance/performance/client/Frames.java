package ru.lastbahmut.acceptance.performance.client;

import net.minecraft.client.Minecraft;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import net.neoforged.neoforge.common.NeoForge;
import ru.lastbahmut.acceptance.performance.Timings;

@EventBusSubscriber(modid = "lastbahmut", value = Dist.CLIENT)
public final class Frames {
    private static boolean registered;
    private static long start;
    private static long previous;
    private static long first;
    private static int frame;

    private Frames() {}

    @SubscribeEvent
    public static void setup(FMLClientSetupEvent event) {
        if (Timings.enabled()) event.enqueueWork(Frames::register);
    }

    public static void register() {
        if (registered || !Timings.enabled()) return;
        registered = true;
        NeoForge.EVENT_BUS.addListener(Frames::before);
        NeoForge.EVENT_BUS.addListener(Frames::after);
    }

    private static void before(RenderFrameEvent.Pre event) {
        start = System.nanoTime();
    }

    private static void after(RenderFrameEvent.Post event) {
        long end = System.nanoTime();
        if (start == 0) return;
        var client = Minecraft.getInstance();
        if (previous == 0) first = end;
        long interval = previous == 0 ? 0 : end - previous;
        previous = end;
        long tick = client.level == null ? -1 : client.level.getGameTime();
        System.out.println("LB-QA-FRAME " + ++frame + "," + tick + "," + (end - first)
                + "," + (end - start) + "," + interval + "," + client.isWindowActive());
    }
}
