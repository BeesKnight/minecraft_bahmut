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
    private final java.util.Map<UUID,Long> lastSpeech=new java.util.HashMap<>();

    synchronized void join(UUID player) { connected.add(player); }
    synchronized void leave(UUID player) {
        sequence.remove(player);
        lastSpeech.remove(player);
        connected.remove(player);
        active.remove(player);
    }
    synchronized void clear() {
        sequence.clear();
        lastSpeech.clear();
        active.clear();
        connected.clear();
    }

    /** Called with an authenticated Minecraft UUID and a server-assigned frequency. */
    synchronized String press(UUID player, boolean held, String frequency, long pulse, long now) {
        if(!connected.contains(player) || pulse<=sequence.getOrDefault(player,0L))return "";
        sequence.put(player,pulse);
        if (!held) {
            active.remove(player);
            lastSpeech.remove(player);
            return "";
        }
        var previous = capture(player, now);
        if (frequency == null || frequency.isBlank() || previous != null && !previous.frequency.equals(frequency)) {
            silence(player,previous);
            return "";
        }
        UUID stream = previous == null ? UUID.randomUUID() : previous.stream;
        active.put(player,new Transmission(frequency,stream,now));
        return frequency;
    }

    // Keep cancelling in-flight microphone packets until release or timeout. Dropping the
    // route immediately would hand the end of the sentence to ordinary proximity speech.
    private synchronized void silence(UUID player,Transmission tx) {
        if(tx!=null && active.replace(player,tx,new Transmission("",tx.stream,tx.pulse)))lastSpeech.remove(player);
    }

    synchronized Transmission capture(UUID player,long now) {
        Transmission t=active.get(player);
        if(t!=null && now-t.pulse>=TIMEOUT) {
            active.remove(player);
            lastSpeech.remove(player);
            return null;
        }
        return t;
    }

    Transmission transmission(UUID player,long now) {
        var tx=capture(player,now);
        return tx!=null && !tx.frequency.isEmpty()?tx:null;
    }

    synchronized boolean microphone(UUID player,Transmission tx,long now,boolean hasData) {
        if(tx==null || tx!=transmission(player,now))return false;
        if(hasData)lastSpeech.put(player,now);
        else lastSpeech.remove(player);
        return true;
    }

    synchronized boolean transmitting(UUID player,long now) {
        Long packet=lastSpeech.get(player);
        return packet!=null && now-packet<TIMEOUT && transmission(player,now)!=null;
    }

    Set<UUID> recipients(UUID sender, Transmission tx, Function<UUID,String> channel) {
        return recipients(sender,tx,channel,(id,freq)->false);
    }

    Set<UUID> recipients(UUID sender, Transmission tx, Function<UUID,String> channel,
                         java.util.function.BiPredicate<UUID,String> station) {
        if(!connected.contains(sender) || tx==null || tx!=active.get(sender) || tx.frequency.isEmpty())return Set.of();
        if(!tx.frequency.equals(channel.apply(sender))) {
            silence(sender,tx);
            return Set.of();
        }
        var result = new java.util.HashSet<UUID>();
        for (UUID id : connected) {
            if (id.equals(sender)) continue;
            String selected = channel.apply(id);
            if (selected == null || selected.isBlank()) continue;
            if (tx.frequency.equals("sos") || tx.frequency.equals(selected) || station.test(id,tx.frequency)) result.add(id);
        }
        // Lookup can race a release on the Minecraft thread.
        return active.get(sender)==tx?result:Set.of();
    }
}
