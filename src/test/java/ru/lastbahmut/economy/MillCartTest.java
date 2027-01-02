package ru.lastbahmut.economy;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import ru.lastbahmut.api.Facility;
import ru.lastbahmut.campaign.Campaign;
import ru.lastbahmut.maps.BattleMap;
import ru.lastbahmut.maps.Workstations;
import static org.junit.jupiter.api.Assertions.*;
import static ru.lastbahmut.economy.Depot.Item.*;
import static ru.lastbahmut.economy.Depot.Recipe.MILL;
import static ru.lastbahmut.economy.Depot.Recipe.BAKERY;
import static ru.lastbahmut.economy.Depot.Recipe.QUARRY;

class MillCartTest {
    private static final BattleMap MAP=BattleMap.load("long");
    private static long attacker;
    private static String established,rolling,loaded,waiting;

    private static void run(Campaign c,int ticks,int human,int enemy) {
        run(c,ticks,human,enemy,0);
    }

    /** A search shares the frame budget with other traffic. Count only its bounded waiting time separately. */
    private static void run(Campaign c,int ticks,int human,int enemy,long shipment) {
        var friend=human<0?MAP.spawn(true):MAP.flags().get(human);
        var foe=enemy<0?MAP.spawn(false):MAP.flags().get(enemy);
        var party=List.of(new Campaign.Player("manager",friend.x(),friend.z(),true));
        var presence=List.of(new Campaign.Presence(attacker,foe.x(),foe.z(),20));
        int planning=0;
        for(int i=0;i<ticks+planning;i++) {
            c.tick(party,presence);
            if(shipment==0)continue;
            var cart=c.logistics().traffic().collection(MILL,shipment);
            if(cart==null)break;
            assertNotEquals(FirstDelivery.Motion.NO_PATH,cart.motion(),cart::toString);
            if(cart.motion()==FirstDelivery.Motion.CALCULATING)
                assertTrue(++planning<=6000,"Mill wagon exceeded five minutes of route planning");
        }
    }

    private static Depot.Progress flour(Campaign c) { return c.logistics().progress(MILL); }
    private static int stock(Campaign c,Depot.Item item) { return c.logistics().available(0).getOrDefault(item,0); }
    private static Facility.Entry choice(Campaign c) {
        return FacilityBook.book(c,MAP,"mill",true).stream().filter(e->e.id().startsWith("millcart_"))
                .findFirst().orElseThrow();
    }
    private static long request(Campaign c) {
        var action=choice(c);
        assertEquals("",action.lock());
        int reserve=c.reserve();
        assertTrue(FacilityBook.dispatchMill(c,"mill",true,action.id()).contains("выехал"));
        assertEquals(reserve-1,c.reserve());
        assertTrue(flour(c).trip()>0);
        return flour(c).trip();
    }

    @BeforeAll static void prepare() {
        var c=Campaign.start("long",1,6,315);
        assertTrue(c.skipPreparation());
        // Keep one real enemy for the capture tests. Its position comes from the same
        // presence input as a loaded entity, so there is no need to edit flags or timers.
        attacker=c.units().stream().filter(f->!f.human() && !c.isGeneral(f.id()) && !c.isOfficer(f.id())
                && !c.enemyGunners().contains(f.id())).findFirst().orElseThrow().id();
        for(var f:c.units())if(!f.human() && f.id()!=attacker)c.killed(f.id());
        run(c,1900,4,-1);
        run(c,1900,7,-1);
        assertTrue(c.ready("mill"));
        established=c.save();

        assertTrue(c.logistics().deposit(0,Map.of(GRAIN,80)));
        FacilityBook.order(c,MAP,"mill",true,"MILL",3,0,1,1);
        run(c,1,-1,-1);
        assertTrue(flour(c).reserved());
        assertEquals(0,stock(c,GRAIN));
        rolling=c.save();
        var early=Campaign.load(rolling);
        long id=request(early);
        run(early,5000,-1,-1,id);
        assertEquals(0,flour(early).eta());
        assertEquals(0,early.logistics().incoming(0,FLOUR));
        assertTrue(early.convoys().stream().anyMatch(t->t.id()==id && t.boxes()==0 && t.cargo().contains("ждёт")));
        early=Campaign.load(early.save());
        run(early,flour(early).left()*20,-1,-1);
        assertEquals(id,flour(early).trip());
        assertTrue(flour(early).loaded());
        assertEquals(80,early.logistics().incoming(0,FLOUR));
        assertEquals(0,stock(early,FLOUR));
        loaded=early.save();

        run(c,flour(c).left()*20,-1,-1);
        assertEquals(80,flour(c).waiting());
        assertEquals(0,flour(c).trip());
        waiting=c.save();
    }

    @Test void onlyAPaidShiftAndAnAuthorisedOperatorCanCallOneWagon() {
        assertTrue(Workstations.all(MAP).stream().anyMatch(s->s.id().equals("mill")
                && Workstations.at(MAP,s.x(),s.y(),s.z()).equals(s)));
        var empty=Campaign.load(established);
        FacilityBook.order(empty,MAP,"mill",true,"MILL",3,0,1,1);
        run(empty,40,-1,-1);
        assertFalse(choice(empty).lock().isEmpty());
        FacilityBook.dispatchMill(empty,"mill",true,choice(empty).id());
        assertEquals(0,flour(empty).trip());
        var c=Campaign.load(rolling);
        int reserve=c.reserve();
        String old=choice(c).id();
        FacilityBook.dispatchMill(c,"quarry",true,old);
        FacilityBook.dispatchMill(c,"mill",false,old);
        c.pause(true);
        FacilityBook.dispatchMill(c,"mill",true,old);
        c.pause(false);
        assertEquals(reserve,c.reserve());
        long id=request(c);
        c=Campaign.load(c.save());
        FacilityBook.dispatchMill(c,"mill",true,old);
        assertEquals(reserve-1,c.reserve());
        assertEquals(id,flour(c).trip());
        c.destroyConvoy(id);
        assertEquals(0,flour(c).lost());
        assertTrue(c.wrecks().isEmpty());
        FacilityBook.dispatchMill(c,"mill",true,old);
        assertEquals(0,flour(c).trip());
        assertNotEquals(id,request(c));
    }

    @Test void aWagonAlreadyLoadedEscapesCaptureAndFeedsExactlyOneBakeryBatch() {
        var c=Campaign.load(loaded);
        run(c,1300,-1,7);
        assertEquals("mob",c.objectives().get(7).owner());
        assertEquals(0,flour(c).lost());
        c=Campaign.load(c.save());
        run(c,3600,-1,-1,flour(c).trip());
        assertEquals(80,stock(c,FLOUR));
        assertEquals(1,flour(c).rear());
        assertTrue(choice(c).lines().stream().anyMatch(line->line.contains("доставлено 80")));
        int coal=stock(c,COAL);
        FacilityBook.order(c,MAP,"bakery",true,"BAKERY",3,0,1,1);
        run(c,20,-1,-1);
        assertEquals(0,stock(c,FLOUR));
        assertEquals(coal-8,stock(c,COAL));
        int rations=c.rations();
        long eaten=c.foodSpent();
        run(c,12000,-1,-1);
        assertEquals(80,c.rations()-rations+c.foodSpent()-eaten);
        assertEquals(1,c.logistics().progress(BAKERY).rear());
        assertEquals(0,stock(Campaign.load(c.save()),FLOUR));
    }

    @Test void captureBeforePickupWritesOffOnlyTheWaitingBatch() {
        var c=Campaign.load(waiting);
        int reserve=c.reserve();
        long id=request(c);
        run(c,1299,-1,7);
        assertEquals("human",c.objectives().get(7).owner());
        assertEquals(80,flour(c).waiting());
        assertEquals(0,flour(c).lost());
        c=Campaign.load(c.save());
        run(c,1,-1,7);
        assertEquals("mob",c.objectives().get(7).owner());
        assertEquals(1,flour(c).lost());
        assertEquals(0,flour(c).waiting());
        // If the search has yet to move the empty cart, its return leg ends at the depot immediately.
        var empty=c.convoys().stream().filter(t->t.id()==id).findFirst();
        if(empty.isPresent()) {
            assertEquals(0,empty.get().boxes());
            assertTrue(empty.get().cargo().contains("без муки"));
            assertTrue(c.driverTrips().containsValue(id));
        } else {
            assertFalse(c.driverTrips().containsValue(id));
            assertEquals(reserve,c.reserve());
        }
        assertTrue(c.logistics().receiptsAfter(0).stream().noneMatch(r->r.trip()==id));
        c=Campaign.load(c.save());
        run(c,6500,7,-1);
        assertTrue(c.ready("mill"));
        assertFalse(c.driverTrips().containsValue(id));
        assertEquals(1,flour(c).lost());
        assertEquals(0,flour(c).trip());
        assertEquals(0,stock(c,FLOUR));
        assertEquals(0,stock(c,GRAIN));
        assertTrue(choice(c).lines().stream().anyMatch(line->line.contains("потери 1")));
    }

    @Test void theQuarryAndMillCompeteForTheSameLastDriver() {
        var c=Campaign.load(established);
        run(c,10000,8,-1); // The scheduled rear delivery has already arrived.
        assertTrue(c.ready("quarry"));
        assertTrue(c.logistics().deposit(0,Map.of(GRAIN,80)));
        FacilityBook.order(c,MAP,"mill",true,"MILL",3,0,0,3);
        FacilityBook.order(c,MAP,"quarry",true,"QUARRY",6,0,0,1);
        run(c,20,-1,-1);
        while(c.reserve()>1)assertTrue(c.respawn());
        long id=request(c);
        run(c,12040,-1,-1);
        assertEquals(0,c.reserve());
        assertEquals(id,flour(c).trip());
        assertTrue(flour(c).loaded());
        assertEquals(120,c.logistics().progress(QUARRY).waiting());
        assertEquals(0,c.logistics().progress(QUARRY).trip());
        c=Campaign.load(c.save());
        run(c,4800,-1,-1);
        assertEquals(80,stock(c,FLOUR));
        assertTrue(c.logistics().progress(QUARRY).trip()>id);
        assertEquals(0,c.reserve());
    }

    @Test void anEmptyPickupDoesNotReserveTheSameTwoSlotsTwice() {
        var c=Campaign.load(established);
        int store=c.logistics().create(540,125,2);
        assertTrue(store>0);
        assertTrue(c.logistics().deposit(0,Map.of(GRAIN,80)));
        FacilityBook.order(c,MAP,"mill",true,"MILL",3,store,1,1);
        run(c,1,-1,-1);
        long trip=request(c);
        var bay=c.navigation().cartBay(540.5,125.5);
        assertNotNull(bay);
        assertTrue(c.navigation().cartFits(bay.x(),bay.z()));
        run(c,16500,-1,-1,trip);
        assertEquals(0,stock(c,FLOUR));
        assertEquals(80,c.logistics().available(store).get(FLOUR));
        assertEquals(2,Logistics.slots(c.logistics().store(store).goods()));
        var receipt=c.logistics().receiptsAfter(0).stream().filter(r->r.trip()==trip).findFirst().orElseThrow();
        assertEquals(store,receipt.destination());
        assertEquals(2,receipt.boxes());
        assertEquals((int)bay.y(),receipt.y());
        assertTrue(Math.hypot(receipt.x()+.5-bay.x(),receipt.z()+.5-bay.z())<=10);
        assertEquals(0,flour(c).rear());
        assertEquals(0,flour(c).trip());
    }

    @Test void losingOnlyTheSupplyLineKeepsTheFlourAndRestoredRoadDeliversItOnce() {
        var c=Campaign.load(waiting);
        run(c,1300,-1,4);
        assertEquals("human",c.objectives().get(7).owner());
        assertFalse(c.ready("mill"));
        assertEquals(80,flour(c).waiting());
        long trip=flour(c).trip();
        assertTrue(trip>0);
        c=Campaign.load(c.save());
        run(c,8500,4,-1,trip);
        assertTrue(c.ready("mill"));
        assertEquals(1,c.logistics().receiptsAfter(0).stream().filter(r->r.trip()==trip).count());
        assertEquals(1,flour(c).rear());
        assertEquals(0,flour(c).lost());
        assertEquals(80,stock(c,FLOUR));
    }

    @Test void pausingOrStandingDownDoesNotReleaseASecondCartOrRefundSpentGrain() {
        var c=Campaign.load(rolling);
        int reserve=c.reserve();
        long id=request(c);
        run(c,500,-1,-1);
        int z=flour(c).z();
        c.tick(List.of(),List.of());
        assertTrue(c.paused());
        assertEquals(z,flour(c).z());
        c=Campaign.load(c.save());
        run(c,1,-1,-1);
        assertEquals(id,flour(c).trip());
        assertFalse(c.logistics().production(MILL,3,1,1,1));
        var departure=c.convoys().stream().filter(t->t.id()==id).findFirst().orElseThrow();
        assertEquals(0,departure.boxes());
        assertTrue(c.driverTrips().containsValue(id));
        c.workforce("MILL",0);
        c=Campaign.load(c.save());
        assertTrue(c.convoys().contains(departure));
        run(c,1,-1,-1);
        assertEquals(0,flour(c).trip());
        var returning=c.convoys().stream().filter(t->t.id()==id).findFirst();
        if(returning.isPresent()) {
            var cart=returning.get();
            assertEquals(0,cart.boxes());
            assertTrue(cart.cargo().contains("без муки"));
            assertEquals(departure.driverId(),cart.driverId());
            assertTrue(Math.hypot(cart.x()-departure.x(),cart.z()-departure.z())<=.301);
        }
        for(int i=0;i<6000 && c.driverTrips().containsValue(id);i++)run(c,1,-1,-1);
        assertFalse(c.driverTrips().containsValue(id));
        assertTrue(c.logistics().receiptsAfter(0).stream().noneMatch(r->r.trip()==id));
        assertEquals(reserve+3,c.reserve());
        assertTrue(flour(c).reserved());
        assertEquals(0,stock(c,GRAIN));
        assertEquals(0,stock(c,FLOUR));
    }

    @Test void interceptedCargoCanOnlyBeRecoveredAsDamagedGoodsOnce() {
        var c=Campaign.load(loaded);
        run(c,3000,-1,-1);
        long id=flour(c).trip();
        c.destroyConvoy(id);
        c.destroyConvoy(id);
        c=Campaign.load(c.save());
        assertEquals(1,flour(c).lost());
        assertEquals(0,flour(c).rear());
        var wreck=c.wrecks().getFirst();
        assertEquals(id,wreck.id());
        assertEquals(1,wreck.boxes());
        c.salvage("manager",wreck.x(),wreck.z());
        c.salvage("manager",wreck.x(),wreck.z());
        run(c,4000,-1,-1);
        assertEquals(40,stock(c,FLOUR));
        assertTrue(c.wrecks().isEmpty());
        assertEquals(40,stock(Campaign.load(c.save()),FLOUR));
    }
}
