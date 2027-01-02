package ru.lastbahmut.platform;

import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import ru.lastbahmut.arrival.contract.Contract;

/** Short, personal directions at the junctions. No map marker or chat history is needed. */
final class ArrivalGuidance {
    private static final String PREFIX = "lastbahmut.02.station.guide.";
    private static final Map<ServerPlayer, Prompt> shown = new WeakHashMap<>();
    private record Prompt(String step, long tick) {}

    private ArrivalGuidance() {}

    static void tick(ServerPlayer player, Contract.View view, boolean late, boolean landed) {
        var member = view.member(player.getUUID()).orElse(null);
        if (member == null || !player.isAlive() || player.isSpectator()) return;
        String step = step(view, member, late, landed);
        long now = player.serverLevel().getGameTime();
        var last = shown.get(player);
        // Keep the square legible. Never overwrite the result of a range exercise.
        if (player.getX() < -29 || player.getZ() < -24 || player.containerMenu != player.inventoryMenu) return;
        boolean junction = Math.abs(player.getX()) < 8 && player.getZ() >= 8 && player.getZ() <= 34;
        if (last != null && last.step.equals(step) && (!junction || now - last.tick < 240)) return;
        shown.put(player, new Prompt(step, now));
        player.displayClientMessage(Component.translatable(PREFIX + step), true);
    }

    private static String step(Contract.View view, Contract.Member member, boolean late, boolean landed) {
        if (member.kit().isEmpty()) return "kit";
        if (late) return landed ? "late" : "late.wait";
        if (view.remaining() > 0) return "ready";
        return member.signed() ? "board" : "contract";
    }
}
