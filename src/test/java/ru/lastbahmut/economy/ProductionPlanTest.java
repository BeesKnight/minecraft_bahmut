package ru.lastbahmut.economy;

import static org.junit.jupiter.api.Assertions.*;
import static ru.lastbahmut.economy.Depot.Item.*;
import static ru.lastbahmut.economy.Depot.Recipe.*;

import com.google.gson.JsonParser;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import ru.lastbahmut.campaign.Campaign;
import ru.lastbahmut.campaign.Profile;
import ru.lastbahmut.maps.BattleMap;

class ProductionPlanTest {
    private static final String HERO="commander";
    private final BattleMap map=BattleMap.load("long");
    private Campaign c=Campaign.start("long",1,1,7);

    private void run(int ticks,int post) { run(ticks,post,0); }

    // Route searches share a real-time budget. Count planning separately, keep the same movement
    // limit on both legs and never let NO_PATH, a missing vehicle or an endless search pass.
    private void run(int ticks,int post,long shipment) {
        int planning=0;
        var at=post<0?map.spawn(true):map.flags().get(post);
        var crew=List.of(new Campaign.Player(HERO,at.x()+.5,at.z()+.5,true));
        for(int t=0;t<ticks+planning;t++) {
            // Model a player defending the capture circle. Opening patrols are separate from army operations.
            if(post>=0 && t%20==0)for(var f:c.units())
                if(!f.human() && Math.hypot(f.x()-at.x(),f.z()-at.z())<24)c.killed(f.id());
            c.tick(crew,List.of());
            if(shipment!=0) {
                var route=c.logistics().timberRoute(shipment);
                if(route==null) continue;
                assertNotEquals(ru.lastbahmut.maps.routing.Routing.Status.NO_PATH,route.status());
                if(route.status()==ru.lastbahmut.maps.routing.Routing.Status.CALCULATING)
                    assertTrue(++planning<=600,"Timber wagon exceeded 30 seconds of route planning");
            }
        }
    }

    private FirstDelivery.View firstWood(FirstDelivery.Phase expected) {
        var row=c.logistics().firstDeliveries(c::ready).stream().filter(r->r.type()==LUMBER).findFirst().orElseThrow();
        assertEquals(expected,row.phase());
        assertEquals("sawmill",row.site());
        return row;
    }
    private Depot.Progress wood() { return c.logistics().progress(LUMBER); }
    private int timber() { return c.logistics().available(0).getOrDefault(TIMBER,0); }

    private void capture() {
        c.solo(HERO);
        assertTrue(c.spendMaterial(c.materials()));
        assertEquals(0,c.materials());
        assertEquals(20,c.logistics().available(0).get(STONE));
        assertEquals(120,wood().seconds());
        assertEquals("До начала боя 20:00",ProductionPlan.inspect(c,LUMBER).access());
        assertTrue(c.openFront(HERO,1));
        // Reserve the first twenty minutes for this economy scenario. Interception is explicit below.
        var data=JsonParser.parseString(c.save()).getAsJsonObject();
        data.getAsJsonObject("general").addProperty("nextOperation",Profile.LONG.preparation);
        c=Campaign.load(data.toString());
        run(3000,-1);
        assertEquals(map.flags().get(4).x(),ProductionPlan.inspect(c,LUMBER).flagX());
        run(1300,4);
        assertTrue(ProductionPlan.inspect(c,LUMBER).lock().contains("Закрепление"),
                ()->ProductionPlan.inspect(c,LUMBER)+" "+c.objectives().get(4)+" "+c.ticks());
        ProductionPlan.start(c,true,LUMBER,0);
        assertEquals(0,wood().workers());
        run(600,4);
        assertTrue(ProductionPlan.inspect(c,LUMBER).lock().isEmpty());
    }

    @Test void firstWinterOrderReplenishesAnEmptyBuildingStockBeforeTwentyMinutesAcrossReloads() {
        capture();
        int reserve=c.reserve(),woodStart=timber();
        var row=FacilityBook.book(c,map,"workshop",true).get(1);
        assertTrue(row.id().startsWith("supply_MATERIAL_LUMBER_"));
        assertTrue(row.lines().stream().anyMatch(line->line.contains("Лесопилка")));
        assertTrue(row.lines().stream().anyMatch(line->line.contains("тыл №0")));
        assertTrue(row.lock().isEmpty());
        ProductionPlan.startSupplier(c,false,row.id());
        ProductionPlan.start(c,true,WORKSHOP,0);
        assertEquals(reserve,c.reserve());
        assertTrue(ProductionPlan.startSupplier(c,true,row.id()).contains("2:00"));
        ProductionPlan.startSupplier(c,true,row.id());
        assertEquals(reserve-4,c.reserve());
        run(1200,4);
        c=Campaign.load(c.save());
        assertEquals(60,wood().left());
        assertEquals(60,firstWood(FirstDelivery.Phase.PRODUCTION).seconds());
        run(1200,4);
        assertEquals(1,wood().made());
        assertEquals(0,firstWood(FirstDelivery.Phase.WAITING).trip());
        assertEquals(80,wood().waiting());
        assertEquals(0,wood().rear());
        assertEquals(600,wood().seconds());
        assertEquals(woodStart,timber());
        run(300,4);
        var outgoing=wood();
        assertTrue(outgoing.trip()>0);
        assertFalse(outgoing.loaded());
        assertEquals(outgoing.trip(),firstWood(FirstDelivery.Phase.PICKUP).trip());
        assertEquals(reserve-1,c.reserve());
        assertEquals(80,c.logistics().incoming(0,TIMBER));
        assertFalse(ProductionPlan.shortage(c,MATERIAL).lock().isEmpty());
        run(2300,4,outgoing.trip());
        c=Campaign.load(c.save());
        assertTrue(wood().loaded());
        assertEquals(outgoing.trip(),wood().trip());
        assertEquals(outgoing.trip(),firstWood(FirstDelivery.Phase.HAUL).trip());
        var forged=JsonParser.parseString(c.save()).getAsJsonObject();
        var log=forged.getAsJsonObject("depot").getAsJsonObject("jobs").getAsJsonObject("LUMBER");
        log.addProperty("rear",1);
        log.addProperty("lastStock",woodStart+80);
        assertThrows(IllegalArgumentException.class,()->Campaign.load(forged.toString()));
        assertEquals(0,wood().waiting());
        assertEquals(0,wood().rear());
        assertEquals(woodStart,timber());
        run(2300,4,outgoing.trip());
        assertEquals(woodStart+80,timber());
        assertEquals(1,wood().rear());
        assertEquals(timber(),wood().lastStock());
        var receipt=firstWood(FirstDelivery.Phase.RECEIVED);
        assertEquals(woodStart+80,receipt.freeAfter());
        assertEquals(outgoing.trip(),receipt.trip());
        assertEquals(reserve,c.reserve());
        assertTrue(ProductionPlan.start(c,true,LUMBER,0).contains("Обновите"));
        var next=ProductionPlan.shortage(c,MATERIAL);
        assertEquals(WORKSHOP,next.next());
        assertTrue(ProductionPlan.startSupplier(c,true,row.id()).contains("изменилась"));
        assertTrue(ProductionPlan.startSupplier(c,true,next.id()).contains("2:00"));
        run(1200,4);
        c=Campaign.load(c.save());
        assertTrue(c.logistics().progress(WORKSHOP).reserved());
        assertEquals(woodStart+40,timber());
        assertEquals(0,c.materials());
        run(1200,4);
        var workshop=c.logistics().progress(WORKSHOP);
        assertEquals(40,c.materials());
        assertNull(ProductionPlan.shortage(c,MATERIAL));
        assertEquals(1,workshop.rear());
        assertEquals(40,workshop.lastStock());
        assertEquals(600,workshop.seconds());
        assertEquals(reserve,c.reserve());
        assertTrue(c.ticks()<20L*Profile.MINUTE);
        assertTrue(ProductionPlan.inspect(c,WORKSHOP).lock().contains("камень"));
        assertEquals(map.flags().get(8).z(),ProductionPlan.inspect(c,QUARRY).flagZ());
        assertTrue(c.spendMaterial(6));
        c=Campaign.load(c.save());
        assertEquals(34,c.materials());
        assertEquals(receipt,firstWood(FirstDelivery.Phase.RECEIVED));
        assertEquals(40,c.logistics().progress(WORKSHOP).lastStock());
        assertEquals(woodStart+40,timber());
    }

    @Test void firstGrainReceiptFollowsTheChosenFarmOnBothFlanks() {
        for(int lane:new int[]{0,2}) {
            c=Campaign.start("long",1,1,7);
            c.solo(HERO);
            assertTrue(c.openFront(HERO,lane));
            int flag=3+lane;
            run(1950,flag);
            var offer=c.firstShift(HERO);
            assertNotNull(offer);
            assertTrue(c.startShift(HERO,lane),offer.toString());
            String site=lane==2?"farmEast":"farm";
            var row=c.logistics().firstDeliveries(c::ready).getFirst();
            assertEquals(site,row.site());
            assertEquals(FARM,row.type());
            assertEquals(FirstDelivery.Phase.PRODUCTION,row.phase());
            for(int i=0;i<240 && row.phase()!=FirstDelivery.Phase.RECEIVED;i++) {
                for(var f:c.units())if(!f.human() && f.z()<850)c.killed(f.id());
                run(50,flag);
                row=c.logistics().firstDeliveries(c::ready).getFirst();
            }
            assertEquals(FirstDelivery.Phase.RECEIVED,row.phase(),row.toString());
            assertEquals(0,row.destination());
            assertEquals(site,row.site());
            assertEquals(c.logistics().available(0).get(GRAIN),row.freeAfter());
            c=Campaign.load(c.save());
            assertEquals(row,c.logistics().firstDeliveries(c::ready).getFirst());
            var invalid=JsonParser.parseString(c.save()).getAsJsonObject();
            var load=invalid.getAsJsonObject("traffic").getAsJsonObject("firstDelivery")
                    .getAsJsonObject("shipments").getAsJsonObject("FARM");
            load.addProperty("destination",99999);
            assertThrows(IllegalArgumentException.class,()->Campaign.load(invalid.toString()));
            load.addProperty("destination",0);
            load.addProperty("z",map.length());
            assertThrows(IllegalArgumentException.class,()->Campaign.load(invalid.toString()));
        }
    }

    @Test void interceptionOnlyCountsTheLoadedBatchAndDoesNotInventCredit() {
        capture();
        int start=timber();
        ProductionPlan.start(c,true,LUMBER,0);
        run(2700,4);
        long empty=firstWood(FirstDelivery.Phase.PICKUP).trip();
        c.destroyConvoy(wood().trip());
        c=Campaign.load(c.save());
        assertEquals(0,firstWood(FirstDelivery.Phase.WAITING).trip());
        assertEquals(0,wood().lost());
        assertEquals(80,wood().waiting());
        run(300,4);
        assertTrue(wood().trip()>0);
        run(2400,4,wood().trip());
        assertTrue(wood().loaded());
        var cart=firstWood(FirstDelivery.Phase.HAUL);
        assertNotEquals(empty,cart.trip());
        c.destroyConvoy(wood().trip());
        c=Campaign.load(c.save());
        var lost=firstWood(FirstDelivery.Phase.LOST);
        assertEquals(cart.trip(),lost.trip());
        assertEquals(cart.x(),lost.x());
        assertEquals(cart.z(),lost.z());
        assertEquals(1,wood().lost());
        assertEquals(0,wood().rear());
        assertEquals(0,wood().trip());
        assertEquals(start,timber());
        assertEquals(0,c.logistics().incoming(0,TIMBER));
        assertEquals(600,wood().seconds());
    }

    @Test void winterCampaignCanDeliverWhileTheCommanderDefendsTheVillageAgainstActivePatrols() {
        c.solo(HERO);
        assertTrue(c.spendMaterial(c.materials()));
        assertTrue(c.openFront(HERO,1));
        var village=map.flags().get(4);
        var base=map.spawn(true);
        int travel=(village.z()-base.z())*5;
        // Walk out at 4 m/s, then hold the objective and let the normal enemy operations continue.
        for(int i=1;i<=travel;i++) {
            double z=base.z()+i/5.0;
            c.tick(List.of(new Campaign.Player(HERO,base.x(),z,true)),List.of());
        }
        for(int i=0;i<180 && !c.ready("sawmill");i++)run(20,4);
        assertTrue(c.ready("sawmill"));
        assertTrue(c.startShift(HERO,1));
        for(int i=0;i<420 && wood().rear()==0;i++)run(20,4);
        assertEquals(1,wood().rear(),()->"Missing wood delivery "+wood());
        assertTrue(ProductionPlan.start(c,true,WORKSHOP,0).contains("2:00"));
        run(2400,4);
        assertEquals(40,c.materials());
        assertTrue(c.ticks()<20L*Profile.MINUTE);
    }

    @Test void furnaceNamesTheMissingInputShowsReservationAndDisplaysTheActualCredit() {
        c.solo(HERO);
        assertTrue(c.spendMaterial(c.materials()));
        var row=FacilityBook.book(c,map,"workshop",true).getFirst();
        assertEquals(WORKSHOP.name(),row.id());
        assertEquals(120,row.batch().seconds());
        assertTrue(row.lines().stream().anyMatch(line->line.contains("лесопилка")));
        assertTrue(c.logistics().deposit(0,Map.of(TIMBER,40)));
        assertTrue(FacilityBook.order(c,map,"workshop",true,"WORKSHOP",4,0,1,1).contains("4/4"));
        run(1200,-1);
        row=FacilityBook.book(c,map,"workshop",true).getFirst();
        assertEquals(50,row.batch().progress());
        assertEquals(2,row.lines().stream().filter(line->line.contains("списано")).count());
        run(1200,-1);
        row=FacilityBook.book(c,map,"workshop",true).getFirst();
        assertEquals(600,row.batch().seconds());
        assertTrue(row.lines().stream().anyMatch(line->line.contains("после приёмки 40")));
        assertEquals(40,c.materials());
    }

    @Test void unavailableOrReservedStockCannotSatisfyTheQuickOrder() {
        c.solo(HERO);
        int reserve=c.reserve();
        var network=c.logistics();
        assertTrue(network.deposit(0,Map.of(TIMBER,40)));
        assertTrue(network.reserve(0,Map.of(STONE,10)));
        assertTrue(ProductionPlan.start(c,true,WORKSHOP,0).contains("камень"));
        assertEquals(reserve,c.reserve());
        network.release(0,Map.of(STONE,10));
        assertTrue(network.close(0,1));
        assertTrue(ProductionPlan.start(c,true,WORKSHOP,0).contains("закрыт"));
        assertEquals(reserve,c.reserve());
        assertTrue(network.reopen(0));
        assertTrue(ProductionPlan.start(c,true,WORKSHOP,0).contains("2:00"));
        assertEquals(reserve-4,c.reserve());
    }

    @Test void bonusesOnlyAffectFirstBatchesAndJoiningCoopPreservesWork() {
        assertEquals(600,wood().seconds());
        c.solo(HERO);
        assertEquals(120,c.logistics().progress(FARM).seconds());
        assertEquals(120,c.logistics().progress(QUARRY).seconds());
        assertEquals(600,c.logistics().progress(SMITH).seconds());
        assertTrue(c.logistics().deposit(0,Map.of(TIMBER,40)));
        ProductionPlan.start(c,true,WORKSHOP,0);
        run(1200,-1);
        assertEquals(60,c.logistics().progress(WORKSHOP).left());
        c.solo(null);
        assertEquals(300,c.logistics().progress(WORKSHOP).left());
        assertEquals(600,wood().seconds());
        int stock=c.materials();
        run(6000,-1);
        assertEquals(stock+40,c.materials());
        var coop=Campaign.start("long",1,2,7);
        coop.solo(HERO);
        coop.logistics().winterStart();
        assertEquals(600,coop.logistics().progress(FARM).seconds());
    }
}
