package ru.lastbahmut.acceptance.performance;

import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

@EventBusSubscriber(modid = "lastbahmut")
public final class Timings {
    private static final boolean ENABLED = Boolean.getBoolean("lastbahmut.acceptance.metrics");
    private static long start;
    private static long previous;

    private Timings() {}

    public static boolean enabled() {
        return ENABLED;
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void before(ServerTickEvent.Pre event) {
        if (ENABLED) start = System.nanoTime();
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void after(ServerTickEvent.Post event) {
        if (!ENABLED || start == 0) return;
        long end = System.nanoTime();
        long interval = previous == 0 ? end - start : end - previous;
        previous = end;
        System.out.println("LB-QA-TICK " + event.getServer().getTickCount() + "," + (end - start) + "," + interval);
    }
}
