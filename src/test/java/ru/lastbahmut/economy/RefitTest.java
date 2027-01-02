package ru.lastbahmut.economy;

import com.google.gson.JsonParser;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import ru.lastbahmut.campaign.Campaign;
import ru.lastbahmut.campaign.Profile;
import ru.lastbahmut.economy.Depot.Item;
import ru.lastbahmut.front.Front;
import ru.lastbahmut.logistics.Transport;
import ru.lastbahmut.maps.BattleMap;
import ru.lastbahmut.military.Army;

import static org.junit.jupiter.api.Assertions.*;

class RefitTest {
    private final BattleMap map=BattleMap.load("blitz");
    private final Convoys traffic=new Convoys(6);
    private final Depot depot=new Depot(Profile.BLITZ,6,1);
    private final Logistics network=traffic.logistics(map,depot);
    private final Army army=new Army();
    private long time;
    private void run(int ticks) {
        while (ticks-->0) traffic.tick(++time,map,depot,army,6,s->true,m->{});
    }
    private static void run(Campaign c,int ticks) {
        var online=List.of(new Campaign.Player("clerk",250,50,true));
        while (ticks-->0) c.tick(online,List.of());
    }
    private static int send(Logistics l) {
        return l.order(Logistics.Mode.ONCE,0,1,Item.ARROWS,128,128,1,Transport.WAGON,0,
                Logistics.Path.AUTO,null,60,"");
    }

    /** A booked wagon still has no payload. Intercept only after the actual route moves it out of the bay. */
    static long loadedWagon(Campaign c) {
        var l=c.logistics();
        var source=l.store(0);
        for(int tick=0;tick<800;tick++) {
            run(c,1);
            for(var trip:l.trips())if(trip.source()==0 && trip.target()==1 && trip.boxes()==1
                    && Math.hypot(trip.x()-source.x(),trip.z()-source.z())>=3)return trip.id();
        }
        throw new AssertionError("Гружёная повозка не выехала со склада: "+l.orders()+" "+l.trips());
    }
    private Convoys.View ambush() {
        traffic.support(map,6,1,"foundry"::equals);
        var t=traffic.view().getFirst();
        traffic.destroy(t.id(),depot,m->{});
        return traffic.wrecks().getFirst();
    }
    @Test void onlyOneCrewCanClaimEnemyCartAndItsRemainingCargo() {
        var wreck=ambush();
        int reserve=depot.reserve(),kits=depot.get(Item.REPAIR),shells=depot.get(Item.SHELLS);
        assertTrue(network.vehicleAt(wreck.x(),wreck.z()).contains("Трофейная"));
        assertTrue(network.refit(0,wreck.x(),wreck.z()).contains("выехал"));
        assertFalse(network.refit(0,wreck.x(),wreck.z()).contains("выехал"));
        traffic.recover(map,depot,wreck.x(),wreck.z());
        assertEquals(1,traffic.active());
        assertEquals(1,depot.drivers());
        assertEquals(reserve-1,depot.reserve());
        assertEquals(kits-1,depot.get(Item.REPAIR));
        run(6000);
        assertEquals(reserve,depot.reserve());
        assertEquals(0,depot.drivers());
        assertEquals(shells+4,depot.get(Item.SHELLS));
        assertEquals(1,network.wagons(0));
        assertTrue(traffic.wrecks().isEmpty());
        int id=send(network);
        run(20);
        assertEquals(0,network.wagons(0));
        assertTrue(network.trips().getFirst().label().contains("Рама №"+wreck.id()));
        assertTrue(network.manage(id,"cancel"));
        assertEquals(1,network.wagons(0));
        assertEquals(reserve,depot.reserve());
        send(network);
        send(network);
        run(25);
        assertEquals(1,network.trips().stream().filter(v->v.label().contains("Рама")).count());
        run(1800);
        assertEquals(1,network.wagons(0));
        assertEquals(reserve,depot.reserve());
        traffic.validate(map,depot,true);
    }
    @Test void lossOfReplacementDriverDoesNotRestoreOldDriverOrDuplicateManifest() {
        var wreck=ambush();
        int reserve=depot.reserve();
        network.refit(0,wreck.x(),wreck.z());
        long first=traffic.view().getFirst().id();
        traffic.destroy(first,depot,m->{});
        traffic.destroy(first,depot,m->{});
        assertEquals(1,depot.lostDrivers());
        assertEquals(0,depot.drivers());
        assertEquals(List.of(wreck),traffic.wrecks());
        network.refit(0,wreck.x(),wreck.z());
        run(6000);
        assertEquals(1,network.wagons(0));
        assertEquals(reserve-1,depot.reserve());
        assertEquals(1,depot.lostDrivers());
        traffic.validate(map,depot,true);
    }

    @Test void repeatedLossKeepsTheOriginalHullAndOnlyTheNewRemainder() {
        var wreck=ambush();
        int staff=depot.reserve(),arrows=depot.get(Item.ARROWS);
        network.refit(0,wreck.x(),wreck.z());
        run(6000);
        int job=send(network);
        run(100);
        long id=network.trips().getFirst().id();
        network.manage(job,"cancel");
        traffic.destroy(id,depot,m->{});
        var second=traffic.wrecks().getFirst();
        assertNotEquals(wreck.id(),second.id());
        assertEquals(0,network.wagons(0));
        assertTrue(second.cargo().contains("стрелы × 64"));
        assertTrue(network.vehicleAt(second.x(),second.z()).contains("№"+wreck.id()+" "));
        network.refit(0,second.x(),second.z());
        run(1200);
        assertEquals(1,network.wagons(0));
        assertTrue(traffic.wrecks().isEmpty());
        assertEquals(staff-1,depot.reserve());
        assertEquals(arrows-64,depot.get(Item.ARROWS));
        traffic.validate(map,depot,true);
    }
    @Test void failedOrCompetingBookingsCannotConsumePeopleOrKits() {
        var wreck=ambush();
        int reserve=depot.reserve();
        network.withdraw(0,Map.of(Item.REPAIR,depot.get(Item.REPAIR)));
        assertFalse(network.refit(0,wreck.x(),wreck.z()).contains("выехал"));
        assertEquals(reserve,depot.reserve());
        network.deposit(0,Map.of(Item.REPAIR,1));
        traffic.recover(map,depot,wreck.x(),wreck.z());
        assertFalse(network.refit(0,wreck.x(),wreck.z()).contains("выехал"));
        run(6000);
        assertEquals(1,depot.get(Item.REPAIR));
        assertEquals(0,network.wagons(0));
        assertEquals(reserve,depot.reserve());
        traffic.validate(map,depot,true);
    }
    @Test void losingTheFlagAbortsRecoveryAndReturnsExactlyOneKit() {
        var wreck=ambush();
        int kits=depot.get(Item.REPAIR),staff=depot.reserve();
        network.refit(0,wreck.x(),wreck.z());
        run(50);
        var front=new Front(true,map.point("bridge").z());
        for (var p:map.flags()) front.addFlag(p.x(),p.z(),p.z()>400?Front.MOB:Front.HUMAN);
        front.supply();
        traffic.attach(front,true);
        traffic.logistics(map,depot);
        run(1);
        traffic.validate(map,depot,true);
        run(1800);
        assertEquals(kits,depot.get(Item.REPAIR));
        assertEquals(staff,depot.reserve());
        assertEquals(List.of(wreck),traffic.wrecks());
        assertEquals(0,network.wagons(0));
        traffic.validate(map,depot,true);
    }
    @Test void reloadAtInspectionInTransitAndAtTheNextDeparturePreservesOneChassis() {
        var c=Campaign.start("blitz",1,6,12);
        int stock=c.arrows(),staff=c.reserve();
        int job=send(c.logistics());
        long hull=loadedWagon(c);
        c.logistics().manage(job,"cancel");
        c.destroyConvoy(hull);
        var wreck=c.wrecks().getFirst();
        assertTrue(c.logistics().refit(0,wreck.x(),wreck.z()).contains("выехал"));
        run(c,220);
        c=Campaign.load(c.save());
        assertEquals(staff-2,c.reserve());
        assertEquals(1,c.wrecks().size());
        for (int i=0;i<1000 && !c.wrecks().isEmpty();i++) run(c,1);
        assertTrue(c.wrecks().isEmpty());
        c=Campaign.load(c.save());
        run(c,900);
        assertEquals(staff-1,c.reserve());
        assertEquals(stock-64,c.arrows());
        assertEquals(1,c.logistics().wagons(0));
        c=Campaign.load(c.save());
        send(c.logistics());
        loadedWagon(c);
        assertEquals(0,c.logistics().wagons(0));
        c=Campaign.load(c.save());
        var invalid=JsonParser.parseString(c.save()).getAsJsonObject();
        invalid.getAsJsonObject("traffic").getAsJsonObject("network").getAsJsonObject("freight")
                .getAsJsonObject("wagons").addProperty(Long.toString(hull),0);
        assertThrows(IllegalArgumentException.class,()->Campaign.load(invalid.toString()));
        run(c,1600);
        assertEquals(1,c.logistics().wagons(0));
        assertEquals(staff-1,c.reserve());
        assertEquals(128,c.logistics().store(1).goods().get(Item.ARROWS));
    }
}
