package ru.lastbahmut.solo;

import static org.junit.jupiter.api.Assertions.*;

import com.google.gson.JsonParser;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import ru.lastbahmut.campaign.Campaign;
import ru.lastbahmut.campaign.Campaign.Player;
import ru.lastbahmut.front.Front;
import ru.lastbahmut.maps.BattleMap;
import ru.lastbahmut.maps.BattleMap.Point;
import ru.lastbahmut.military.Army;

class SoloTest {
    private static final String HERO="soldier";
    private static List<Player> at(Point pos,boolean active) {
        return List.of(new Player(HERO,pos.x()+.5,pos.z()+.5,active));
    }
    private static void secure(Campaign c,Point target) {
        var players=at(target,true);
        for(int t=0;t<1320;t++) {
            if(t%20==0)for(var f:c.units())
                if(!f.human() && Math.hypot(f.x()-target.x(),f.z()-target.z())<24)c.killed(f.id());
            c.tick(players,List.of());
        }
    }

    @Test void onlyExplicitlyStartedSoloCampaignPaysForAnOrdinaryControllablePatrol() {
        var multi=Campaign.start("blitz",1,2,1);
        multi.solo(HERO);
        assertNull(multi.solo());
        for(var mode:List.of("blitz","normal","long")) {
            var c=Campaign.start(mode,1,1,1);
            var map=BattleMap.load(mode);
            int before=c.reserve(),kits=c.kits(),size=mode.equals("blitz")?3:6;
            assertNull(c.solo());
            c.solo(HERO);
            c.solo(HERO);
            assertEquals(before-size,c.reserve());
            assertEquals(kits-size,c.kits());
            long id=c.solo().escort();
            assertEquals(List.of(id),c.squads(HERO));
            assertEquals(size,c.units().stream().filter(u->u.squad()==id).count());
            c.order(HERO,id,"hold",map.spawn(true).x(),map.spawn(true).z());
            c.command(HERO,""+id,"add_SIGNAL_patrol",map.spawn(true).x(),map.spawn(true).z()+20);
            for(int i=0;i<120;i++)c.tick(at(map.spawn(true),true),List.of());
            c=Campaign.load(c.save());
            assertEquals("hold",c.assignments(HERO).getFirst().action());
            assertEquals(1,c.commands(HERO).get(id).queue().size());
            c.solo(null);
            assertNull(c.solo());
            assertEquals(List.of(id),c.squads(HERO));
        }
    }

    @Test void adoptingThePaidEscortNeverRecruitsOrOverwritesItsOrders() {
        var c=Campaign.start("long",1,1,7);
        c.recruit(HERO,6);
        var squad=c.squads(HERO).getFirst();
        c.order(HERO,squad,"hold",500,100);
        int reserve=c.reserve();
        var escort=Solo.adopt(HERO,10,squad);
        assertTrue(escort.owns(HERO));
        assertEquals(squad,escort.escort());
        assertEquals(reserve,c.reserve());
        assertEquals("hold",c.assignments(HERO).getFirst().action());
        assertThrows(IllegalArgumentException.class,()->Solo.adopt("@guard",10,squad));
    }

    @Test void helpRequiresTheSameNearbyVisibleMedicAndUsesOneRealDressingEvenAcrossSave() {
        var c=Campaign.start("normal",1,1,21);
        var base=BattleMap.load("normal").spawn(true);
        var patient=at(base,false);
        c.solo(HERO);
        long id=c.solo().escort();
        assertEquals(3,c.commands(HERO).get(id).bandages());
        for(int i=0;i<40;i++) {
            c.tick(patient,List.of());
            assertFalse(c.soloAid(base.x(),base.z(),fighter->true));
        }
        assertTrue(c.solo().work()>0);
        c.tick(patient,List.of());
        assertFalse(c.soloAid(base.x(),base.z(),fighter->false));
        assertEquals(0,c.solo().work());
        for(int i=1;i<=Solo.TREATMENT;i++) {
            c.tick(patient,List.of());
            if(i==90)c=Campaign.load(c.save());
            assertEquals(i==Solo.TREATMENT,c.soloAid(base.x(),base.z(),fighter->true));
        }
        assertFalse(c.soloAid(base.x(),base.z(),fighter->true));
        assertEquals(0,c.solo().work());
        assertEquals(2,c.commands(HERO).get(id).bandages());
        assertEquals("follow",c.assignments(HERO).getFirst().action());
    }

    @Test void dynamicWinterPointsToTheYardBeforeItOffersAnyAdvance() {
        var c=Campaign.reserveWinter(4,List.of(HERO),1,4107,true);
        assertTrue(c.land(4));
        int reserve=c.reserve();
        var yard=c.openingBattle();
        var squad=c.solo().escort();
        assertEquals(yard.x(),c.operation(HERO).target().x());
        assertEquals(yard.z(),c.arrivalBrief(HERO).target().z());
        c.tick(at(BattleMap.load("long").spawn(true),true),List.of());
        var order=c.solo().order();
        assertEquals("lastbahmut.04.solo.yard",order.key());
        assertEquals(List.of(),order.args());
        assertEquals(yard.x(),order.x());
        assertEquals(yard.z(),order.z());
        c=Campaign.load(c.save());
        assertEquals(order,c.solo().order());
        assertEquals(List.of(squad),c.squads(HERO));
        assertEquals(reserve,c.reserve());
        c.roster(List.of(HERO,"late"));
        assertNull(c.solo());
        assertEquals(squad,c.operation("late").escort());
        assertEquals(yard.x(),c.operation("late").target().x());
        assertEquals(reserve,c.reserve());
    }

    @Test void unattendedOpeningEscortCoversTheYardUnlessThePlayerOrdersOtherwise() {
        var c=Campaign.reserveWinter(15,List.of(HERO),1,4107,true);
        assertTrue(c.land(15));
        var yard=c.openingBattle();
        var far=at(BattleMap.load("long").flags().get(4),true);
        c.tick(far,List.of());
        var assignment=c.assignments(HERO).getFirst();
        assertEquals(yard.x(),assignment.targetX());
        assertEquals(yard.z(),assignment.targetZ());
        assertEquals("follow",assignment.action());
        c=Campaign.load(c.save());
        c.tick(far,List.of());
        assertEquals(yard.x(),c.assignments(HERO).getFirst().targetX());
        assertEquals(yard.z(),c.assignments(HERO).getFirst().targetZ());
        c.order(HERO,assignment.id(),"follow",0,0);
        c.tick(far,List.of());
        assertEquals((int)far.getFirst().z(),c.assignments(HERO).getFirst().targetZ());
        c.order(HERO,assignment.id(),"hold",500,100);
        c.tick(far,List.of());
        assertEquals("hold",c.assignments(HERO).getFirst().action());
        assertEquals(100,c.assignments(HERO).getFirst().targetZ());
    }

    @Test void aLostFighterDoesNotCancelTheInitialYardWatch() {
        var c=Campaign.reserveWinter(23,List.of(HERO),1,4107,true);
        assertTrue(c.land(23));
        var squad=c.solo().escort();
        var far=at(BattleMap.load("long").flags().get(4),true);
        c.tick(far,List.of());
        long casualty=c.units().stream().filter(u->u.squad()==squad && !c.isCommander(u.id()))
                .findFirst().orElseThrow().id();
        c.killed(casualty);
        c=Campaign.load(c.save());
        c.tick(far,List.of());
        assertEquals(c.openingBattle().z(),c.assignments(HERO).getFirst().targetZ());
        assertEquals(5,c.units().stream().filter(u->u.squad()==squad).count());
    }

    @Test void aSeatedEscortStopsTreatingAndKeepsItsOrderUntilDismount() {
        var c=Campaign.start("normal",1,1,21);
        var base=BattleMap.load("normal").spawn(true);
        c.solo(HERO);
        c.tick(at(base,false),List.of());
        assertFalse(c.soloAid(base.x(),base.z(),fighter->true));
        assertEquals(1,c.solo().work());
        var riders=Set.copyOf(c.passengerEscort(HERO));
        c.passengerRoster(riders);
        c.tick(at(base,false),List.of());
        assertEquals(0,c.solo().work());
        assertFalse(c.soloAid(base.x(),base.z(),fighter->true));
        assertEquals(0,c.solo().work());
        assertEquals("lastbahmut.04.solo.status.aboard",c.solo().statusHint().key());
        c=Campaign.load(c.save());
        assertEquals("follow",c.assignments(HERO).getFirst().action());
        assertEquals(riders,Set.copyOf(c.passengerEscort(HERO)));
        assertEquals("lastbahmut.04.solo.status.aboard",c.solo().statusHint().key());
    }

    @Test void winterPreparationOffersTheFrontWithoutTouringRearFlags() {
        var map=BattleMap.load("long");
        var c=Campaign.start("long",1,1,2);
        c.solo(HERO);
        var loaded=Campaign.load(c.save());
        assertNull(loaded.solo().order());
        int arrows=loaded.arrows();
        var player=at(map.flags().getFirst(),true);
        for(int i=0;i<120;i++)loaded.tick(player,List.of());
        assertNull(loaded.solo().order());
        assertEquals(0,loaded.solo().completed());
        assertEquals(List.of(3,4,5),loaded.directions(HERO).stream().map(WinterGoals.Route::index).toList());
        assertEquals(arrows,loaded.arrows());
        assertTrue(loaded.skipPreparation());
        for(int i=0;i<10;i++)loaded.tick(player,List.of());
        assertEquals(map.flags().get(3).z(),loaded.solo().order().z());
    }

    @Test void earlyOffensiveUsesChosenLaneAndDoesNotFastForwardOrAllowASecondStart() {
        var map=BattleMap.load("long");
        var atBase=at(map.spawn(true),true);
        for(int lane=0;lane<3;lane++) {
            var c=Campaign.start("long",1,1,1);
            assertFalse(c.openFront(HERO,lane));
            c.solo(HERO);
            c.tick(atBase,List.of());
            assertTrue(c.canOpenFront(HERO));
            assertFalse(c.openFront("another",lane));
            assertFalse(c.openFront(HERO,-1));
            assertFalse(c.openFront(HERO,3));
            assertTrue(c.openFront(HERO,lane));
            assertFalse(c.openFront(HERO,0));
            assertEquals(1,c.ticks());
            c=Campaign.load(c.save());
            var target=map.flags().get(3+lane);
            for(int t=0;t<40;t++)c.tick(atBase,List.of());
            assertEquals(41,c.ticks());
            assertEquals(0,c.preparationLeft());
            assertEquals(target.x(),c.solo().order().x());
            assertEquals(target.z(),c.solo().order().z());
            assertEquals("lastbahmut.04.solo.winter."+(lane+3),c.solo().order().key());
            assertEquals(List.of("0"),c.solo().order().args());
            secure(c,target);
            assertEquals("human",c.objectives().get(3+lane).owner());
            assertTrue(c.firstShift(HERO).waitSeconds()>0);
            assertFalse(c.startShift(HERO,lane));
            for(int t=0;t<600;t++)c.tick(at(target,true),List.of());
            c=Campaign.load(c.save());
            assertEquals(0,c.preparationLeft());
            var offer=c.firstShift(HERO);
            assertEquals(120,offer.seconds());
            assertEquals("",offer.blocked());
            assertFalse(c.startShift(HERO,(lane+1)%3));
            assertFalse(c.startShift("another",lane));
            int people=c.reserve();
            assertTrue(c.startShift(HERO,lane));
            assertFalse(c.startShift(HERO,lane));
            assertEquals(people-offer.recipe().team,c.reserve());
            assertEquals(offer.site(),c.logistics().location(offer.recipe()));
            assertNull(Campaign.load(c.save()).firstShift(HERO));
        }
        assertFalse(Campaign.start("long",1,2,2).openFront(HERO,0));
    }

    @Test void otherMapsRetainTheirFirstTwoPreparationTasks() {
        var map=BattleMap.load("normal");
        var c=Campaign.start("normal",1,1,2);
        c.solo(HERO);
        c.tick(at(map.spawn(true),true),List.of());
        assertNotNull(c.solo().order());
        var first=c.solo().order();
        assertEquals("lastbahmut.04.solo.muster",first.key());
        assertEquals(List.of("0"),first.args());
        var escort=c.solo().statusHint();
        assertEquals("lastbahmut.04.solo.status.escort.medical",escort.key());
        assertEquals(List.of(Long.toString(c.solo().escort()),"6","2","3"),escort.args());
        assertEquals(escort,Campaign.load(c.save()).solo().statusHint());
        c.solo().skip(c.ticks());
        for(int i=0;i<10;i++)c.tick(at(map.spawn(true),true),List.of());
        assertNotEquals(first.caption(),c.solo().order().caption());
        assertEquals("lastbahmut.04.solo.forge",c.solo().order().key());
        assertEquals(List.of(),c.solo().order().args());
        assertEquals(c.solo().order(),Campaign.load(c.save()).solo().order());
    }

    @Test void objectivesReactToRealCapturesWithoutARewardOnLoad() {
        var map=BattleMap.load("long");
        var c=Campaign.start("long",1,1,2);
        c.solo(HERO);
        c.tick(at(map.spawn(true),true),List.of());
        assertNull(c.solo().order());
        assertTrue(c.skipPreparation());
        var flag=map.flags().get(4);
        secure(c,flag);
        assertEquals("human",c.objectives().get(4).owner());
        assertEquals(1,c.solo().completed());
        int arrows=c.arrows();
        c=Campaign.load(c.save());
        for(int i=0;i<20;i++)c.tick(at(flag,true),List.of());
        assertEquals(1,c.solo().completed());
        assertEquals(arrows,c.arrows());
        var next=c.solo().order();
        assertTrue(flag.z()!=next.z() || flag.x()!=next.x());
    }

    @Test void checkpointNeedsConnectedSecureGroundBehindTheCasualty() {
        var rear=new Point(500,64,100);
        var map=BattleMap.load("long");
        var army=new Army();
        var front=new Front(true,map);
        for(var p:map.flags())front.addFlag(p.x(),p.z(),Front.HUMAN);
        front.supply();
        var flag=map.flags().get(22);
        var post=Relay.select(front,army,1000,flag.x(),flag.z()+160,rear,p->true);
        assertEquals(flag.z()-32,post.z());
        var blocked=Relay.select(front,army,1000,flag.x(),flag.z()+160,rear,p->false);
        assertEquals(rear,blocked);
        army.form(Army.ENEMY,1,flag.x(),flag.z(),true);
        var safer=Relay.select(front,army,1000,flag.x(),flag.z()+160,rear,p->true);
        assertTrue(Math.hypot(safer.x()-flag.x(),safer.z()-flag.z())>100);
        assertTrue(safer.z()<flag.z());
        assertEquals(rear,Relay.select(front,army,1000,500,130,rear,p->true));
        var isolated=new Front(true,map);
        for(var p:map.flags())isolated.addFlag(p.x(),p.z(),p.z()==flag.z()?Front.HUMAN:Front.MOB);
        isolated.supply();
        assertEquals(rear,Relay.select(isolated,army,1000,flag.x(),flag.z()+160,rear,p->true));
    }

    @Test void successiveDeferralsSurviveReloadAndExpireIndividually() {
        var c=Campaign.start("long",1,1,1);
        c.solo(HERO);
        var player=at(BattleMap.load("long").spawn(true),true);
        assertTrue(c.skipPreparation());
        for(int i=0;i<2;i++)c.tick(player,List.of());
        var first=c.solo().order();
        long start=c.ticks();
        var seen=new HashSet<String>();
        // Three supplied approaches. Never send a new player across the map to a distant magnet.
        for(int i=0;i<3;i++) {
            var goal=c.solo().order();
            assertNotNull(goal);
            assertEquals(750,goal.z());
            assertTrue(seen.add(goal.x()+"/"+goal.z()),goal.toString());
            c.solo().skip(c.ticks());
            c=Campaign.load(c.save());
            for(int t=0;t<10;t++)c.tick(player,List.of());
        }
        assertNull(c.solo().order());
        assertTrue(c.solo().waiting(c.ticks()).contains("119 с"));
        assertEquals("lastbahmut.04.solo.status.deferred",c.solo().waitingHint(c.ticks()).key());
        assertEquals(List.of("119"),c.solo().waitingHint(c.ticks()).args());
        for(int t=30;t<2399;t++)c.tick(player,List.of());
        assertEquals(start+2399,c.ticks());
        assertNull(c.solo().order());
        c.tick(player,List.of());
        var back=c.solo().order();
        assertNotNull(back);
        assertEquals(first.x(),back.x());
        assertEquals(first.z(),back.z());
        assertEquals(0,c.solo().completed());
    }

    @Test void legacyDeferralIsHonouredAndCorruptTimersAreRejected() {
        var c=Campaign.start("normal",1,1,3);
        c.solo(HERO);
        var raw=JsonParser.parseString(c.save()).getAsJsonObject();
        var objectives=raw.getAsJsonObject("solo").getAsJsonObject("objectives");
        objectives.remove("deferred");
        objectives.addProperty("skipped","MUSTER-0");
        objectives.addProperty("ignoreUntil",1200);
        var loaded=Campaign.load(raw.toString());
        loaded.tick(at(BattleMap.load("normal").spawn(true),true),List.of());
        assertTrue(loaded.solo().order().caption().contains("кузнице"));
        var migrated=JsonParser.parseString(loaded.save()).getAsJsonObject();
        var delayed=migrated.getAsJsonObject("solo").getAsJsonObject("objectives").getAsJsonObject("deferred");
        assertEquals(1200,delayed.get("MUSTER-0").getAsLong());
        delayed.addProperty("MUSTER-0",3000);
        assertThrows(IllegalArgumentException.class,()->Campaign.load(migrated.toString()));
    }

    @Test void corruptSavedOrderCannotAssignMyEscortToTheEnemy() {
        var c=Campaign.start("normal",1,1,5);
        c.solo(HERO);
        var raw=JsonParser.parseString(c.save()).getAsJsonObject();
        raw.getAsJsonObject("solo").addProperty("escort",c.units().stream().filter(u->!u.human()).findFirst().orElseThrow().squad());
        assertThrows(IllegalArgumentException.class,()->Campaign.load(raw.toString()));
    }
}
