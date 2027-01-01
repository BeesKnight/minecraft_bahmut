package ru.lastbahmut.voice;

import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;

/** One transient transmitter per speaker. No audio, world references or microphone settings are retained. */
final class RadioState {
    static final long TIMEOUT = TimeUnit.MILLISECONDS.toNanos(600);
    record Transmission(String frequency, UUID stream, long pulse) {}
    private final Set<UUID> connected = ConcurrentHashMap.newKeySet();
    private final ConcurrentHashMap<UUID,Transmission> active = new ConcurrentHashMap<>();

    private final java.util.Map<UUID,Long> sequence=new java.util.HashMap<>();

    synchronized void join(UUID player) { connected.add(player); }
    synchronized void leave(UUID player) {
        sequence.remove(player);
        connected.remove(player);
        active.remove(player);
    }
    synchronized void clear() {
        sequence.clear();
        active.clear();
        connected.clear();
    }

    /** Called with an authenticated Minecraft UUID and a server-assigned frequency. */
    synchronized String press(UUID player, boolean held, String frequency, long pulse, long now) {
        if(!connected.contains(player) || pulse<=sequence.getOrDefault(player,0L))return "";
        sequence.put(player,pulse);
        if (!held || frequency == null || frequency.isBlank()) {
            active.remove(player);
            return "";
        }
        var previous = transmission(player, now);
        if (previous != null && !previous.frequency.equals(frequency)) {
            // Do not switch a sentence to a different audience.
            return "";
        }
        UUID stream = previous == null ? UUID.randomUUID() : previous.stream;
        active.put(player,new Transmission(frequency,stream,now));
        return frequency;
    }

    Transmission transmission(UUID player, long now) {
        Transmission t = active.get(player);
        if (t != null && now - t.pulse >= TIMEOUT) {
            active.remove(player,t);
            return null;
        }
        return t;
    }

    Set<UUID> recipients(UUID sender, Transmission tx, Function<UUID,String> channel) {
        return recipients(sender,tx,channel,(id,freq)->false);
    }

    Set<UUID> recipients(UUID sender, Transmission tx, Function<UUID,String> channel,
                         java.util.function.BiPredicate<UUID,String> station) {
        if (!connected.contains(sender) || tx == null || tx != active.get(sender)
                || !tx.frequency.equals(channel.apply(sender))) return Set.of();
        var result = new java.util.HashSet<UUID>();
        for (UUID id : connected) {
            if (id.equals(sender)) continue;
            String selected = channel.apply(id);
            if (selected == null || selected.isBlank()) continue;
            if (tx.frequency.equals("sos") || tx.frequency.equals(selected) || station.test(id,tx.frequency)) result.add(id);
        }
        return result;
    }
}
