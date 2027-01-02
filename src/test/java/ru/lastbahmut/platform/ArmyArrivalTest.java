package ru.lastbahmut.platform;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import ru.lastbahmut.arrival.scene.Convoy;
import ru.lastbahmut.arrival.scene.ConvoyRoute;
import ru.lastbahmut.campaign.Campaign;
import ru.lastbahmut.campaign.opening.Muster;
import ru.lastbahmut.core.ArrivalRoute;

import static org.junit.jupiter.api.Assertions.*;

class ArmyArrivalTest {
    private static final long DEPARTURE = 432;

    private static Convoy.Manifest manifest(Muster muster) {
        return new Convoy.Manifest(muster.crew().stream()
                .map(c -> new Convoy.Crew(c.id(), Convoy.Role.valueOf(c.role().name())))
                .toList(), muster.crates());
    }

    private static Map<Long, Muster.Position> positions(Convoy.Delivery delivery) {
        var result = new HashMap<Long, Muster.Position>();
        delivery.crew().forEach((id, p) -> result.put(id, new Muster.Position(p.x(), p.y(), p.z())));
        return result;
    }

    private static final class Yard implements Convoy.World {
        private final ConvoyRoute route;
        private Campaign campaign;
        private boolean ready;
        private int accepted;

        Yard(Campaign campaign) {
            this.campaign = campaign;
            route = ArrivalRoute.winter(campaign.navigation()).orElseThrow();
        }

        public boolean openGate(long id) { return id == DEPARTURE; }
        public boolean move(int tick) { return true; }
        public List<ConvoyRoute.Point> yard() { return route.yard(); }
        public boolean safe(ConvoyRoute.Point p) {
            return campaign.navigation().fits(p.x(), p.y(), p.z(), .35, 2);
        }
        public void cue(Convoy.Cue cue, Set<UUID> present) {}

        public boolean accept(Convoy.Delivery delivery) {
            if (!ready || !manifest(campaign.muster()).equals(delivery.manifest())) return false;
            var locations = positions(delivery);
            if (!campaign.canLand(delivery.departure(), locations)) return false;
            if (!campaign.land(delivery.departure(), locations)) return false;
            accepted++;
            return true;
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 3, 6, 9, 12})
    void winterColumnUsesTheSamePeopleAndCargoAcrossTheLandingCheckpoint(int count) {
        var passengers = new ArrayList<UUID>();
        for (int i = 1; i <= count; i++) passengers.add(new UUID(0, i));
        var roster = passengers.stream().map(UUID::toString).toList();
        var yard = new Yard(Campaign.reserveWinter(DEPARTURE, roster, 1, 4107, true));
        var bill = yard.campaign.muster();
        var manifest = manifest(bill);
        var convoy = Convoy.start(DEPARTURE, passengers, true, manifest);
        assertTrue(yard.route.fits(convoy.wagons().size()));
        assertTrue(yard.route.capacity() >= count + manifest.crew().size());
        var online = Set.copyOf(passengers);
        var players = roster.stream().map(id -> new Campaign.Player(id, 496.5, 113.5, true)).toList();
        var reserved = yard.campaign.save();
        for (int tick = 0; tick < Convoy.LENGTH; tick++) {
            convoy.advance(online, yard);
            yard.campaign.tick(players, List.of());
        }
        assertTrue(convoy.waiting());
        assertEquals(0, yard.campaign.ticks());
        assertEquals(reserved, yard.campaign.save());
        yard.campaign = Campaign.load(reserved);
        convoy = Convoy.restore(convoy.save());
        assertEquals(bill, yard.campaign.muster());
        yard.ready = true;
        convoy.advance(online, yard);
        assertTrue(convoy.done());
        assertEquals(1, yard.accepted);
        assertEquals(0, yard.campaign.ticks());
        var delivery = convoy.delivery();
        assertEquals(online, delivery.players().keySet());
        assertEquals(manifest, delivery.manifest());
        assertEquals(Muster.State.LANDED, yard.campaign.muster().state());
        var locations = positions(delivery);
        var units = yard.campaign.units();
        var staff = yard.campaign.settlement().staff();
        assertEquals(bill.builders() + bill.workers() + bill.drivers(), staff.size());
        var allIds = new java.util.HashSet<Long>();
        for (var unit : units) assertTrue(allIds.add(unit.id()));
        for (var worker : staff) assertTrue(allIds.add(worker.id()));
        for (var crew : bill.crew()) {
            var position = locations.get(crew.id());
            if (crew.role() == Muster.Role.SOLDIER || crew.role() == Muster.Role.MEDIC) {
                var unit = units.stream().filter(u -> u.id() == crew.id()).findFirst().orElseThrow();
                assertEquals(position, new Muster.Position(unit.x(), unit.y(), unit.z()));
            } else {
                var worker = staff.stream().filter(s -> s.id() == crew.id()).findFirst().orElseThrow();
                assertEquals(position, new Muster.Position(worker.x(), worker.y(), worker.z()));
                if (crew.role() == Muster.Role.DRIVER) assertEquals(0L, yard.campaign.driverTrips().get(crew.id()));
            }
        }

        var restored = Campaign.load(yard.campaign.save());
        var before = restored.save();
        assertTrue(restored.land(DEPARTURE, locations));
        assertFalse(restored.land(DEPARTURE + 1, locations));
        assertFalse(restored.cancelDeparture(DEPARTURE));
        var changed = new HashMap<>(locations);
        changed.remove(bill.crew().getFirst().id());
        assertFalse(restored.land(DEPARTURE, changed));
        var first = bill.crew().getFirst().id();
        var p = locations.get(first);
        changed.put(first, new Muster.Position(p.x(), p.y() + 1, p.z()));
        assertFalse(restored.land(DEPARTURE, changed));
        var unpaid = Campaign.load(reserved);
        assertFalse(unpaid.land(DEPARTURE, changed));
        changed.put(first, locations.get(bill.crew().get(1).id()));
        assertFalse(unpaid.land(DEPARTURE, changed));
        assertEquals(reserved, unpaid.save());
        assertEquals(before, restored.save());
        restored.tick(players, List.of());
        assertEquals(1, restored.ticks());
    }
}
