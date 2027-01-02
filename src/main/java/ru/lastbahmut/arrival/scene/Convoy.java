package ru.lastbahmut.arrival.scene;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import ru.lastbahmut.arrival.scene.ConvoyRoute.Point;

/**
 * One server clock for an entire departure. The persisted tick is the last
 * completed frame, never a wall-clock deadline. No battle ticks run here.
 */
public final class Convoy {
    public static final int BOARD = 20, BLAST = 748, ORDER = 900, GATE = 1200, STOP = 1420;
    public static final int LENGTH = 1500, QUICK = 40, TIMEOUT = 200;

    public enum Role { BUILDER, SOLDIER, MEDIC, WOUNDED, DRIVER }
    public enum Stage { BOARDING, FOREST, APPROACH, RADIO, GATES, YARD, COMPLETE }
    public enum Cue { CANNON, BURST, THUNDER, RADIO, WAIT, BLOCKED }
    public enum Kind { PEOPLE, SUPPLIES, AMBULANCE }
    public record Crew(long id, Role role) {
        public Crew { Objects.requireNonNull(role); }
    }

    /** IDs are already reserved by the campaign. This is not a recruitment order. */
    public record Manifest(List<Crew> crew, List<Long> crates) {
        public Manifest {
            crew = List.copyOf(crew);
            crates = List.copyOf(crates);
            if (crew.size() > 64 || crates.size() > 128 ||
                    crew.stream().map(Crew::id).distinct().count() != crew.size() ||
                    crates.stream().distinct().count() != crates.size())
                throw new IllegalArgumentException("Invalid convoy reserve");
        }
    }

    public record Delivery(long departure, Manifest manifest, Map<UUID, Point> players, Map<Long, Point> crew) {
        public Delivery {
            Objects.requireNonNull(manifest);
            players = Map.copyOf(players);
            crew = Map.copyOf(crew);
            var positions = new ArrayList<>(players.values());
            positions.addAll(crew.values());
            for (int i = 0; i < positions.size(); i++)
                if (!separate(positions.subList(0, i), positions.get(i)))
                    throw new IllegalArgumentException("Overlapping yard reservations");
        }
    }
    public record Seat(int wagon, int slot) {}
    public record Wagon(Kind kind, List<Crew> riders, List<Long> cargo, Crew driver) {
        public Wagon {
            riders = List.copyOf(riders);
            cargo = List.copyOf(cargo);
        }
    }

    public record Save(long departure, List<UUID> passengers, boolean full, Manifest manifest,
                       int tick, int waitTicks, boolean gateOpen, Delivery pending, Set<UUID> viewed) {}

    /** A failed frame must be safe to repeat. accept is idempotent by departure ID. */
    public interface World {
        default boolean gateDue(int tick, int wagons) { return tick >= GATE; }
        boolean openGate(long departure);
        boolean move(int tick);
        List<Point> yard();
        boolean safe(Point point);
        boolean accept(Delivery delivery);
        /** Persist the completed frame before its one-shot effects reach any recipient. */
        default void beforeCue(Cue cue) {}
        void cue(Cue cue, Set<UUID> present);
    }

    private final long departure;
    private final List<UUID> passengers;
    private final boolean full;
    private final Manifest manifest;
    private final Map<UUID, Seat> seats = new LinkedHashMap<>();
    private final List<Wagon> wagons = new ArrayList<>();
    private int tick, waitTicks;
    private boolean gateOpen;
    private Delivery pending;
    private Set<UUID> viewed = Set.of();

    public static Convoy start(long departure, List<UUID> passengers, boolean full, Manifest manifest) {
        return new Convoy(departure, passengers, full, manifest);
    }

    private Convoy(long departure, List<UUID> passengers, boolean full, Manifest manifest) {
        this.departure = departure;
        this.passengers = List.copyOf(passengers);
        this.full = full;
        this.manifest = Objects.requireNonNull(manifest);
        if (passengers.isEmpty() || passengers.size() > 12 || new HashSet<>(passengers).size() != passengers.size())
            throw new IllegalArgumentException("Invalid boarding list");
        arrange();
    }

    /** Occupy the front carts with workers, the benches with soldiers and friends, and the rear with freight. */
    private void arrange() {
        var builders = new ArrayList<Crew>();
        var soldiers = new ArrayList<Crew>();
        var patients = new ArrayList<Crew>();
        var drivers = new ArrayList<Crew>();
        for (var c : manifest.crew) switch (c.role) {
            case BUILDER, MEDIC -> builders.add(c);
            case SOLDIER -> soldiers.add(c);
            case WOUNDED -> patients.add(c);
            case DRIVER -> drivers.add(c);
        }
        while (!builders.isEmpty()) wagons.add(new Wagon(Kind.PEOPLE, take(builders, 6), List.of(), null));
        for (int i = 0; i < passengers.size(); i += 4) {
            int n = Math.min(4, passengers.size() - i);
            for (int j = 0; j < n; j++) seats.put(passengers.get(i+j), new Seat(wagons.size(), j));
            wagons.add(new Wagon(Kind.PEOPLE, take(soldiers, 6-n), List.of(), null));
        }
        while (!soldiers.isEmpty()) wagons.add(new Wagon(Kind.PEOPLE, take(soldiers, 6), List.of(), null));
        while (!patients.isEmpty()) wagons.add(new Wagon(Kind.AMBULANCE, take(patients, 3), List.of(), null));
        var cargo = new ArrayList<>(manifest.crates);
        while (!cargo.isEmpty()) wagons.add(new Wagon(Kind.SUPPLIES, List.of(), take(cargo, 12), null));
        if (drivers.size() > wagons.size()) throw new IllegalArgumentException("No cart for driver");
        for (int i = 0; i < drivers.size(); i++) {
            Wagon w = wagons.get(i);
            wagons.set(i, new Wagon(w.kind, w.riders, w.cargo, drivers.get(i)));
        }
    }

    private static <T> List<T> take(List<T> from, int capacity) {
        var part = from.subList(0, Math.min(from.size(), capacity));
        var result = List.copyOf(part);
        part.clear();
        return result;
    }

    public Save save() {
        return new Save(departure, passengers, full, manifest, tick, waitTicks, gateOpen, pending, viewed);
    }

    public static Convoy restore(Save save) {
        var c = start(save.departure, save.passengers, save.full, save.manifest);
        // The gate can already have opened while the next frame is still waiting for its chunks.
        boolean expectedGate = save.full && save.tick >= GATE;
        boolean openedOnApproach = save.full && save.tick >= ORDER && save.tick < GATE && save.gateOpen;
        if (save.tick < 0 || save.tick > c.duration() || save.waitTicks < 0 || save.waitTicks > TIMEOUT ||
                save.tick == c.duration() && (save.pending == null || save.waitTicks != 0) ||
                save.gateOpen != expectedGate && !openedOnApproach ||
                !save.passengers.containsAll(save.viewed) || !save.viewed.isEmpty() && (!save.full || save.tick != LENGTH))
            throw new IllegalArgumentException("Invalid convoy clock");
        if (save.pending != null) {
            var people = save.manifest.crew.stream().map(Crew::id).toList();
            if (save.tick < c.duration()-1 || save.pending.departure != save.departure ||
                    !save.pending.manifest.equals(save.manifest) ||
                    !save.pending.players.keySet().equals(c.seats.keySet()) ||
                    !save.pending.crew.keySet().equals(Set.copyOf(people)))
                throw new IllegalArgumentException("Invalid yard handover");
        }
        c.tick = save.tick;
        c.waitTicks = save.waitTicks;
        c.gateOpen = save.gateOpen;
        c.pending = save.pending;
        c.viewed = Set.copyOf(save.viewed);
        return c;
    }

    public long departure() { return departure; }
    public int tick() { return tick; }
    public boolean full() { return full; }
    public boolean done() { return tick == duration(); }
    public boolean blocked() { return waitTicks == TIMEOUT; }
    public boolean waiting() { return waitTicks > 0; }
    public boolean moving() { return full && tick >= BOARD && tick < STOP && !waiting(); }
    public boolean contains(UUID id) { return seats.containsKey(id); }
    public Map<UUID,Seat> seats() { return Collections.unmodifiableMap(seats); }
    public List<Wagon> wagons() { return Collections.unmodifiableList(wagons); }
    public Set<UUID> viewed() { return viewed; }
    public Delivery delivery() { return done() ? pending : null; }
    public int duration() { return full ? LENGTH : QUICK; }
    public Stage stage() {
        if (done()) return Stage.COMPLETE;
        if (!full || tick < 200) return Stage.BOARDING;
        if (tick < 600) return Stage.FOREST;
        if (tick < ORDER) return Stage.APPROACH;
        if (tick < GATE && !gateOpen) return Stage.RADIO;
        return tick < STOP ? Stage.GATES : Stage.YARD;
    }

    public boolean retry() {
        if (!blocked()) return false;
        waitTicks = 0;
        return true;
    }

    public void advance(Set<UUID> online, World world) {
        if (done() || blocked()) return;
        var present = new LinkedHashSet<>(passengers);
        present.retainAll(online);
        if (present.isEmpty()) return;
        int next = tick + 1;
        if (full && !gateOpen && next > ORDER && (next == GATE || world.gateDue(next, wagons.size()))) {
            gateOpen = world.openGate(departure);
            if (!gateOpen) { hold(world, present); return; }
        }
        if (!world.move(next)) { hold(world, present); return; }
        if (next == duration()) {
            if (pending != null && (!pending.players.values().stream().allMatch(world::safe)
                    || !pending.crew.values().stream().allMatch(world::safe))) pending = null;
            if (pending == null) pending = reserve(world.yard(), world::safe);
            if (pending == null || !world.accept(pending)) {
                hold(world, present);
                return;
            }
            if (full) viewed = Set.copyOf(present);
        }
        waitTicks = 0;
        tick = next;
        if (full) switch (tick) {
            case 286, 373, 514 -> emit(world, Cue.CANNON, present);
            case BLAST -> emit(world, Cue.BURST, present);
            case BLAST+2 -> emit(world, Cue.THUNDER, present);
            case ORDER -> emit(world, Cue.RADIO, present);
        }
    }

    private static void emit(World world, Cue cue, Set<UUID> present) {
        world.beforeCue(cue);
        world.cue(cue, present);
    }

    private void hold(World world, Set<UUID> present) {
        if (++waitTicks == 1) emit(world, Cue.WAIT, present);
        if (blocked()) emit(world, Cue.BLOCKED, present);
    }

    static boolean separate(List<Point> positions, Point candidate) {
        return positions.stream().noneMatch(q ->
                Math.hypot(q.x()-candidate.x(), q.z()-candidate.z()) < .9);
    }

    private Delivery reserve(List<Point> candidates, Predicate<Point> safe) {
        var places = new ArrayList<Point>();
        int count = passengers.size() + manifest.crew.size();
        for (var p : candidates) {
            if (!separate(places, p) || !safe.test(p)) continue;
            places.add(p);
            if (places.size() == count) break;
        }
        if (places.size() < count) return null;
        var positions = places.iterator();
        var players = new LinkedHashMap<UUID,Point>();
        var crew = new LinkedHashMap<Long,Point>();
        passengers.forEach(id -> players.put(id, positions.next()));
        manifest.crew.forEach(c -> crew.put(c.id, positions.next()));
        return new Delivery(departure, manifest, players, crew);
    }
}
