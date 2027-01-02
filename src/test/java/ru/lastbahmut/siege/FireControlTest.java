package ru.lastbahmut.siege;

import com.google.gson.Gson;
import com.google.gson.JsonParser;
import java.util.List;
import org.junit.jupiter.api.Test;
import ru.lastbahmut.engineering.Blueprint;
import ru.lastbahmut.engineering.Shell;
import ru.lastbahmut.siege.FireControl.Contact;
import ru.lastbahmut.siege.FireControl.Round;
import ru.lastbahmut.siege.FireControl.Station;
import ru.lastbahmut.siege.FireControl.Status;
import static org.junit.jupiter.api.Assertions.*;

class FireControlTest {
    private static final Gson JSON=new Gson();
    private final Blueprint gun=new Blueprint(Blueprint.Kind.GUN,250,100,0,1);
    private final Station ready=new Station(gun,6,0,true,true);
    private final FireControl fire=new FireControl();
    private FireControl copy(FireControl from,long now) {
        FireControl copy=JSON.fromJson(JSON.toJson(from),FireControl.class);
        copy.validate(500,600,now);
        return copy;
    }

    @Test void orderRejectsInvalidCountSectorRangeCrewAndConfirmationBeforeCommitting() {
        for (int count : List.of(-1,0,7))
            assertThrows(IllegalArgumentException.class,() -> fire.schedule(ready,"p",250,200,Round.HE,count,0,0,true));
        for (int delay : List.of(-1,301))
            assertThrows(IllegalArgumentException.class,() -> fire.schedule(ready,"p",250,200,Round.HE,1,delay,0,true));
        for (int z : List.of(20,139,341))
            assertThrows(IllegalArgumentException.class,() -> fire.schedule(ready,"p",250,z,Round.HE,1,0,0,true));
        for (Station bad : List.of(new Station(gun,2,0,true,true),new Station(gun,6,0,false,true),
                new Station(gun,6,0,true,false)))
            assertThrows(IllegalArgumentException.class,() -> fire.schedule(bad,"p",250,200,Round.HE,3,0,0,true));
        assertThrows(IllegalArgumentException.class,() -> fire.schedule(ready,"p",250,200,Round.HE,1,0,0,false));
        assertThrows(IllegalArgumentException.class,() -> Round.parse("missing"));
        assertEquals(0,fire.active());
        assertEquals(0,fire.airborne());
        assertEquals(1,fire.schedule(ready,"p",250,340,Round.parse("siege"),1,0,0,true).id());
        assertThrows(IllegalArgumentException.class,() -> fire.schedule(ready,"other",250,140,Round.HE,1,0,0,true));
    }

    @Test void delayAndReloadContinueFromTheLastActualDischargeWithNoCatchUpBurst() {
        var o=fire.schedule(ready,"p",250,140,Round.HE,6,10,5,true);
        assertNull(fire.step(o.id(),ready,204));
        var restored=copy(fire,204);
        assertEquals(205,restored.step(o.id(),ready,205).path().launch());
        assertNull(restored.step(o.id(),ready,205));
        assertNull(restored.step(o.id(),ready,444));
        assertNull(restored.step(o.id(),new Station(gun,5,0,false,true),445));
        assertEquals(Status.NO_CREW,restored.at(gun).status());
        assertNull(restored.step(o.id(),new Station(gun,5,0,true,false),555));
        assertEquals(Status.DISABLED,restored.at(gun).status());
        assertNull(restored.step(o.id(),new Station(gun,0,0,true,true),900));
        assertEquals(Status.NO_AMMO,restored.at(gun).status());
        assertNotNull(restored.step(o.id(),ready,1200));
        for (int i=1;i<=4;i++) {
            long tick=1200+240L*i;
            assertNull(restored.step(o.id(),ready,tick-1));
            assertNotNull(restored.step(o.id(),ready,tick));
        }
        assertNull(restored.step(o.id(),ready,4000));
        assertEquals(0,restored.active());
        assertEquals(6,restored.airborne());
    }

    @Test void cancellingStopsOnlyFutureShotsAndRequiresAuthority() {
        var o=fire.schedule(ready,"a",250,200,Round.SMOKE,3,0,0,true);
        assertNotNull(fire.step(o.id(),ready,0));
        assertFalse(fire.cancel(o.id(),"b",false));
        assertTrue(fire.cancel(o.id(),"b",true));
        assertFalse(fire.cancel(o.id(),"a",false));
        assertEquals(1,fire.airborne());
        var later=fire.schedule(new Station(gun,5,240,true,true),"a",250,200,Round.HE,2,0,2,true);
        assertNull(fire.step(later.id(),new Station(gun,5,240,true,true),3));
        assertTrue(fire.cancel(later.id(),"a",false));
        assertEquals(1,fire.airborne());
    }

    @Test void delayDoesNotReserveAnExpiredFixOrOverrideTheSafetyOfTheNextRound() {
        var o=fire.schedule(ready,"p",250,200,70,Round.HE,2,1,1,true);
        assertNull(fire.step(o.id(),ready,21,false,true));
        assertEquals(Status.NO_REPORT,fire.at(gun).status());
        var restored=copy(fire,21);
        assertNull(restored.step(o.id(),ready,22,true,false));
        assertEquals(Status.ALLIES,restored.at(gun).status());
        assertEquals(2,restored.at(gun).left());
        var shot=restored.step(o.id(),ready,23,true,true);
        assertEquals(70,shot.path().targetY());
        assertEquals(gun.feet()+2.5,shot.path().muzzleY());
        assertNull(restored.step(o.id(),ready,263,false,true));
        assertEquals(1,restored.at(gun).left());
        assertEquals(1,restored.airborne());
    }

    @Test void terrainCanInterceptAShotBeforeALaterBlockOnTheSameTick() {
        var order=fire.schedule(ready,"p",250,200,Round.HE,1,0,10,true);
        var shot=fire.step(order.id(),ready,10);
        var wall=FireControl.trace(shot,20,p->p.z()>=120.25,(x,z)->z==119?100:64);
        assertEquals(119, (int)wall.at().z());
        var first=FireControl.trace(shot,20,p->p.z()>=118.8,(x,z)->z==119?100:64);
        assertTrue(first.at().z()<119);
    }

    @Test void preparationPrioritizesStrengthAmongFreshDeliveredInSectorContacts() {
        var strong=new Contact(250,198,1000,1001,2500,8);
        var weak=new Contact(250,200,2100,2101,2500,4);
        var expired=new Contact(250,175,999,1000,2500,10);
        var outside=new Contact(250,10,2180,2181,2500,12);
        var reports=List.of(strong,weak,expired,outside);
        assertEquals(strong,FireControl.target(gun,reports,2200,-1,true));
        assertEquals(weak,FireControl.target(gun,reports,2201,-1,true));
        assertEquals(weak,FireControl.target(gun,reports,2200,-1));
    }

    @Test void oneBlockWallAndReloadedDuplicateNeverApplyDamageTwice() {
        var o=fire.schedule(ready,"p",250,200,Round.SIEGE,1,0,10,true);
        var shot=fire.step(o.id(),ready,10);
        assertNull(FireControl.trace(shot,10,p -> true));
        assertNull(FireControl.trace(shot,19,p -> (int)p.z()==119));
        var resumed=copy(fire,19);
        var hit=FireControl.trace(shot,20,p -> (int)p.z()==119);
        assertNotNull(hit);
        assertEquals(119,(int)hit.at().z());
        assertTrue(resumed.claim(hit));
        assertFalse(resumed.claim(hit));
        assertFalse(copy(resumed,20).claim(hit));
    }

    @Test void enemyUsesDeliveredPointAndNeverRetargetsToANewObservationMidOrder() {
        var reports=List.of(new Contact(250,170,1,2,90,7),new Contact(250,160,50,110,200,10),
                new Contact(200,40,90,91,200,4),new Contact(250,200,12,16,500,2));
        var aim=FireControl.target(gun,reports,100,-1);
        assertEquals(200,aim.z());
        var order=fire.schedule(ready,FireControl.ENEMY,aim.x(),aim.z(),Round.HE,2,3,100,true);
        assertFalse(fire.cancel(order.id(),"a",true));
        assertEquals(160,FireControl.target(gun,reports,120,aim.seen()).z());
        assertEquals(200,fire.step(order.id(),ready,160).path().targetZ());
        assertNull(FireControl.target(gun,reports,405,aim.seen()));
        assertEquals(200,fire.step(order.id(),ready,405).path().targetZ());
    }

    @Test void migrationOfLegacyShellIsOneWayAndPreservesTrajectory() {
        var old=new java.util.ArrayList<Shell>();
        var path=Shell.fire(gun,250,300,50);
        old.add(path);
        fire.migrate(old);
        fire.migrate(old);
        assertTrue(old.isEmpty());
        assertEquals(1,fire.airborne());
        var after=copy(fire,150);
        var hit=FireControl.trace(after.flights().getFirst(),150,p -> false);
        assertEquals(path.at(150),hit.at());
        assertEquals(Round.HE,hit.shot().round());
        assertTrue(hit.shot().human());
        assertTrue(after.claim(hit));
    }

    @Test void forgedDuplicateMissionIsRejected() {
        fire.schedule(ready,"p",250,170,Round.HE,2,1,0,true);
        var raw=JsonParser.parseString(JSON.toJson(fire)).getAsJsonObject();
        var orders=raw.getAsJsonArray("orders");
        orders.add(orders.get(0));
        assertThrows(IllegalArgumentException.class,() -> JSON.fromJson(raw,FireControl.class).validate(500,600,1));
    }
}
