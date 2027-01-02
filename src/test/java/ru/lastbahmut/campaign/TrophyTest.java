package ru.lastbahmut.campaign;

import com.google.gson.JsonParser;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class TrophyTest {
    private static final ru.lastbahmut.maps.BattleMap MAP=ru.lastbahmut.maps.BattleMap.load("long");
    private static final int X=MAP.flags().get(4).x(), Z=MAP.flags().get(4).z();
    private static final int TRIP=Math.ceilDiv(MAP.spawn(true).distance(MAP.flags().get(4))*20,6);
    // The enemy can now muster one sector from the pickup. Schedule its first attack after the
    // longest tested round trip so the tests themselves decide exactly when to intercept the cart.
    private static final long ATTACK=Profile.LONG.preparation+10L*Profile.MINUTE;
    private static final List<Campaign.Player> CREW = List.of(new Campaign.Player("engineer",X,Z,true));
    private static void run(Campaign c,int ticks) {
        assertTrue(c.ticks()+ticks<ATTACK);
        for (int i=0;i<ticks;i++) c.tick(CREW,List.of());
    }

    private static Campaign.Convoy cart(Campaign c) {
        var trips=c.convoys().stream().filter(Campaign.Convoy::human).toList();
        assertEquals(1,trips.size(),()->"Expected one physical convoy at "+c.ticks()+" · "+c.stock());
        return trips.getFirst();
    }

    private static void waitForLoading(Campaign c, long id) {
        for (int i=0; i<TRIP+600 && cart(c).boxes()==0; i++) run(c,1);
        assertEquals(id,cart(c).id());
        assertEquals(1,cart(c).boxes());
    }

    private static long dispatch(Campaign c) {
        int reserve=c.reserve();
        assertTrue(c.spoils().hasCargo(4));
        c.salvage("engineer",X,Z);
        assertEquals(reserve-1,c.reserve());
        var outbound=cart(c);
        assertEquals(0,outbound.boxes());
        assertEquals(MAP.spawn(true).x(),outbound.x());
        assertEquals(MAP.spawn(true).z(),outbound.z());
        return outbound.id();
    }

    private static Campaign capture() {
        var snapshot=JsonParser.parseString(Campaign.start("long",1,6,0).save()).getAsJsonObject();
        snapshot.getAsJsonObject("general").addProperty("nextOperation",ATTACK);
        var c=Campaign.load(snapshot.toString());
        assertTrue(c.skipPreparation());
        // The engineer's party defeats the village patrol before inspecting the cache.
        for(int i=0;i<1300;i++) {
            if(i%20==0)for(var f:c.units())
                if(!f.human() && Math.hypot(f.x()-X,f.z()-Z)<24)c.killed(f.id());
            c.tick(CREW,List.of());
        }
        assertEquals("human",c.objectives().get(4).owner());
        return c;
    }

    private static Campaign inspect() {
        Campaign c = capture();
        c.inspect("engineer",X,Z);
        run(c,300);
        return c;
    }

    @Test void cancellingAtSevenSecondsLeavesTheBoxAndCompletionIsUnique() {
        var c=inspect();
        c.mark("officer",X,Z,false);
        c.mark("engineer",X,Z,true);
        for(int i=0;i<140;i++) { c.spoils().hold("engineer",c.ticks(),true);run(c,1); }
        c.spoils().hold("engineer",c.ticks(),false);
        run(c,20);
        assertTrue(c.spoils().hasCargo(4));
        c.mark("engineer",X,Z,true);
        for(int i=0;i<160;i++) { c.spoils().hold("engineer",c.ticks(),true);run(c,1); }
        assertFalse(Campaign.load(c.save()).spoils().hasCargo(4));
        assertFalse(c.spoils().holding("engineer"));
    }

    @Test void aRepeatedIssueCannotMintKitsOrArrows() {
        var c=Campaign.start("blitz",1,6,3);
        int kits=c.kits(),arrows=c.arrows();
        assertTrue(c.exchangeKit(false,0,64));
        assertEquals(kits-1,c.kits());
        assertTrue(c.exchangeKit(true,45,0));
        assertEquals(arrows-19,c.arrows());
        assertFalse(c.exchangeKit(true,65,0));
        assertEquals(arrows-19,c.arrows());
        while(c.kits()>0)assertTrue(c.exchangeKit(false,0,0));
        assertFalse(c.exchangeKit(false,0,64));
        assertEquals(arrows-19,c.arrows());
    }

    @Test void emptyReservesAloneDoNotStopTheWar() {
        var c=Campaign.start("blitz",0,1,0);
        assertTrue(c.skipPreparation());
        c.tick(List.of(new Campaign.Player("waiting",250,50,false)),List.of());
        while(c.respawn()) {}
        assertEquals(0,c.reserve());
        assertFalse(c.exhausted(false,false));
        assertFalse(c.finished());
    }

    @Test void inspectionNeedsAnActiveEngineerForFifteenSecondsAndRestoresMidway() {
        var c = capture();
        assertTrue(c.trophies(X,Z).contains("inspect"));
        assertTrue(c.trophies(X-58,Z).isEmpty());
        c.inspect("engineer",X,Z);
        run(c,280);
        c.tick(List.of(new Campaign.Player("engineer",X,Z,false)),List.of());
        assertTrue(c.trophies(X,Z).contains("inspect"));
        c.inspect("engineer",X,Z);
        run(c,299);
        assertFalse(c.trophies(X,Z).contains("salvage"));
        c = Campaign.load(c.save());
        run(c,1);
        assertTrue(c.trophies(X,Z).contains("salvage"));
    }

    @Test void onePhysicalTripAndOneCreditAcrossReload() {
        var c = inspect();
        int reserve=c.reserve(), materials=c.materials();
        long id=dispatch(c);
        c.salvage("officer",X,Z);
        assertEquals(reserve-1,c.reserve());
        run(c,TRIP-60);
        assertEquals(id,cart(c).id());
        assertEquals(0,cart(c).boxes());
        c = Campaign.load(c.save());
        waitForLoading(c,id);
        assertEquals(materials,c.materials());
        assertEquals(id,cart(c).id());
        assertEquals(1,cart(c).boxes());
        assertFalse(c.spoils().hasCargo(4));
        c = Campaign.load(c.save());
        for (int i=0; i<TRIP+600 && c.convoys().stream().anyMatch(t->t.id()==id); i++) run(c,1);
        assertTrue(c.convoys().stream().noneMatch(t->t.id()==id));
        assertEquals(materials+50,c.materials());
        assertEquals(reserve,c.reserve());
        assertEquals("Площадка пуста",c.salvage("engineer",X,Z));
        assertEquals(materials+50,Campaign.load(c.save()).materials());
    }

    @Test void interceptionBeforeAndAfterLoadingIsDifferent() {
        var c = inspect();
        int materials=c.materials(), reserve=c.reserve();
        long empty=dispatch(c);
        // Search and movement occupy different ticks. Intercept the empty cart on its approach.
        for (int i=0; i<TRIP+600 && Math.hypot(X-cart(c).x(),Z-cart(c).z())>=4; i++) run(c,1);
        assertEquals(empty,cart(c).id());
        assertEquals(0,cart(c).boxes());
        assertTrue(Math.hypot(X-cart(c).x(),Z-cart(c).z())<4);
        c.destroyConvoy(empty);
        c.destroyConvoy(empty);
        c = Campaign.load(c.save());
        assertTrue(c.wrecks().isEmpty());
        assertEquals(reserve-1,c.reserve());
        assertTrue(c.trophies(X,Z).contains("salvage"));
        long loaded=dispatch(c);
        assertNotEquals(empty,loaded);
        waitForLoading(c,loaded);
        assertEquals(loaded,cart(c).id());
        assertEquals(1,cart(c).boxes());
        c.destroyConvoy(loaded);
        c = Campaign.load(c.save());
        assertEquals(loaded,c.wrecks().getFirst().id());
        assertEquals("Площадка пуста",c.trophies(X,Z));
        assertEquals(materials,c.materials());
        assertEquals(reserve-2,c.reserve());
    }

    @Test void oldSnapshotGetsCachesButCurrentSnapshotsCannotLoseTheirInventories() {
        var c = Campaign.start("blitz",1,4,0);
        var json = JsonParser.parseString(c.save()).getAsJsonObject();
        json.getAsJsonObject("traffic").remove("trophies");
        assertThrows(IllegalArgumentException.class, () -> Campaign.load(json.toString()));
        json.addProperty("schema",1);
        var upgraded=Campaign.load(json.toString());
        assertEquals(c.reserve(),upgraded.reserve());
        assertEquals(c.save(),upgraded.save());
    }

    @Test void wreckTakesPrecedenceOverEmptyFlagUntilLoadedAndSurvivesReloadBothWays() {
        var c=inspect();
        int materials=c.materials();
        long id=dispatch(c);
        run(c,TRIP+50);
        assertEquals(id,cart(c).id());
        assertEquals(1,cart(c).boxes());
        c.destroyConvoy(id);
        c=Campaign.load(c.save());
        var w=c.wrecks().getFirst();
        assertEquals(id,w.id());
        assertTrue(c.salvage("engineer",w.x(),w.z()).contains("едет обоз"));
        long recovery=cart(c).id();
        assertNotEquals(id,recovery);
        run(c,TRIP-200);
        c=Campaign.load(c.save());
        assertEquals(1,c.wrecks().size());
        assertEquals(recovery,cart(c).id());
        assertEquals(0,cart(c).boxes());
        run(c,470);
        c=Campaign.load(c.save());
        assertTrue(c.wrecks().isEmpty());
        assertEquals(recovery,cart(c).id());
        assertEquals(1,cart(c).boxes());
        assertEquals(materials,c.materials());
        run(c,TRIP+60);
        assertEquals(materials+25,c.materials());
        assertEquals("Площадка пуста",c.salvage("engineer",X,Z));
    }
}
