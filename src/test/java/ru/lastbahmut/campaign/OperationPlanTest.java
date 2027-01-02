package ru.lastbahmut.campaign;

import com.google.gson.JsonParser;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;
import ru.lastbahmut.maps.BattleMap;

import static org.junit.jupiter.api.Assertions.*;

class OperationPlanTest {
    private static final BattleMap MAP=BattleMap.load("long");
    private static final List<String> TEAM=List.of("lead","engineer","scout");
    private static final List<Campaign.Player> BASE=TEAM.stream()
            .map(id->new Campaign.Player(id,500,100,true)).toList();

    private static Campaign party() {
        var c=Campaign.start("long",1,3,4107);
        c.roster(TEAM);
        c.commanders("lead","engineer");
        return c;
    }

    private static void run(Campaign c,int ticks) {
        for(int i=0;i<ticks;i++)c.tick(BASE,List.of());
    }

    @Test void onlyCommandChoosesDirectionAndEveryParticipantSeesThePlan() {
        var c=party();
        assertNull(c.operation("intruder"));
        assertFalse(c.openFront("scout",0));
        assertFalse(c.ready("intruder",true));
        assertFalse(c.duty("intruder",2));
        assertFalse(c.duty("lead",4));
        assertTrue(c.openFront("lead",2));
        assertEquals(5,c.operation("scout").target().index());
        assertEquals("зерно",c.operation("scout").target().benefit());
        assertEquals(3,c.directions("scout").size());
        assertTrue(c.duty("lead",1));
        assertTrue(c.duty("engineer",2));
        assertFalse(c.duty("engineer",1));
        assertEquals(2,c.operation("engineer").duty());
        assertTrue(c.duty("lead",0));
        assertTrue(c.duty("scout",1));
        assertEquals(List.of("scout","engineer",""),c.operation("lead").owners());
        assertEquals(0,c.operation("lead").duty());
        assertTrue(c.ready("lead",true));
        assertTrue(c.openFront("engineer",1));
        assertEquals(0,c.operation("scout").readyCount());
        assertEquals(4,c.operation("scout").target().index());
        assertFalse(c.redirect("lead",3));
        assertTrue(c.skipPreparation());
        run(c,1);
        assertFalse(c.ready("lead",true));
        assertFalse(c.redirect("scout",3));
        assertTrue(c.redirect("engineer",3));
        c.bridge(false);
        assertTrue(c.operation("scout").summary().contains("брод"));
        assertEquals(c.operation("scout"),Campaign.load(c.save()).operation("scout"));
    }

    @Test void consentCountsDownTenSecondsAndSurvivesPauseAndRestoreWithoutSkippingProduction() {
        var c=party();
        assertTrue(c.openFront("lead",0));
        assertTrue(c.ready("lead",true));
        assertFalse(c.ready("lead",true));
        assertTrue(c.ready("scout",true));
        run(c,40);
        assertEquals(1198,c.preparationLeft());
        assertTrue(c.ready("engineer",true));
        assertEquals(10,c.operation("lead").countdown());
        run(c,199);
        assertTrue(c.ready("engineer",false));
        assertEquals(0,c.operation("lead").countdown());
        assertEquals(1189,c.preparationLeft());
        assertTrue(c.ready("engineer",true));
        run(c,80);
        c=Campaign.load(c.save());
        c.roster(TEAM);
        assertEquals(6,c.operation("scout").countdown());
        c.pause(true);
        run(c,200);
        assertEquals(6,c.preparationLeft());
        assertFalse(c.ready("lead",false));
        c.pause(false);
        run(c,119);
        assertEquals(1,c.preparationLeft());
        run(c,1);
        assertEquals(439,c.ticks());
        assertEquals(0,c.preparationLeft());
        assertEquals(0,c.operation("lead").readyCount());
        assertEquals(c.save(),Campaign.load(c.save()).save());
    }

    @Test void joiningCancelsTheCountdownAndLeavingFreesTheTask() {
        var c=party();
        assertTrue(c.duty("engineer",2));
        TEAM.forEach(id->assertTrue(c.ready(id,true)));
        run(c,160);
        c.roster(List.of("lead","engineer","scout","late"));
        assertEquals(0,c.operation("late").readyCount());
        assertEquals(4,c.operation("late").total());
        assertEquals(1192,c.preparationLeft());
        assertFalse(c.duty("late",2));
        c.roster(List.of("lead","scout","late"));
        assertNull(c.operation("engineer"));
        assertTrue(c.duty("late",2));
        assertTrue(c.ready("late",true));
        c.pause(true);
        assertTrue(c.disconnected("late"));
        assertEquals(0,c.operation("late").duty());
        assertFalse(c.operation("late").ready());
        assertFalse(c.disconnected("late"));
        c.pause(false);
        var data=JsonParser.parseString(c.save()).getAsJsonObject();
        data.getAsJsonObject("plan").addProperty("startAt",300);
        assertThrows(IllegalArgumentException.class,()->Campaign.load(data.toString()));
    }

    @Test void arrivalBriefUsesOnlyVacantTasksAndCurrentApproaches() {
        var c=party();
        assertNull(c.arrivalBrief("late"));
        assertTrue(c.openFront("lead",2));
        assertTrue(c.duty("engineer",2));
        c.roster(List.of("lead","engineer","scout","late"));
        var brief=c.arrivalBrief("late");
        assertEquals(1,brief.wing());
        assertEquals(c.operation("late").target(),brief.target());
        assertEquals(List.of(1,3),brief.vacancies());
        assertEquals(c.directions("late"),brief.routes());
        assertThrows(UnsupportedOperationException.class,()->brief.vacancies().clear());
        c.roster(TEAM);
        assertNull(c.arrivalBrief("late"));
        c.roster(List.of("lead","scout"));
        c=Campaign.load(c.save());
        c.roster(TEAM);
        assertEquals(2,c.operation("engineer").duty());
        assertEquals(0,c.operation("engineer").readyCount());
    }

    @Test void passengerGroupAndObjectiveRemainOwnedAfterJoiningDuringTheRide() {
        var c=Campaign.start("long",1,1,7);
        c.solo("lead");
        assertTrue(c.openFront("lead",2));
        var squad=c.solo().escort();
        var escort=c.passengerEscort("lead");
        int people=c.reserve();
        var rider=List.of(new Campaign.Player("lead",500,204,false));
        c.passengerRoster(Set.copyOf(escort));
        var trip=c;
        c.tick(rider,escort.stream().map(id->trip.seated(id,500,204,-1)).toList());
        c=Campaign.load(c.save());
        String sergeant=c.solo().order().status();
        assertFalse(sergeant.isEmpty());
        c.solo(null);
        c.roster(TEAM);
        c=Campaign.load(c.save());
        assertNull(c.solo());
        assertEquals(5,c.operation("scout").target().index());
        assertTrue(c.operation("scout").summary().contains(sergeant));
        assertEquals(squad,c.operation("engineer").escort());
        assertEquals(List.of(squad),c.squads("lead"));
        assertEquals(escort,c.passengerEscort("lead"));
        assertTrue(c.passengerEscort("scout").isEmpty());
        assertEquals(people,c.reserve());
        c.passengerRoster(Set.copyOf(escort));
        var after=c;
        c.tick(List.of(rider.getFirst(),BASE.get(1)),escort.stream().map(id->after.seated(id,576,355,-1)).toList());
        assertEquals(escort,c.passengerEscort("lead"));
        for(long id:escort)assertEquals(20,c.seated(id,576,355,-1).health());
        c.passengerRoster(Set.of());
        run(c,2);
        assertEquals("follow",c.assignments("lead").getFirst().action());
    }

    @Test void coopHasOnePaidShiftAfterSecuringTheVillage() {
        var c=party();
        assertTrue(c.openFront("lead",1));
        assertTrue(c.skipPreparation());
        var squad=List.of(new Campaign.Player("lead",508,750,true),new Campaign.Player("scout",508,750,true),
                new Campaign.Player("engineer",500,100,true));
        for(int i=0;i<1910;i++) {
            if(i%20==0)for(var f:c.units())
                if(!f.human() && Math.hypot(f.x()-508,f.z()-750)<24)c.killed(f.id());
            c.tick(squad,List.of());
        }
        assertTrue(c.firstShift("lead").blocked().isEmpty());
        assertFalse(c.startShift("scout",1));
        var offer=c.firstShift("engineer");
        assertEquals(600,offer.seconds());
        int reserve=c.reserve();
        assertTrue(c.startShift("engineer",1));
        assertFalse(c.startShift("lead",1));
        c=Campaign.load(c.save());
        assertEquals(reserve-offer.recipe().team,c.reserve());
        assertEquals(offer.site(),c.logistics().location(offer.recipe()));
    }

    @TestFactory List<DynamicTest> openingWithThreeStationaryPairs() {
        var runs=new ArrayList<DynamicTest>();
        for(int level=0;level<4;level++)for(int seed:new int[]{4107,91,7201}) {
            int difficulty=level;
            runs.add(DynamicTest.dynamicTest("long · "+level+" · "+seed,()->opening(difficulty,seed,false)));
        }
        return runs;
    }

    @Test void earlyStartAlsoLeavesAQuietApproach() { opening(1,4107,true); }

    /** Isolate the campaign model from the physical preparation boundary and from actual player attacks. */
    private static void opening(int difficulty,int seed,boolean early) {
        var c=Campaign.start("long",difficulty,6,seed);
        var pairs=new ArrayList<Campaign.Player>();
        for(int lane=0;lane<3;lane++) {
            var flag=MAP.flags().get(lane+3);
            for(int i=0;i<2;i++)pairs.add(new Campaign.Player("p"+pairs.size(),flag.x(),flag.z(),true));
        }
        c.roster(pairs.stream().map(Campaign.Player::id).toList());
        c.commanders("p0","p1");
        var before=c.units();
        assertTrue(c.openFront("p0",seed%3));
        assertEquals(before,c.units());
        if(early)for(var player:pairs)assertTrue(c.ready(player.id(),true));
        int remaining=early?200:Profile.LONG.preparation;
        for(int i=1;i<remaining;i++)c.tick(pairs,List.of());
        assertEquals(1,c.preparationLeft());
        int[] contact={-1,-1,-1},taken={-1,-1,-1};
        for(int i=1;i<=6000;i++) {
            c.tick(pairs,List.of());
            if(i%10!=0)continue;
            var units=c.units();
            var flags=c.objectives();
            for(int lane=0;lane<3;lane++) {
                var f=flags.get(lane+3);
                if(contact[lane]<0 && units.stream().anyMatch(u->
                        !u.human() && Math.hypot(u.x()-f.x(),u.z()-f.z())<=30))contact[lane]=i;
                if(taken[lane]<0 && f.owner().equals("human"))taken[lane]=i;
            }
        }
        System.out.printf("long level=%d seed=%d early=%s contact ticks=%s capture ticks=%s%n",
                difficulty,seed,early,Arrays.toString(contact),Arrays.toString(taken));
        assertEquals(1300,taken[0]);
        assertTrue(contact[0]<0 || contact[0]>taken[0]);
        for(int lane=1;lane<=2;lane++) {
            assertTrue(contact[lane]>0 && contact[lane]<1300);
            assertEquals(-1,taken[lane]);
            assertTrue(c.captureNear(pairs.get(2*lane).x(),750).blocked());
        }
        Campaign.load(c.save());
    }
}
