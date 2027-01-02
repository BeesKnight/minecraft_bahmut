package ru.lastbahmut.strategy;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import ru.lastbahmut.campaign.Profile;
import ru.lastbahmut.front.Front;
import ru.lastbahmut.maps.BattleMap;
import ru.lastbahmut.military.Army;

import static org.junit.jupiter.api.Assertions.*;

class GeneralTest {
    private final BattleMap map = BattleMap.load("blitz");
    private final General general = new General(0);
    private final Army army = new Army();
    private final Front front = new Front(true,330);

    GeneralTest() {
        for (var p : map.flags()) front.addFlag(p.x(),p.z(), p.z() > 400 ? -1 : p.z() > 200 ? 0 : 1);
        front.supply();
    }

    private int plan(long time) {
        return general.plan(army,front,map,Profile.BLITZ,1,6,48,40,time,7);
    }

    @Test void aWatchedPassPushesDepartureBackOneSectorWithoutInventingRecruits() {
        var winter=BattleMap.load("long");
        var line=new Front(true,winter);
        for(var f:winter.flags())line.addFlag(f.x(),f.z(),f.z()<3500?Front.HUMAN:Front.MOB);
        line.supply();
        var time=100;
        var normal=new General(0);
        var moved=new Army();
        normal.deployment((x,z)->true);
        int cost=normal.plan(moved,line,winter,Profile.LONG,1,3,200,100,time,41);
        assertTrue(cost>0);
        assertTrue(moved.fighters().stream().allMatch(f->f.z>=3500 && f.z<4000));
        general.deployment((x,z)->true);
        assertTrue(general.watchPass(time,1300));
        assertFalse(general.watchPass(time,1300));
        assertFalse(general.watchPass(time,10000));
        assertEquals(cost,general.plan(army,line,winter,Profile.LONG,1,3,200,100,time,41));
        assertTrue(army.fighters().stream().allMatch(f->f.z>=4000 && f.z<4500));
        assertTrue(general.plan(army,line,winter,Profile.LONG,1,3,200,100,1300,41)>0);
        assertTrue(army.fighters().stream().anyMatch(f->f.z>=3500 && f.z<4000));
    }

    @Test void evacuationBlocksNewOperationsAndReinforcementsButDefeatStillStartsTheRestClock() {
        assertEquals(0,general.plan(army,front,map,Profile.BLITZ,1,6,48,40,0,7,null,null,true,true,true));
        assertEquals(0,general.operation());
        assertEquals(4,plan(300));
        assertEquals(0,general.plan(army,front,map,Profile.BLITZ,1,6,48,40,900,7,null,null,true,true,true));
        assertEquals(4,army.count(false));
        for(var f:List.copyOf(army.fighters()))army.kill(f.id,910,msg->{});
        assertEquals(0,general.plan(army,front,map,Profile.BLITZ,1,6,48,40,1200,7,null,null,true,true,true));
        long due=general.nextOperation();
        assertTrue(due>=1200+Profile.BLITZ.minPause);
        assertEquals(0,plan(due-1));
        assertEquals(0,general.plan(army,front,map,Profile.BLITZ,1,6,48,40,due,7,null,null,true,true,true));
        assertEquals(1,general.operation());
        assertTrue(plan(due+300)>0);
        assertEquals(2,general.operation());
    }
    @Test void aBlockedRearDoesNotSpawnReservesOnTopOfTheRaidersOrCountAPhantomOperation() {
        var winter=BattleMap.load("long");
        var line=new Front(true,winter);
        for(var f:winter.flags())line.addFlag(f.x(),f.z(),f.z()<4500?Front.HUMAN:Front.MOB);
        line.supply();
        general.deployment((x,z)->false);
        assertEquals(0,general.plan(army,line,winter,Profile.LONG,1,3,200,100,100,41));
        assertEquals(0,general.operation());
        assertEquals(0,army.count(false));
        general.deployment((x,z)->true);
        int cost=general.plan(army,line,winter,Profile.LONG,1,3,200,100,400,41);
        assertTrue(cost>0);
        assertEquals(1,general.operation());
        assertEquals(cost,army.count(false));
        general.deployment((x,z)->false);
        assertEquals(0,general.plan(army,line,winter,Profile.LONG,1,3,200,100,1000,41));
        assertEquals(cost,army.count(false));
    }
    @Test void regroupDelaysTheNextWaveWithoutErasingTheExistingPatrol() {
        assertEquals(4,plan(0));
        general.regroup(100,Profile.LONG);
        long due=100+Profile.LONG.minPause;
        assertEquals(1,general.pauseLeft(due-1));
        assertEquals(0,plan(due-1));
        assertEquals(4,army.count(false));
        assertEquals(8,plan(due));
    }

    @Test void evacuationDependsOnPeopleGoodsAndAnOpenRoad() {
        assertEquals(General.DepotOrder.DEFEND,General.depotOrder(true,200,true,true));
        assertEquals(General.DepotOrder.EVACUATE,General.depotOrder(true,300,true,false));
        assertEquals(General.DepotOrder.EVACUATE,General.depotOrder(false,300,true,true));
        assertEquals(General.DepotOrder.ABANDON,General.depotOrder(false,300,true,false));
        assertEquals(General.DepotOrder.ABANDON,General.depotOrder(true,300,false,true));
    }

    @Test void scoutsLeaveBeforeReservesAndAClosedBridgeChangesOrders() {
        assertEquals(4,plan(0));
        assertEquals(1,general.lane());
        assertEquals(0,plan(300));
        front.bridge(false);
        assertEquals(8,plan(600));
        assertEquals(0,general.lane());
        assertTrue(army.squads().stream().allMatch(s -> s.assault() && s.x == 80));
        assertEquals(4,plan(900));
        assertEquals(0,plan(1200));
        assertEquals(16,army.count(false));
    }

    @Test void capturedSiteUsesAnExistingDetachmentUntilItsWatchEnds() {
        plan(0);
        plan(600);
        plan(900);
        for (var f : army.fighters()) { f.x = 258; f.z = 300; }
        for (int tick=901; tick<=2200; tick++) {
            front.present(258,300,false,true);
            front.advance(tick,msg -> {});
        }
        assertEquals(Front.MOB,front.flag(4).owner());
        plan(2400);
        assertTrue(army.squads().stream().allMatch(s -> s.z == 300));
        plan(2700);
        assertEquals(1,army.squads().stream().filter(s -> s.z == 300).count());
        assertEquals(16,army.count(false));
        plan(3600);
        assertTrue(army.squads().stream().allMatch(s -> s.z == 100));
    }

    @Test void noEnergyPostponesOperationsAndLossOfArmsReducesFutureWaves() {
        assertEquals(0,general.plan(army,front,map,Profile.BLITZ,1,6,2,0,0,17));
        assertEquals(0,general.operation());
        for (long time : List.of(300L,900L,1200L))
            general.plan(army,front,map,Profile.BLITZ,1,6,48,0,time,17);
        assertTrue(army.fighters().stream().noneMatch(f -> f.archer() || f.heavy()));
        assertEquals(10,army.count(false));
    }

    @Test void allFrontsRespectRestAfterDefeatAndTwoFailuresForceAnotherPlan() {
        long time = 0;
        for (int i=0; i<2; ++i) {
            assertTrue(plan(time)>0);
            if (i == 0) assertEquals(1,general.lane());
            for (var f : List.copyOf(army.fighters())) army.kill(f.id,time,msg -> {});
            assertEquals(0,plan(time+300));
            long next = general.nextOperation();
            assertTrue(next >= time+300+Profile.BLITZ.minPause);
            assertEquals(0,plan(next-1));
            assertEquals(0,army.count(false));
            time = next;
        }
        assertTrue(plan(time)>0);
        assertNotEquals(1,general.lane());
    }

    @Test void generalCannotReactBeforeFieldMessageReachesIt() {
        plan(0);
        var patrol = army.squads().iterator().next();
        for (long id : patrol.members) army.fighter(id).z = 296;
        army.form("captain",16,250,280,true);
        general.observe(army,List.of(),map,100,front,msg -> {});
        plan(300);
        assertEquals(1,general.lane());
        general.observe(army,List.of(),map,600,front,msg -> {});
        plan(600);
        assertNotEquals(1,general.lane());
    }

    @Test void confirmedEncirclementCallsBackTheWholeOperationBeforeItCanSpendReserves() {
        plan(0);
        var patrol = army.squads().iterator().next();
        for (long id : patrol.members) army.fighter(id).z = 296;
        army.form("captain",16,250,310,true);
        general.observe(army,List.of(),map,100,front,msg -> {});
        plan(300);
        assertTrue(patrol.assault());
        general.observe(army,List.of(),map,600,front,msg -> {});
        assertEquals(0,plan(600));
        assertTrue(patrol.retreating());
        assertTrue(general.nextOperation() >= 600+Profile.BLITZ.minPause);
    }

    @Test void retreatHasToReachRallyPointAndRestForOneMinute() {
        var group = army.form("alex",10,250,250,true);
        group.issue("assault",250,500,army.lead(group));
        army.form(Army.ENEMY,14,250,240,true);
        for (int i=0;i<6;i++) army.kill(group.members.getLast(),0,msg -> {});
        var log = new ArrayList<String>();
        general.observe(army,List.of(),map,100,front,log::add);
        assertTrue(group.assault());
        assertTrue(log.getFirst().contains("просит помощи"));
        general.observe(army,List.of(),map,200,front,log::add);
        assertTrue(group.retreating());
        assertTrue(group.z < 250);
        assertFalse(general.canAssault(group,army,1500));
        for (long id : group.members) {
            army.fighter(id).x = group.x;
            army.fighter(id).z = group.z;
        }
        general.observe(army,List.of(),map,1600,front,log::add);
        assertFalse(general.canAssault(group,army,2799));
        assertTrue(general.canAssault(group,army,2800));
    }

    @Test void aBlockedFordRequiresHelpUntilTheExitClears() {
        front.bridge(false);
        var group = army.form("alex",8,70,350,true);
        group.issue("assault",70,500,army.lead(group));
        var hostile = army.form(Army.ENEMY,8,70,330,true);
        general.observe(army,List.of(),map,100,front,msg -> {});
        assertTrue(general.status(group,100).contains("помощь"));
        assertEquals(350,group.z);
        army.dismiss(hostile);
        general.observe(army,List.of(),map,200,front,msg -> {});
        assertTrue(group.z < 330);
    }

    @Test void obsoleteMailAndDuplicateSightingsNeverKeepAContactAlive() {
        var reports = new Recon();
        reports.send(90,301,7,8,100,500);
        reports.send(90,286,9,10,200,100);
        reports.send(90,286,3,3,200,100);
        reports.deliver(300);
        reports.deliver(600);
        assertEquals(9,reports.reports(600).getFirst().count());
        assertEquals(200,reports.reports(600).getFirst().seen());
        reports.publish(90,260,200,610);
        assertEquals(286,reports.reports(610).getFirst().z());
        reports.publish(90,266,400,620);
        assertTrue(reports.forecast(620).contains("к штабу через"));
        assertEquals("Данных недостаточно",reports.forecast(2800));
    }
}
