package ru.lastbahmut.economy;

import static org.junit.jupiter.api.Assertions.*;
import static ru.lastbahmut.economy.Depot.Item.MATERIAL;
import static ru.lastbahmut.economy.Depot.Item.TIMBER;
import static ru.lastbahmut.economy.RearPlanner.Goal.ARROWS;
import static ru.lastbahmut.economy.RearPlanner.Goal.BATTERY;
import static ru.lastbahmut.economy.RearPlanner.Goal.HOSPITAL;
import static ru.lastbahmut.economy.RearPlanner.Goal.MATERIALS;
import java.util.Map;
import org.junit.jupiter.api.Test;
import ru.lastbahmut.campaign.Campaign;

class RearPlannerTest {
    @Test void manualArrowApprovalSuppliesTheSelectedSquadOnceEvenAcrossReload() {
        var c=Campaign.start("long",1,3,4107);
        c.roster(java.util.List.of("a","b","c"));
        c.commanders("a","");
        assertTrue(c.skipPreparation());
        var archer=c.units().stream().filter(u->u.human() && u.role().equals("archer")).findFirst().orElseThrow();
        for(int i=0;i<5;i++)assertTrue(c.shoot(archer.id()));
        var l=c.logistics();
        var planner=l.planner();
        planner.mode(RearPlanner.Mode.MANUAL);
        assertTrue(planner.request(c,new RearPlanner.Request(ARROWS,archer.squad(),1,4)));
        var quote=planner.quotes(c).getFirst();
        assertEquals(RearPlanner.Status.READY,quote.status());
        assertEquals(5,quote.need());
        assertEquals(5,quote.shipment());
        int arrows=l.depot().get(Depot.Item.ARROWS);
        assertTrue(planner.approve(c,ARROWS,quote.revision(),quote.made()));
        assertFalse(planner.approve(c,ARROWS,quote.revision(),quote.made()));
        assertEquals(arrows-5,l.depot().get(Depot.Item.ARROWS));
        var loaded=Campaign.load(c.save());
        var waiting=loaded.logistics().planner().quotes(loaded).getFirst();
        assertEquals(RearPlanner.Status.WAITING,waiting.status());
        assertEquals(5,waiting.incoming());
        assertTrue(loaded.arrowDelivery(archer.squad()));
        assertFalse(loaded.logistics().planner().approve(loaded,ARROWS,waiting.revision(),waiting.made()));
        assertEquals(arrows-5,loaded.logistics().depot().get(Depot.Item.ARROWS));
    }

    @Test void depletedEmergencyBandagesStillAllowTheClothSupplyChainToBePlanned() {
        var c=Campaign.reserveWinter(1,java.util.List.of("player"),3,4107,true);
        assertTrue(c.land(1));
        var depot=c.logistics().depot();
        assertTrue(depot.protectedStock(Depot.Item.BANDAGE)>0);
        assertTrue(depot.spend(Depot.Item.BANDAGE,depot.get(Depot.Item.BANDAGE)));
        var planner=c.logistics().planner();
        planner.mode(RearPlanner.Mode.AUTO);
        assertTimeoutPreemptively(java.time.Duration.ofSeconds(2),()->planner.tick(c));
        assertEquals(0,depot.get(Depot.Item.BANDAGE));
    }

    @Test void mixedQuoteExcludesHeldMaterialsAndBooksOneBatchOnly() {
        var c=Campaign.start("long",1,3,4110);
        var l=c.logistics();
        var p=l.planner();
        assertTrue(l.reserve(0,Map.of(MATERIAL,c.materials()-20)));
        assertTrue(p.request(c,new RearPlanner.Request(MATERIALS,0,1,4)));
        var quote=p.quotes(c).getFirst();
        assertEquals(80,quote.need());
        assertEquals(2,quote.batches());
        assertEquals(80,quote.output());
        assertEquals(0,quote.surplus());
        assertEquals(RearPlanner.Status.READY,quote.status());
        p.tick(c);
        assertEquals(0,l.depot().workers());
        int timber=l.depot().get(TIMBER);
        assertTrue(p.approve(c,MATERIALS,quote.revision(),quote.made()));
        assertFalse(p.approve(c,MATERIALS,quote.revision(),quote.made()));
        assertEquals(timber-40,l.depot().get(TIMBER));
        p.mode(RearPlanner.Mode.MANUAL);
        assertEquals(40,p.quotes(c).getFirst().incoming());
        assertEquals(4,l.depot().workers());
    }

    @Test void missingTimberPointsAtTheActualFlagAndCannotBeOrderedBlindly() {
        var c=Campaign.start("long",1,1,4110);
        var l=c.logistics();
        var p=l.planner();
        assertTrue(c.spendMaterial(c.materials()));
        assertTrue(p.request(c,new RearPlanner.Request(MATERIALS,0,1,4)));
        var quote=p.quotes(c).getFirst();
        assertEquals(RearPlanner.Status.SUPPLY,quote.status());
        assertEquals("lastbahmut.04.rear.access.preparation",quote.reasonKey());
        assertEquals(java.util.List.of(Integer.toString(c.preparationLeft())),quote.reasonArgs());
        assertEquals(Depot.Recipe.LUMBER,quote.next());
        assertEquals(l.sector("sawmill").x,quote.flagX());
        assertFalse(p.approve(c,MATERIALS,quote.revision(),quote.made()));
        assertFalse(p.request(c,new RearPlanner.Request(ARROWS,9876,1,4)));
    }

    @Test void approvalIsInvalidatedByAChangedBillAndModeSwitchPreservesPaidBatch() {
        var c=Campaign.start("long",1,3,4110);
        var l=c.logistics();
        var p=l.planner();
        assertTrue(c.spendMaterial(c.materials()-10));
        assertTrue(p.request(c,new RearPlanner.Request(MATERIALS,0,1,4)));
        var quote=p.quotes(c).getFirst();
        assertEquals(3,quote.batches());
        assertEquals(30,quote.surplus());
        assertTrue(c.spendMaterial(5));
        assertFalse(p.approve(c,MATERIALS,quote.revision(),quote.made()));
        p.mode(RearPlanner.Mode.AUTO);
        p.tick(c);
        int timber=l.depot().get(TIMBER);
        p.tick(c);
        assertEquals(timber,l.depot().get(TIMBER));
        assertEquals(40,p.quotes(c).getFirst().incoming());
        p.mode(RearPlanner.Mode.MANUAL);
        var saved=Campaign.load(c.save()).logistics();
        assertEquals(RearPlanner.Mode.MANUAL,saved.planner().mode());
        assertEquals(timber,saved.depot().get(TIMBER));
        assertTrue(saved.progress(Depot.Recipe.WORKSHOP).reserved());
    }

    @Test void hospitalRequiresARealReceivingStoreAndPreservesTheOrderThroughModeChanges() {
        var c=Campaign.start("long",1,6,4110);
        var l=c.logistics();
        var p=l.planner();
        assertTrue(p.request(c,new RearPlanner.Request(HOSPITAL,0,1,6)));
        var blocked=p.quotes(c).getFirst();
        assertEquals(RearPlanner.Status.NO_STORE,blocked.status());
        var ward=l.map().point("hospital");
        assertEquals(ward.x(),blocked.targetX());
        int site=l.create(ward.x()+14,ward.z(),8);
        assertTrue(site>0);
        assertTrue(l.deposit(site,Map.of(Depot.Item.BANDAGE,5)));
        assertTrue(l.reserve(site,Map.of(Depot.Item.BANDAGE,2)));
        var quote=p.quotes(c).getFirst();
        assertEquals(site,quote.destination());
        assertEquals(3,quote.available());
        assertEquals(2,quote.reserved());
        assertEquals(13,quote.shipment());
        assertEquals(0,quote.batches());
        p.tick(c);
        p.tick(c);
        assertEquals(1,l.orders().size());
        assertEquals(13,l.orders().getFirst().goal());
        assertEquals(13,p.quotes(c).getFirst().incoming());
        p.mode(RearPlanner.Mode.MANUAL);
        var restored=Campaign.load(c.save()).logistics();
        assertEquals(RearPlanner.Mode.MANUAL,restored.planner().mode());
        assertEquals(site,restored.orders().getFirst().target());
    }

    @Test void batteryDemandFollowsActualAmmunitionAndTargetLossReleasesTheGoal() {
        var c=Campaign.start("long",1,6,4110);
        var l=c.logistics();
        var p=l.planner();
        var request=new RearPlanner.Request(BATTERY,0,1,4,91);
        assertFalse(p.request(c,request));
        var store=l.store(1);
        p.batteries(java.util.List.of(new RearPlanner.Battery(91,store.x(),store.z(),2)));
        assertTrue(p.request(c,request));
        assertTrue(l.deposit(store.id(),Map.of(Depot.Item.SHELLS,1)));
        var quote=p.quotes(c).getFirst();
        assertEquals(3,quote.shipment());
        p.tick(c);
        assertTrue(l.orders().isEmpty());
        p.batteries(java.util.List.of(new RearPlanner.Battery(91,store.x(),store.z(),3)));
        assertFalse(p.approve(c,BATTERY,quote.revision(),quote.made()));
        p.mode(RearPlanner.Mode.AUTO);
        p.tick(c);
        assertEquals(2,l.orders().getFirst().goal());
        p.batteries(java.util.List.of());
        p.tick(c);
        assertTrue(p.quotes(c).isEmpty());
        assertEquals(1,l.orders().size());
    }
}
