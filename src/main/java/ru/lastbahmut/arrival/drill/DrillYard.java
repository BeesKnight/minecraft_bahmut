package ru.lastbahmut.arrival.drill;

import java.util.EnumMap;
import java.util.Map;
import java.util.UUID;

/** A lane is leased exclusively until cancellation, timeout or return of the practice kit. */
public final class DrillYard {
    public record Lease(UUID player, String kit, DrillRound round) {}

    private final Map<DrillRound.Lane,Lease> lanes = new EnumMap<>(DrillRound.Lane.class);

    public Lease current(UUID player) {
        for (Lease lease : lanes.values()) if (lease.player().equals(player)) return lease;
        return null;
    }

    public Lease start(UUID player, String kit, DrillRound.Lane lane) {
        if (player == null || kit == null || kit.isBlank() || lanes.containsKey(lane) || current(player) != null)
            return null;
        var lease = new Lease(player, kit, new DrillRound(lane));
        lanes.put(lane, lease);
        return lease;
    }

    public boolean release(Lease lease) {
        return lease != null && lanes.remove(lease.round().lane(), lease);
    }
}
