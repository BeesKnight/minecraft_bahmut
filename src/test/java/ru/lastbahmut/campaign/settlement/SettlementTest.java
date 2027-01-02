package ru.lastbahmut.campaign.settlement;

import com.google.gson.Gson;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import org.junit.jupiter.api.Test;
import ru.lastbahmut.campaign.Campaign;
import ru.lastbahmut.campaign.Profile;
import ru.lastbahmut.campaign.opening.Muster.Position;
import ru.lastbahmut.economy.Convoys;
import ru.lastbahmut.economy.Depot;
import ru.lastbahmut.economy.Depot.Item;
import ru.lastbahmut.economy.Logistics;
import ru.lastbahmut.maps.BattleMap;
import ru.lastbahmut.medical.Rescue;
import ru.lastbahmut.military.Army;
import ru.lastbahmut.siege.BattleDamage;
import ru.lastbahmut.simulation.Navigation;
import static org.junit.jupiter.api.Assertions.*;

class SettlementTest {
    private static final Gson JSON = new Gson();
    private static final BattleMap MAP = BattleMap.load("long");

    private static final class Scene {
        final Army army = new Army();
        final Depot depot = new Depot(Profile.LONG, 1, 3);
        final Rescue rescue = new Rescue();
        final Logistics stores = new Convoys(1).logistics(MAP, depot);
        Navigation navigation = new Navigation(MAP);
        BattleDamage damage = new BattleDamage();
        Settlement town = new Settlement();
        final List<String> alarms = new ArrayList<>();
        long tick;

        Scene() { this(false); }

        Scene(boolean unloading) {
            depot.staff(army);
            assertTrue(depot.opening(2, 0, 4, 4, 1, 20));
            var home = MAP.spawn(true);
            int x = home.x() + 7, z = home.z() + 34;
            assertTrue(damage.mark(x, z, true, List.of(new BattleDamage.Cell(
                    x, MAP.feet(x,z), z, BattleDamage.Surface.STONE_BRICKS))));
            var staff = new ArrayList<Settlement.Assignment>();
            var positions = new LinkedHashMap<Long, Position>();
            for (int i = 0; i < 6; i++) {
                boolean builder = i < 2;
                String duty = builder ? "builder" : "worker";
                String site = builder ? "gate" : "store";
                long id = army.issueStaff(duty);
                staff.add(new Settlement.Assignment(id, duty, site));
                var store = unloading ? home.offset(0, 0, -4) : MAP.point("store");
                var start = navigation.nearestFree((builder ? x : store.x()) + .5 + id % 5 - 2,
                        (builder ? z - 4 : store.z() + 8) + .5);
                assertNotNull(start);
                positions.put(id, new Position(start.x(), start.y(), start.z()));
            }
            town.open(MAP, staff, positions);
        }

        void advance(int count, boolean threat) {
            for (int i = 0; i < count; i++) {
                navigation.advance();
                town.tick(++tick, MAP, army, depot, rescue, stores, threat, damage, navigation,
                        site -> true, alarms::add);
                rescue.tick(tick, MAP, true, true, army, depot, stores, alarms::add);
            }
            town.validate(tick);
        }
        Settlement.Repair repair() { return town.repairs().getFirst(); }
    }

    @Test void interruptionPreservesTheInvoiceAndTheWorkAcrossReload() {
        var continuous = new Scene();
        var restored = new Scene();
        for (var scene : List.of(continuous, restored)) {
            int material = scene.depot.get(Item.MATERIAL);
            scene.advance(60, false);
            assertEquals(material - 2, scene.depot.get(Item.MATERIAL));
            assertTrue(scene.town.prepaidGate(1));
            int progress = scene.repair().done();
            scene.advance(50, true);
            assertEquals(progress, scene.repair().done());
            assertTrue(scene.town.alarm());
            assertEquals(1, scene.alarms.size());
            assertTrue(scene.town.staff().stream().filter(p -> p.duty().equals("worker"))
                    .allMatch(p -> p.activity() == Settlement.Activity.WORK));
        }
        restored.town = JSON.fromJson(JSON.toJson(restored.town), Settlement.class);
        restored.damage = JSON.fromJson(JSON.toJson(restored.damage), BattleDamage.class);
        restored.navigation = new Navigation(MAP);
        for (var scene : List.of(continuous, restored)) {
            scene.advance(60, false);
            scene.advance(20, true);
            assertEquals(1, scene.alarms.size());
            scene.advance(1000, false);
            assertEquals(2, scene.alarms.size());
            assertEquals(4, scene.repair().timber());
            assertTrue(scene.town.canRestoreGate(1));
            assertFalse(scene.town.restoreGate(scene.damage, 1, false));
            assertTrue(scene.town.restoreGate(scene.damage, 1, true));
            assertFalse(scene.town.restoreGate(scene.damage, 1, true));
        }
        assertEquals(continuous.town.staff(), restored.town.staff());
        assertEquals(continuous.alarms, restored.alarms);
        assertEquals(continuous.depot.get(Item.TIMBER), restored.depot.get(Item.TIMBER));
    }

    @Test void timberShortageStopsOnlyTheSecondStageAndAnEngineerTakesPriority() {
        var scene = new Scene();
        assertTrue(scene.depot.spend(Item.TIMBER, scene.depot.get(Item.TIMBER)));
        scene.advance(300, false);
        assertEquals(300, scene.repair().done());
        assertTrue(scene.repair().blocked());
        assertEquals(0, scene.repair().timber());
        var task = scene.damage.assign(1, "engineer", scene.tick, false);
        assertTrue(scene.stores.deposit(0, java.util.Map.of(Item.TIMBER, 4)));
        scene.advance(100, false);
        assertEquals(300, scene.repair().done());
        assertEquals(4, scene.depot.get(Item.TIMBER));
        scene.damage.interrupt(task);
        scene.advance(400, false);
        assertEquals(0, scene.depot.get(Item.TIMBER));
        assertEquals(900, scene.repair().done());
        assertTrue(scene.town.restoreGate(scene.damage, 1, true));
    }

    @Test void manifestIsUniqueAndSurvivesCampaignCheckpoint() {
        var campaign = Campaign.reserveWinter(9, List.of("player"), 3, 42, true);
        assertTrue(campaign.land(9));
        var roster = campaign.settlement().staff();
        assertEquals(7, roster.size());
        assertEquals(roster.size(), roster.stream().map(Settlement.Person::id).distinct().count());
        var saved = Campaign.load(campaign.save());
        assertEquals(roster, saved.settlement().staff());
        assertTrue(saved.land(9));
        assertEquals(roster, saved.settlement().staff());
    }

    @Test void aLostPatrolCanBeInvestigatedAtItsLastPositionWithoutReissuingTheEvent() {
        var scene = new Scene();
        var home = MAP.spawn(true);
        var squad = scene.army.form("leader", 1, home.x(), home.z(), false);
        var scout = scene.army.lead(squad);
        squad.issue("patrol", home.x(), home.z() + 40, scout);
        var front = new ru.lastbahmut.front.Front(true, MAP);
        for (var flag : MAP.flags()) front.addFlag(flag.x(), flag.z(), ru.lastbahmut.front.Front.HUMAN);
        var withdrawal = new ru.lastbahmut.evacuation.Withdrawal();
        var log = new ru.lastbahmut.campaign.Chronicle();
        log.snapshot(0, List.of(), List.of());
        scene.town.observe(20, MAP, scene.army, front, scene.depot, scene.rescue, scene.stores,
                withdrawal, null, List.of(), log, List.of(), scene.navigation, null);
        scene.army.kill(scout.id, 21, scene.alarms::add);
        scene.town.observe(40, MAP, scene.army, front, scene.depot, scene.rescue, scene.stores,
                withdrawal, null, List.of(), log, List.of(), scene.navigation, null);
        assertEquals(Incidents.Kind.PATROL, scene.town.incidents().active().getFirst().cause().kind());
        var online = List.of(new Campaign.Player("player", home.x() + .5, home.z() + .5, true));
        for (int time : List.of(60, 80)) {
            scene.town.observe(time, MAP, scene.army, front, scene.depot, scene.rescue, scene.stores,
                    withdrawal, null, List.of(), log, online, scene.navigation, null);
        }
        assertTrue(scene.town.incidents().active().isEmpty());
        assertEquals(Incidents.Result.CLEARED, scene.town.incidents().history().getFirst().result());
        assertEquals(1, log.replay().changes().size());
    }

    @Test void eachWarehouseCrewHandlesOnlyOneLoadAndCancellationReleasesItsWorker() {
        var scene = new Scene();
        for (long trip = 1; trip <= 5; trip++) assertFalse(scene.town.unload(trip, 0, 3));
        while (scene.tick < 1200 && scene.town.unloading().getFirst().work() < 30)
            scene.advance(1, true);
        assertEquals(30, scene.town.unloading().getFirst().work());
        assertEquals(0, scene.town.unloading().getLast().work());
        assertEquals(4, scene.town.unloading().stream().mapToLong(Settlement.Unloading::worker)
                .filter(id -> id > 0).distinct().count());
        assertEquals(4, scene.town.busyStorekeepers());
        var stored = JSON.fromJson(JSON.toJson(scene.town), Settlement.class);
        stored.validate(scene.tick, MAP, scene.army);
        assertEquals(scene.town.unloading(), stored.unloading());
        scene.town = stored;
        scene.town.cancelUnloading(2);
        assertEquals(3, scene.town.busyStorekeepers());
        assertFalse(scene.town.unload(5, 0, 3));
        scene.advance(60, true);
        assertTrue(scene.town.unload(1, 0, 3));
        assertTrue(scene.town.unload(5, 0, 3));
        assertTrue(scene.town.unload(3, 0, 3));
        assertTrue(scene.town.unload(4, 0, 3));
        assertTrue(scene.town.unloading().isEmpty());
        assertEquals(0, scene.town.busyStorekeepers());
    }

    @Test void aWoundedSmithIsTreatedDuringAlarmAndWalksToTheWorkshopOnlyAfterDischarge() {
        var scene = new Scene();
        var ward = MAP.point("hospital");
        var group = scene.army.form(Army.GUARD, 1, ward.x(), ward.z(), false);
        var smith = scene.army.lead(group);
        scene.rescue.down(smith, 0, scene.alarms::add);
        scene.army.kill(smith.id, 0, scene.alarms::add);
        scene.rescue.queueHamlet(smith.id, 0, true);
        scene.advance(200, true);
        assertEquals(1, scene.town.hospital().occupied());
        assertFalse(scene.town.smithAvailable(smith.id));
        assertEquals(0, scene.repair().done());
        scene.advance(1050, true);
        assertEquals(1, scene.rescue.saved());
        assertEquals(1, scene.town.staff().stream().filter(p -> p.id() == smith.id).count());
        assertFalse(scene.town.smithAvailable(smith.id));
        scene.advance(1500, false);
        assertTrue(scene.town.smithAvailable(smith.id));
        assertEquals(1, scene.rescue.saved());
    }

    @Test void gateAlarmInterruptsOnlyBuildersDuringAnAdmissionAndAnUnloading() {
        var scene = new Scene(true);
        var ward = MAP.point("hospital");
        var group = scene.army.form(Army.GUARD, 1, ward.x(), ward.z(), false);
        var patient = scene.army.lead(group);
        scene.rescue.down(patient, 0, scene.alarms::add);
        scene.army.kill(patient.id, 0, scene.alarms::add);
        scene.rescue.queueHamlet(patient.id, 0, false);
        assertFalse(scene.town.unload(74, 0, 20));
        while (scene.tick < 1200 && scene.town.unloading().getFirst().work() < 30)
            scene.advance(1, false);
        assertEquals(30, scene.town.unloading().getFirst().work());
        assertEquals(1, scene.town.hospital().occupied());
        assertTrue(scene.repair().done() > 0 && scene.repair().done() < scene.repair().total());
        int repairs = scene.repair().done();
        scene.advance(40, true);
        assertEquals(repairs, scene.repair().done());
        assertEquals(70, scene.town.unloading().getFirst().work());
        assertEquals(1, scene.town.hospital().occupied());
        assertEquals(1, scene.town.lastSignal().id());
        scene.town = JSON.fromJson(JSON.toJson(scene.town), Settlement.class);
        scene.advance(100, true);
        assertEquals(170, scene.town.unloading().getFirst().work());
        assertEquals(repairs, scene.repair().done());
        assertEquals(1, scene.town.lastSignal().id());
        scene.advance(600, false);
        assertEquals(2, scene.town.lastSignal().id());
        assertTrue(scene.town.unload(74, 0, 20));
        assertTrue(scene.repair().done() > repairs, scene.town.staff().toString());
    }
}
