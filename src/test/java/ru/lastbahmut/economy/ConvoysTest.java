package ru.lastbahmut.economy;

import org.junit.jupiter.api.Test;
import ru.lastbahmut.campaign.Profile;
import ru.lastbahmut.maps.BattleMap;
import ru.lastbahmut.military.Army;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ConvoysTest {
    private final BattleMap map = BattleMap.load("long");
    private final Army army = new Army();
    private final Convoys traffic = new Convoys(6);
    private final Depot depot = new Depot(Profile.LONG, 6, 1);
    private final List<String> messages = new ArrayList<>();
    private int now;
    /** A light wagon travels six blocks per second. Allow one tick for rounding
     * when crossing segment boundaries, independently of campaign dimensions. */
    static int lightTrip(int distance) {
        return Math.ceilDiv(distance*Profile.SECOND,6)+1;
    }

    private void run(int ticks) {
        for (int i = 0; i < ticks; i++)
            traffic.tick(++now, map, depot, army, 6, site -> true, messages::add);
    }

    @Test void aLostPickupLeavesStockAtTheProducerButAnInterceptedLoadIsLost() {
        depot.assign("quarry",6);
        for (int i=0;i<600;i++) depot.second(0,site -> true,true);
        int start = depot.get(Depot.Item.STONE), free = depot.reserve();
        traffic.dispatch(map,depot,army,site -> true);
        traffic.dispatch(map,depot,army,site -> true);
        assertEquals(1,traffic.active());
        long first = traffic.view().getFirst().id();
        assertEquals(0,traffic.view().getFirst().boxes());
        traffic.destroy(first,depot,messages::add);
        traffic.destroy(first,depot,messages::add);
        assertTrue(depot.waiting(Depot.Recipe.QUARRY));
        traffic.dispatch(map,depot,army,site -> true);
        run(lightTrip(map.spawn(true).distance(map.point("quarry"))));
        var loaded = traffic.view().getFirst();
        assertEquals(3,loaded.boxes());
        assertFalse(depot.waiting(Depot.Recipe.QUARRY));
        traffic.destroy(loaded.id(),depot,messages::add);
        run(2000);
        assertEquals(free-2,depot.reserve());
        assertEquals(2,traffic.lost(true));
        assertEquals(2,depot.lostDrivers());
        assertEquals(start,depot.get(Depot.Item.STONE));
        traffic.validate(map,depot,true);
    }

    @Test void aClosedBridgeReroutesAnAmmoWagonAndKeepsAUniqueLoad() {
        var bridge=map.point("bridge");
        int destination=map.point("cityStore").z();
        var archerSquad = army.form("a",4,bridge.x()+2,destination,true);
        var archer = army.fighter(archerSquad.members.getLast());
        archer.arrows = 2;
        int stock = depot.get(Depot.Item.ARROWS);
        traffic.dispatch(map,depot,army,site -> true);
        run(800);
        traffic.bridge(map,depot,false,messages::add);
        traffic.dispatch(map,depot,army,site -> true);
        assertEquals(1,traffic.active());
        assertEquals(stock - 22, depot.get(Depot.Item.ARROWS));
        int fork=bridge.x()-map.point("westA").x();
        int loading=Profile.SECOND;
        int atFord=loading+lightTrip(bridge.z()-map.spawn(true).z()+fork);
        run(atFord-now);
        var crossing=traffic.view().getFirst();
        assertEquals(map.point("westA").x(),crossing.x(),.01);
        assertEquals(bridge.z(),crossing.z(),1);
        assertTrue(messages.stream().anyMatch(m -> m.contains("западному броду")));
        int direct=loading+lightTrip(destination-map.spawn(true).z());
        run(direct-now);
        assertEquals(2,archer.arrows);
        int rerouted=loading+lightTrip(destination-map.spawn(true).z()+fork*2);
        run(rerouted-now);
        assertEquals(24,archer.arrows);
        assertEquals(0,traffic.active());
        assertEquals(0,depot.drivers());
        assertEquals(1,traffic.arrivals());
        traffic.validate(map,depot,false);
    }

    @Test void enemyOutsideLoadedChunksCanInterceptAndCutOffReinforcements() {
        var rear=map.spawn(true);
        var hostile = army.form(Army.ENEMY,4,rear.x(),24,true);
        assertNotNull(hostile);
        int before = depot.reserve();
        traffic.reinforcement(map,6);
        run(lightTrip(rear.z()-3));
        assertEquals(0,depot.delivered());
        assertEquals(1,traffic.lost(true));
        assertEquals(before,depot.reserve());
        army.dismiss(hostile);
        traffic.reinforcement(map,6);
        run(lightTrip(rear.z()-3));
        assertEquals(1,depot.delivered());
        assertEquals(before+5,depot.reserve());
    }

    @Test void industrialLossChangesEquipmentButDoesNotDespawnExistingTroops() {
        traffic.mobilize(40);
        assertEquals(0,traffic.weapons());
        traffic.industrial(map,6,1,site -> site.equals("necropolis"));
        assertEquals(1,traffic.active());
        run(lightTrip(map.spawn(false).distance(map.point("necropolis"))));
        assertEquals(24,traffic.strength(1500));
        assertEquals(0,traffic.weapons());
        traffic.industrial(map,6,1,site -> true);
        assertEquals(2,traffic.active());
        var trip = traffic.view().stream().filter(v -> v.cargo().equals("Энергия")).findFirst().orElseThrow();
        traffic.destroy(trip.id(),depot,messages::add);
        run(lightTrip(map.spawn(false).distance(map.point("foundry"))));
        assertEquals(24,traffic.strength(1500));
        assertEquals(16,traffic.weapons());
    }

    @Test void aSecondLossMovesTheSameManifestAndOnlyItsNewRemainderCanBeCollected() {
        int stone=depot.get(Depot.Item.STONE);
        depot.assign("quarry",6);
        for (int i=0;i<600;i++) depot.second(0,site -> true,true);
        traffic.dispatch(map,depot,army,site -> true);
        int pickup=lightTrip(map.spawn(true).distance(map.point("quarry")));
        run(pickup);
        long id=traffic.view().getFirst().id();
        traffic.destroy(id,depot,messages::add);
        var first=traffic.wrecks().getFirst();
        assertTrue(first.cargo().contains("камень × 60"));
        traffic.recover(map,depot,first.x(),first.z());
        int handling=2*Profile.SECOND;
        run(pickup+handling);
        assertTrue(traffic.wrecks().isEmpty());
        traffic.validate(map,depot,true);
        var recovery=traffic.view().getFirst();
        assertTrue(recovery.boxes()>0);
        traffic.destroy(recovery.id(),depot,messages::add);
        var second=traffic.wrecks().getFirst();
        assertEquals(id,second.id());
        assertTrue(second.cargo().contains("камень × 30"));
        traffic.recover(map,depot,second.x(),second.z());
        run(2*pickup+handling);
        assertEquals(stone+30,depot.get(Depot.Item.STONE));
        assertTrue(traffic.wrecks().isEmpty());
        assertEquals(0,traffic.active());
    }

    @Test void salvageFromABrokenReinforcementWagonCannotCreateNewSoldiers() {
        int reserve=depot.reserve(),food=depot.get(Depot.Item.FOOD);
        traffic.reinforcement(map,6);
        traffic.destroy(traffic.view().getFirst().id(),depot,messages::add);
        var site=traffic.wrecks().getFirst();
        assertEquals(map.spawn(true).x(),site.x(),0);
        assertEquals(3,site.z(),0);
        traffic.recover(map,depot,site.x(),site.z());
        run(2*lightTrip(map.spawn(true).z()-3)+2*Profile.SECOND);
        assertEquals(reserve,depot.reserve());
        assertEquals(food+50,depot.get(Depot.Item.FOOD));
        assertEquals(0,depot.delivered());
        assertTrue(traffic.wrecks().isEmpty());
    }
}
