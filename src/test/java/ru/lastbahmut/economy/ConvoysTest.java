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
        run(1800);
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
        var archerSquad = army.form("a",4,250,1320,true);
        var archer = army.fighter(archerSquad.members.getLast());
        archer.arrows = 2;
        int stock = depot.get(Depot.Item.ARROWS);
        traffic.dispatch(map,depot,army,site -> true);
        run(800);
        traffic.bridge(map,depot,false,messages::add);
        traffic.dispatch(map,depot,army,site -> true);
        assertEquals(1,traffic.active());
        assertEquals(stock - 22, depot.get(Depot.Item.ARROWS));
        run(3500);
        assertEquals(2,archer.arrows);
        run(3000);
        assertEquals(24,archer.arrows);
        assertEquals(0,traffic.active());
        assertEquals(0,depot.drivers());
        assertEquals(1,traffic.arrivals());
        traffic.validate(map,depot,false);
    }

    @Test void enemyOutsideLoadedChunksCanInterceptAndCutOffReinforcements() {
        var hostile = army.form(Army.ENEMY,4,250,24,true);
        assertNotNull(hostile);
        int before = depot.reserve();
        traffic.reinforcement(map,6);
        run(200);
        assertEquals(0,depot.delivered());
        assertEquals(1,traffic.lost(true));
        assertEquals(before,depot.reserve());
        army.dismiss(hostile);
        traffic.reinforcement(map,6);
        run(200);
        assertEquals(1,depot.delivered());
        assertEquals(before+5,depot.reserve());
    }

    @Test void industrialLossChangesEquipmentButDoesNotDespawnExistingTroops() {
        traffic.mobilize(40);
        assertEquals(0,traffic.weapons());
        traffic.industrial(map,6,1,site -> site.equals("necropolis"));
        assertEquals(1,traffic.active());
        run(1500);
        assertEquals(24,traffic.strength(1500));
        assertEquals(0,traffic.weapons());
        traffic.industrial(map,6,1,site -> true);
        assertEquals(2,traffic.active());
        var trip = traffic.view().stream().filter(v -> v.cargo().equals("Энергия")).findFirst().orElseThrow();
        traffic.destroy(trip.id(),depot,messages::add);
        run(1500);
        assertEquals(24,traffic.strength(1500));
        assertEquals(16,traffic.weapons());
    }

    @Test void aSecondLossMovesTheSameManifestAndOnlyItsNewRemainderCanBeCollected() {
        int stone=depot.get(Depot.Item.STONE);
        depot.assign("quarry",6);
        for (int i=0;i<600;i++) depot.second(0,site -> true,true);
        traffic.dispatch(map,depot,army,site -> true);
        run(1800);
        long id=traffic.view().getFirst().id();
        traffic.destroy(id,depot,messages::add);
        var first=traffic.wrecks().getFirst();
        assertTrue(first.cargo().contains("камень × 60"));
        traffic.recover(map,depot,first.x(),first.z());
        run(1850);
        assertTrue(traffic.wrecks().isEmpty());
        traffic.validate(map,depot,true);
        var recovery=traffic.view().getFirst();
        assertTrue(recovery.boxes()>0);
        traffic.destroy(recovery.id(),depot,messages::add);
        var second=traffic.wrecks().getFirst();
        assertEquals(id,second.id());
        assertTrue(second.cargo().contains("камень × 30"));
        traffic.recover(map,depot,second.x(),second.z());
        run(4000);
        assertEquals(stone+30,depot.get(Depot.Item.STONE));
        assertTrue(traffic.wrecks().isEmpty());
        assertEquals(0,traffic.active());
    }

    @Test void salvageFromABrokenReinforcementWagonCannotCreateNewSoldiers() {
        int reserve=depot.reserve(),food=depot.get(Depot.Item.FOOD);
        traffic.reinforcement(map,6);
        traffic.destroy(traffic.view().getFirst().id(),depot,messages::add);
        traffic.recover(map,depot,250,3);
        run(450);
        assertEquals(reserve,depot.reserve());
        assertEquals(food+50,depot.get(Depot.Item.FOOD));
        assertEquals(0,depot.delivered());
        assertTrue(traffic.wrecks().isEmpty());
    }
}
