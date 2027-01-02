package ru.lastbahmut.campaign.opening;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import ru.lastbahmut.economy.Depot;
import ru.lastbahmut.economy.Depot.Item;
import ru.lastbahmut.economy.Depot.Recipe;

/** A departure owns a single immutable bill. The depot still holds the goods until landing. */
public record Muster(long departure, State state, List<String> roster, boolean dynamic,
                     int groups, int size, int builders, int workers, int drivers,
                     int protectedPeople, int protectedBandages, int protectedMaterials,
                     Map<Recipe,Integer> shifts, List<Crew> crew, List<Lot> lots, List<Cut> cuts) {
    public enum State { RESERVED, LANDED, CANCELLED }
    public enum Role { BUILDER, SOLDIER, MEDIC, WOUNDED, DRIVER }
    public enum Cut { WORKERS, GROUPS }
    public record Crew(long id, Role role) {}
    public record Position(double x, double y, double z) {}
    public record Lot(long id, Item item, int quantity) {}

    public Muster {
        roster = List.copyOf(roster);
        var ordered = new java.util.EnumMap<Recipe, Integer>(Recipe.class);
        ordered.putAll(shifts);
        shifts = java.util.Collections.unmodifiableMap(ordered);
        crew = List.copyOf(crew);
        lots = List.copyOf(lots);
        cuts = List.copyOf(cuts);
        if (departure <= 0 || state == null || roster.isEmpty() || roster.size() > 12
                || roster.stream().distinct().count() != roster.size()
                || roster.stream().anyMatch(id -> id.isBlank() || id.startsWith("@") || id.length() > 128)
                || groups < 1 || groups > 5 || size < 5 || size > 6
                || builders < 2 || builders > 6 || workers < 0 || workers > 16 || drivers < 1 || drivers > 5
                || shifts.entrySet().stream().anyMatch(e -> e.getValue() <= 0 || e.getValue() > e.getKey().team)
                || shifts.values().stream().mapToInt(Integer::intValue).sum() > workers
                || protectedPeople < 0 || protectedBandages < 0 || protectedMaterials < 0
                || crew.size() != groups * size + builders + drivers || crew.size() > 64
                || crew.stream().anyMatch(c -> c.id <= 0 || c.role == null)
                || crew.stream().map(Crew::id).distinct().count() != crew.size()
                || lots.size() > 128 || lots.stream().anyMatch(l -> l.id <= 0 || l.quantity <= 0 || l.item == null)
                || lots.stream().map(Lot::id).distinct().count() != lots.size()
                || lots.stream().map(Lot::item).distinct().count() != lots.size()
                || cuts.stream().distinct().count() != cuts.size())
            throw new IllegalArgumentException("Invalid winter muster");
        for (int i = 0; i < crew.size(); i++) {
            var current = crew.get(i);
            Role expected = i < groups * size ? (i % size == 1 ? Role.MEDIC : Role.SOLDIER)
                    : i < groups * size + builders ? Role.BUILDER : Role.DRIVER;
            int increment = i < groups * size && i % size == 0 ? 2 : 1;
            if (current.role != expected || i > 0 && current.id != crew.get(i-1).id + increment)
                throw new IllegalArgumentException("Invalid crew assignment");
        }
    }

    public int kits() { return groups * size; }
    public int arrows() { return groups * (size / 4) * 24; }
    public List<Long> crates() { return lots.stream().map(Lot::id).toList(); }

    public boolean canPay(Depot depot, long nextId) {
        if (state != State.RESERVED || depot.reserve() < protectedPeople + kits() + workers + builders + drivers
                || depot.get(Item.KIT) < kits() || depot.get(Item.ARROWS) < arrows()
                || !depot.canOpen(builders, drivers, workers, protectedPeople + kits(), protectedBandages, protectedMaterials))
            return false;
        return equals(quote(departure,roster,dynamic,depot,nextId));
    }

    public Muster completed(State result) {
        if (state != State.RESERVED || result == State.RESERVED)
            throw new IllegalStateException("Departure already closed");
        return withState(result);
    }

    public Muster withState(State result) {
        return new Muster(departure, result, roster, dynamic, groups, size, builders, workers, drivers,
                protectedPeople, protectedBandages, protectedMaterials, shifts, crew, lots, cuts);
    }

    public static Muster quote(long departure, List<String> roster, boolean dynamic, Depot depot, long nextId) {
        int players = roster.size();
        int groups = players == 1 ? 1 : players <= 3 ? 2 : players <= 6 ? 3 : players <= 9 ? 4 : 5;
        int size = groups == 2 ? 5 : 6;
        int builders = groups + 1;
        int workers = switch (groups) {
            case 1 -> 4;
            case 2 -> 6;
            case 3 -> 8;
            case 4 -> 12;
            default -> 16;
        };
        int drivers = groups;
        int people = players + 3;
        int bandages = Math.min(players, depot.get(Item.BANDAGE));
        int materials = Math.min(20, depot.get(Item.MATERIAL));
        var cuts = new ArrayList<Cut>();
        int available = depot.reserve() - people - builders - drivers;
        if (available < workers + groups * size) {
            workers = Math.max(0, available - groups * size);
            cuts.add(Cut.WORKERS);
        }
        int affordable = Math.min((available - workers) / size,
                Math.min(depot.get(Item.KIT) / size, depot.get(Item.ARROWS) / (size / 4 * 24)));
        if (affordable < groups) {
            groups = affordable;
            cuts.add(Cut.GROUPS);
        }
        if (groups < 1 || !depot.canOpen(builders, drivers, workers, people + groups * size, bandages, materials))
            throw new IllegalStateException("Insufficient winter reserve");
        var crew = new ArrayList<Crew>();
        for (int group = 0; group < groups; group++) {
            nextId++; // Squad ID precedes its members in Army.
            for (int i = 0; i < size; i++)
                crew.add(new Crew(nextId++, i == 1 ? Role.MEDIC : Role.SOLDIER));
        }
        for (int i = 0; i < builders; i++) crew.add(new Crew(nextId++, Role.BUILDER));
        for (int i = 0; i < drivers; i++) crew.add(new Crew(nextId++, Role.DRIVER));
        var lots = new ArrayList<Lot>();
        for (var item : List.of(Item.KIT, Item.ARROWS, Item.FOOD, Item.BANDAGE, Item.MATERIAL, Item.REPAIR)) {
            int amount = depot.get(item);
            if (item == Item.KIT) amount -= groups * size;
            if (item == Item.ARROWS) amount -= groups * (size / 4) * 24;
            if (amount > 0) lots.add(new Lot(lots.size() + 1L, item, amount));
        }
        return new Muster(departure, State.RESERVED, roster, dynamic, groups, size, builders, workers, drivers,
                people, bandages, materials, depot.openingShifts(workers), crew, lots, cuts);
    }
}
