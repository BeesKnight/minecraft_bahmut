package ru.lastbahmut.economy;

import org.junit.jupiter.api.Test;
import com.google.gson.Gson;
import ru.lastbahmut.campaign.Campaign.Player;
import ru.lastbahmut.campaign.Profile;
import ru.lastbahmut.front.Front;
import ru.lastbahmut.maps.BattleMap;
import ru.lastbahmut.military.Army;
import ru.lastbahmut.simulation.Navigation;
import java.util.ArrayList;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;
import static ru.lastbahmut.economy.Trophies.Gun.*;

class SiegeGunTest {
    private static final BattleMap MAP=BattleMap.load("long");
    private static final BattleMap.Point GUN=MAP.point("gunWest"), FLAG=MAP.flags().get(25);
    private static final List<Player> ENGINEER=List.of(new Player("alex",GUN.x()+6,GUN.z(),true));
    private static final List<Player> INSPECTOR=List.of(new Player("alex",FLAG.x(),FLAG.z(),true));
    private static final Gson JSON=new Gson();
    private final Front front=new Front(true,MAP);
    private final Army army=new Army();
    private final List<String> events=new ArrayList<>();
    private Convoys traffic=new Convoys(6);
    private Depot depot=new Depot(Profile.LONG,6,1);
    private long time;
    private boolean engineer=true;

    SiegeGunTest() {
        for(var point:MAP.flags())front.addFlag(point.x(),point.z(),point.z()<4000?Front.HUMAN:Front.MOB);
        front.supply();
        traffic.attach(front,true);
        traffic.logistics(MAP,depot);
    }

    private Trophies site() {return traffic.trophies();}
    private void run(int ticks,List<Player> players,boolean enemy) {
        for(int i=0;i<ticks;i++) {
            for(var p:players)if(p.active())front.present(p.x(),p.z(),true,true);
            if(enemy)front.present(FLAG.x(),FLAG.z(),false,true);
            front.advance(++time,events::add);
            site().gunCrew(id->engineer && id.equals("alex"));
            site().advance(front,MAP,traffic,army,players,events::add);
            traffic.tick(time,MAP,depot,army,6,s->true,events::add);
        }
    }

    private void inspect() {
        run(1300,INSPECTOR,false);
        assertEquals(Front.HUMAN,front.flag(25).owner());
        site().inspect(front,"alex",FLAG.x(),FLAG.z());
        run(300,INSPECTOR,false);
        assertTrue(site().checked(25));
    }

    private void reload() {
        depot=JSON.fromJson(JSON.toJson(depot),Depot.class);
        traffic=JSON.fromJson(JSON.toJson(traffic),Convoys.class);
        traffic.restore(6);
        traffic.attach(front,false);
        traffic.logistics(MAP,depot);
        depot.validate();
        traffic.validate(MAP,depot,true);
    }

    private String order(boolean haul) {
        return site().gun(front,MAP,depot,traffic,"alex",GUN.x()+6,GUN.z(),haul);
    }

    private long dispatch() {
        int reserve=depot.reserve();
        assertTrue(site().gun(front,MAP,depot,traffic,"alex",FLAG.x(),FLAG.z(),true).contains("Обоз"));
        assertEquals(RESERVED,site().gun());
        assertEquals(0,site().gunSeconds());
        assertEquals(reserve-1,depot.reserve());
        assertEquals(1,depot.drivers());
        assertEquals(1,traffic.active());
        return traffic.view().getFirst().id();
    }

    private void arrive() {
        for(int i=0;i<15000 && site().gunSeconds()==0;i++)run(1,List.of(),false);
        assertEquals(20,site().gunSeconds());
        var cart=traffic.view().getFirst();
        assertEquals(0,cart.boxes());
        assertEquals(405,cart.x());
        assertEquals(4200,cart.z());
        assertTrue(cart.cargo().contains("20 с"));
    }

    @Test void eastLoadingBayIsAccessibleFromTheRoad() {
        var nav=new Navigation(MAP);
        for(int x=GUN.x()+8;x<=MAP.point("bridge").x();x++)
            assertTrue(nav.cartFits(x,GUN.z()),"Нет проезда x="+x);
    }

    @Test void aSavedOrderCannotSkipTheRoadOrGiveAwayBothDocumentsAndGun() {
        inspect();
        dispatch();
        var saved=JSON.toJsonTree(traffic).getAsJsonObject();
        var store=saved.getAsJsonObject("trophies");
        store.addProperty("gunTicks",399);
        traffic=JSON.fromJson(saved,Convoys.class);
        assertThrows(IllegalArgumentException.class,this::reload);
        store.addProperty("gunTicks",0);
        store.getAsJsonArray("sites").get(25).getAsJsonObject().addProperty("documentsRead",true);
        traffic=JSON.fromJson(saved,Convoys.class);
        assertThrows(IllegalArgumentException.class,this::reload);
    }

    @Test void onlyAnActiveEngineerCanContinueAfterReload() {
        inspect();
        order(false);
        run(239,ENGINEER,false);
        reload();
        site().advance(front,MAP,traffic,army,ENGINEER,events::add);
        assertEquals(READY,site().gun());
        assertTrue(site().hasCargo(25));
        order(false);
        run(1,List.of(new Player("alex",GUN.x()+6,GUN.z(),false)),false);
        assertEquals(READY,site().gun());
    }

    @Test void theEnvelopeTheCrateAndTheGunCannotBeClaimedTogether() {
        int reserve=depot.reserve();
        run(1300,INSPECTOR,false);
        order(true);
        order(false);
        assertEquals(READY,site().gun());
        site().inspect(front,"alex",FLAG.x(),FLAG.z());
        run(300,INSPECTOR,false);
        assertFalse(site().gunAvailable(front,MAP,FLAG.x(),FLAG.z(),false));
        assertFalse(site().gunAvailable(front,MAP,GUN.x()-9,GUN.z(),true));
        site().mark(front,"commander",FLAG.x(),FLAG.z(),false);
        order(true);
        order(false);
        assertEquals(READY,site().gun());
        site().mark(front,"commander",FLAG.x(),FLAG.z(),false);
        assertEquals(25,site().recoverDocuments(front,FLAG.x(),FLAG.z()));
        reload();
        assertTrue(order(true).contains("Ведомость"));
        assertFalse(site().gunAvailable(front,MAP,GUN.x(),GUN.z(),false));
        assertEquals(reserve,depot.reserve());
        site().salvage(front,MAP,depot,traffic,FLAG.x(),FLAG.z());
        assertEquals(reserve-1,depot.reserve());
        assertEquals(READY,site().gun());
    }

    @Test void ordinaryCrateReservationPrecludesTheGunUntilTheEmptyCartIsLost() {
        inspect();
        site().salvage(front,MAP,depot,traffic,FLAG.x(),FLAG.z());
        order(true);
        order(false);
        assertEquals(READY,site().gun());
        assertEquals(1,traffic.active());
        traffic.destroy(traffic.view().getFirst().id(),depot,events::add);
        assertTrue(site().gunAvailable(front,MAP,GUN.x(),GUN.z(),true));
        assertEquals(1,depot.lostDrivers());
    }

    @Test void aWagonMayBeDestroyedDuringDisassemblyButCannotChargeTheSiteTwice() {
        inspect();
        long id=dispatch();
        assertNull(site().load(front,25,id,true));
        assertEquals(-1,site().recoverDocuments(front,FLAG.x(),FLAG.z()));
        order(true);
        order(false);
        site().salvage(front,MAP,depot,traffic,FLAG.x(),FLAG.z());
        assertEquals(1,traffic.active());
        arrive();
        run(398,List.of(),false);
        assertEquals(1,site().gunSeconds());
        traffic.destroy(id,depot,events::add);
        traffic.destroy(id,depot,events::add);
        reload();
        assertEquals(READY,site().gun());
        assertFalse(site().gunRemoved());
        assertTrue(site().hasCargo(25));
        assertEquals(1,depot.lostDrivers());
        assertTrue(traffic.wrecks().isEmpty());
        assertNotEquals(id,dispatch());
    }

    @Test void loadingIsPermanentButMaterialsOnlyArriveOnceAtTheWarehouse() {
        inspect();
        int stock=depot.get(Depot.Item.MATERIAL),reserve=depot.reserve();
        dispatch();
        run(1500,List.of(),false);
        reload();
        arrive();
        run(398,List.of(),false);
        reload();
        assertEquals(1,site().gunSeconds());
        assertFalse(site().gunRemoved());
        run(1,List.of(),false);
        assertEquals(HAULED,site().gun());
        assertEquals(1,traffic.view().getFirst().boxes());
        assertFalse(site().hasCargo(25));
        assertEquals(stock,depot.get(Depot.Item.MATERIAL));
        run(1300,List.of(),true);
        assertEquals(Front.MOB,front.flag(25).owner());
        reload();
        inspect();
        site().salvage(front,MAP,depot,traffic,FLAG.x(),FLAG.z());
        order(true);
        order(false);
        assertEquals(1,traffic.active());
        assertTrue(site().gunRemoved());
        run(15000,List.of(),false);
        reload();
        assertEquals(stock+50,depot.get(Depot.Item.MATERIAL));
        assertEquals(reserve,depot.reserve());
        assertEquals(0,traffic.active());
        assertEquals(HAULED,site().gun());
    }

    @Test void wreckageContainsOnlyHalfTheLoadAndCannotRestoreAnEmplacement() {
        inspect();
        int stock=depot.get(Depot.Item.MATERIAL);
        long id=dispatch();
        arrive();
        run(399+13000,List.of(),false);
        traffic.destroy(id,depot,events::add);
        reload();
        assertEquals(HAULED,site().gun());
        assertEquals(stock,depot.get(Depot.Item.MATERIAL));
        var wreck=traffic.wrecks().getFirst();
        traffic.recover(MAP,depot,wreck.x(),wreck.z());
        traffic.recover(MAP,depot,wreck.x(),wreck.z());
        assertEquals(1,traffic.active());
        run(3600,List.of(),false);
        reload();
        assertEquals(stock+25,depot.get(Depot.Item.MATERIAL));
        assertTrue(traffic.wrecks().isEmpty());
        assertTrue(site().gunRemoved());
    }

    @Test void leavingOrChangingRoleInterruptsTheConfirmedActionThenTwelveSecondsAreRequired() {
        inspect();
        int stock=depot.get(Depot.Item.MATERIAL),reserve=depot.reserve();
        order(false);
        assertEquals(DISMANTLING,site().gun());
        assertEquals(-1,site().recoverDocuments(front,FLAG.x(),FLAG.z()));
        assertEquals(12,site().gunSeconds());
        run(239,ENGINEER,false);
        run(1,INSPECTOR,false);
        assertEquals(READY,site().gun());
        order(false);
        run(100,ENGINEER,false);
        engineer=false;
        run(1,ENGINEER,false);
        assertEquals(READY,site().gun());
        engineer=true;
        order(false);
        run(120,ENGINEER,false);
        reload();
        assertEquals(6,site().gunSeconds());
        order(true);
        site().salvage(front,MAP,depot,traffic,FLAG.x(),FLAG.z());
        site().mark(front,"commander",FLAG.x(),FLAG.z(),false);
        run(119,ENGINEER,false);
        assertFalse(site().gunRemoved());
        run(1,ENGINEER,false);
        assertEquals(DISABLED,site().gun());
        assertFalse(site().hasCargo(25));
        run(1300,List.of(),true);
        inspect();
        reload();
        assertTrue(site().gunRemoved());
        assertEquals(stock,depot.get(Depot.Item.MATERIAL));
        assertEquals(reserve,depot.reserve());
        assertEquals(0,traffic.active());
    }

    @Test void anUnescortedCrewCannotWorkWhileTheFlagIsBeingTaken() {
        inspect();
        dispatch();
        arrive();
        run(398,List.of(),false);
        run(1,List.of(),true);
        assertEquals(READY,site().gun());
        assertTrue(site().hasCargo(25));
        assertEquals(0,traffic.view().getFirst().boxes());
        assertFalse(site().gunAvailable(front,MAP,GUN.x(),GUN.z(),false));
        reload();
        run(15000,List.of(),false);
        assertEquals(0,depot.drivers());
        assertEquals(0,traffic.active());
        assertTrue(site().gunAvailable(front,MAP,GUN.x(),GUN.z(),false));
    }

    @Test void aCutSupplyLineAndAnEmptyReserveStillAllowAnEngineerToDisableTheGun() {
        inspect();
        assertTrue(depot.enlist(depot.reserve(),false));
        order(true);
        assertEquals(0,traffic.active());
        var road=front.flag(22);
        for(int i=0;i<1300;i++) {
            front.present(road.x,road.z,false,true);
            run(1,List.of(),false);
        }
        assertFalse(front.flag(25).supplied());
        assertFalse(site().gunAvailable(front,MAP,GUN.x(),GUN.z(),true));
        assertTrue(site().gunAvailable(front,MAP,GUN.x(),GUN.z(),false));
        order(false);
        run(240,ENGINEER,false);
        assertEquals(DISABLED,site().gun());
        assertEquals(0,depot.reserve());
    }
}
