package ru.lastbahmut.logistics;

import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Each batch has one physical holder. Booking prevents competition, but never moves goods.
 * IDs stay stable through transfers. Split IDs and request IDs must be unique within a campaign.
 */
public final class CargoLedger {
    public enum Kind {
        MEDICINE(16, 1), SHELLS(6, 1), RATIONS(30, 1), STONE(50, 1), ARROWS(128, 1),
        SWORDS(8, 1), ARMOUR(4, 1), SUPPLIES(50, 1), INGOTS(32, 1),
        GUN(1, 8), RADIO(1, 2), MACHINE(1, 6);

        public final int units;
        public final int slots;

        Kind(int units, int slots) {
            this.units = units;
            this.slots = slots;
        }
    }

    public record Batch(String id, Kind kind, int amount, String holder, String booking) {
        public Batch {
            if (id.isBlank() || holder.isBlank() || amount <= 0 || amount > kind.units
                    || (booking != null && booking.isBlank())) throw new IllegalArgumentException("Invalid batch");
        }

        Batch reserve(String token) { return new Batch(id, kind, amount, holder, token); }
        Batch transfer(String to) { return new Batch(id, kind, amount, to, null); }
    }

    public record Request(int units, int slots) {}

    /** Deliver up to target only when confirmed stock falls below the minimum. */
    public static Request request(Kind kind, int minimum, int target, int stock, int inTransit) {
        if (minimum < 0 || target < minimum || stock < 0 || inTransit < 0)
            throw new IllegalArgumentException("Invalid stock threshold");
        long confirmed = (long) stock + inTransit;
        int need = confirmed < minimum ? (int) (target - confirmed) : 0;
        return new Request(need, Math.multiplyExact(Math.ceilDiv(need, kind.units), kind.slots));
    }

    private record Transfer(String id, String from, String to, String booking) {}
    private final Map<String, Batch> batches = new LinkedHashMap<>();
    private final Map<String, Transfer> completed = new LinkedHashMap<>();
    private final Map<String, Integer> capacity = new LinkedHashMap<>();

    public void addHolder(String holder, int slots) {
        if (holder.isBlank() || slots < 0 || capacity.putIfAbsent(holder, slots) != null)
            throw new IllegalArgumentException("Invalid or duplicate holder");
    }

    public int free(String holder) {
        Integer limit = capacity.get(holder);
        if (limit == null) throw new IllegalArgumentException("Unknown holder " + holder);
        for (Batch batch : batches.values()) if (holder.equals(batch.holder)) limit -= batch.kind.slots;
        return limit;
    }

    public List<Batch> contents(String holder) {
        return batches.values().stream().filter(batch -> holder.equals(batch.holder)).toList();
    }

    public Batch get(String id) { return Objects.requireNonNull(batches.get(id), "Missing batch " + id); }

    public void receive(String id, Kind kind, int amount, String holder) {
        Batch batch = new Batch(id, kind, amount, holder, null);
        if (free(holder) < kind.slots || batches.putIfAbsent(id, batch) != null)
            throw new IllegalStateException("Inventory full or duplicate batch " + id);
    }

    /** Replace a booking as a whole. Nothing changes when one requested batch is unavailable. */
    public boolean book(String holder, Collection<String> ids, String token) {
        if (token.isBlank() || !capacity.containsKey(holder)) return false;
        var requested = new HashSet<>(ids);
        if (requested.size() != ids.size()) return false;
        for (String id : requested) {
            Batch b = batches.get(id);
            if (b == null || !holder.equals(b.holder) || (b.booking != null && !token.equals(b.booking)))
                return false;
        }
        batches.replaceAll((id, batch) -> {
            if (!holder.equals(batch.holder)) return batch;
            if (requested.contains(id)) return batch.reserve(token);
            return token.equals(batch.booking) ? batch.reserve(null) : batch;
        });
        return true;
    }

    /** On capture only the still-present stock changes hands. Cargo outside this holder is untouched. */
    public void revokeBookings(String holder) {
        batches.replaceAll((id, batch) -> holder.equals(batch.holder) ? batch.reserve(null) : batch);
    }

    public boolean move(String requestId, String id, String from, String to, String booking) {
        if (requestId.isBlank() || from.equals(to)) return false;
        Transfer transfer = new Transfer(id, from, to, booking);
        if (completed.containsKey(requestId)) return completed.get(requestId).equals(transfer);
        Batch batch = batches.get(id);
        if (batch == null || !from.equals(batch.holder) || !Objects.equals(booking, batch.booking)
                || !capacity.containsKey(to) || free(to) < batch.kind.slots) return false;
        batches.put(id, batch.transfer(to));
        completed.put(requestId, transfer);
        return true;
    }

    /** Withdraw part into a different holder. The remainder keeps its original ID and occupies a full slot. */
    public boolean split(String id, String childId, int amount, String destination) {
        Batch source = batches.get(id);
        if (source == null || source.booking != null || amount <= 0 || amount >= source.amount
                || childId.isBlank() || batches.containsKey(childId) || !capacity.containsKey(destination)
                || free(destination) < source.kind.slots) return false;
        batches.put(childId, new Batch(childId, source.kind, amount, destination, null));
        batches.put(id, new Batch(id, source.kind, source.amount - amount, source.holder, null));
        return true;
    }
}
