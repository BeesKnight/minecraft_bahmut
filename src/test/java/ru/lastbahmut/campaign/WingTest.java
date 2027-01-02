package ru.lastbahmut.campaign;

import com.google.gson.JsonParser;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import ru.lastbahmut.economy.Depot.Item;
import ru.lastbahmut.economy.Logistics;
import ru.lastbahmut.logistics.Transport;

import static org.junit.jupiter.api.Assertions.*;

class WingTest {
    private static List<String> team(int n) {return IntStream.rangeClosed(1,n).mapToObj(i->"p"+i).toList();}
    private static Campaign party(int n) {
        var c=Campaign.start("long",1,n,4107);
        c.roster(team(n));
        c.commanders("p1","");
        return c;
    }
    private static List<Campaign.Player> online(List<String> team) {
        return team.stream().map(id->new Campaign.Player(id,500,100,true)).toList();
    }
    private static Campaign reload(Campaign c) {
        var copy=Campaign.load(c.save());
        copy.commanders("p1","");
        return copy;
    }

    @ParameterizedTest @ValueSource(ints={7,8,9,10,11,12})
    void separateDecisionsButOneReadyVoteAndBudget(int count) {
        var c=party(count);
        int right=count/2,left=count-right;
        String senior="p"+(left+1);
        String friend="p"+count;
        assertNull(c.wing("unregistered"));
        assertTrue(c.mayPlan("p1"));
        assertTrue(c.mayPlan(senior));
        assertFalse(c.mayPlan(friend));
        assertFalse(c.wing(senior).headquarters());
        assertTrue(c.wing("p1").headquarters());
        assertFalse(c.openFront(friend,2));
        assertEquals(1,c.wing("p1").number());
        assertEquals(2,c.wing(friend).number());
        assertEquals(left,c.wing(friend).firstCount());
        assertEquals(right,c.wing(friend).secondCount());
        assertNotEquals(c.operation("p1").target(),c.operation(friend).target());
        assertTrue(c.openFront(senior,2));
        assertTrue(c.openFront("p1",0));
        assertEquals(3,c.operation("p2").target().index());
        assertEquals(5,c.operation(friend).target().index());
        assertEquals(c.operation(friend).target(),c.wing("p2").other());
        assertEquals(c.operation("p2").target(),c.wing(friend).other());
        assertTrue(c.duty("p2",1,500,100));
        assertTrue(c.duty(friend,1,500,100));
        assertFalse(c.duty(senior,1,500,100));
        assertEquals("p2",c.operation("p1").owners().getFirst());
        assertEquals(friend,c.operation(senior).owners().getFirst());
        int reserve=c.reserve();
        assertTrue(c.hireWorkers(2));
        assertEquals(reserve-2,c.wing(friend).reserve());
        assertEquals(reserve-2,c.wing("p2").reserve());
        assertFalse(c.prioritize(senior,2));
        assertTrue(c.prioritize("p1",2));
        assertFalse(c.prioritize("p1",2));
        assertEquals(2,c.wing(friend).priority());
        for(var id:team(count))assertTrue(c.ready(id,true));
        assertEquals(10,c.operation("p1").countdown());
        assertTrue(c.openFront(senior,1));
        assertEquals(0,c.operation("p1").readyCount());
        assertEquals(3,c.operation("p2").target().index());
        var copy=reload(c);
        assertEquals(c.wing(friend),copy.wing(friend));
        assertEquals(c.operation(friend),copy.operation(friend));
        assertEquals(c.operation("p2"),copy.operation("p2"));
        assertEquals(c.save(),copy.save());
        for(var id:team(count))assertTrue(copy.ready(id,true));
        var all=online(team(count));
        for(int i=0;i<200;i++)copy.tick(all,List.of());
        assertEquals(0,copy.preparationLeft());
        assertTrue(copy.redirect(senior,5));
        assertFalse(copy.redirect(friend,4));
        assertEquals(3,copy.operation("p2").target().index());
        assertEquals(5,copy.operation(friend).target().index());
    }

    @Test void cannotSwitchAnotherPlayerOrLeaveAnEmptyGroup() {
        var c=party(7);
        assertFalse(c.wing("stranger",2,500,100));
        assertFalse(c.wing("p1",1,500,100));
        assertFalse(c.wing("p2",2,160,750));
        assertFalse(c.wing("p2",2,Double.NaN,100));
        assertFalse(c.wing("p2",2,501,320));
        assertTrue(c.duty("p2",1,500,100));
        assertFalse(c.duty("p2",0,160,750));
        assertFalse(c.duty("p2",2,160,750));
        assertFalse(c.duty("p2",0));
        assertEquals(1,c.operation("p2").duty());
        assertTrue(c.duty("p2",0,508,218));
        assertTrue(c.duty("p2",1,500,100));
        assertTrue(c.ready("p1",true));
        assertTrue(c.wing("p2",2,476,111));
        assertEquals(0,c.operation("p1").readyCount());
        assertEquals("",c.operation("p1").owners().getFirst());
        assertEquals(0,c.operation("p2").duty());
        assertEquals(1,c.wing("p3").number());
        assertTrue(c.wing("p3",2,500,100));
        assertTrue(c.wing("p4",2,160,250));
        assertFalse(c.wing("p1",2,500,100));
        assertTrue(c.wing("p2",1,500,100));
        assertTrue(c.wing("p1",2,500,100));
        assertTrue(c.mayPlan("p2"));
        assertFalse(c.mayPlan("p5"));
    }

    @Test void arrivalDepartureAndReentryAtSixAndSeven() {
        var c=party(6);
        assertNull(c.wing("p1"));
        assertTrue(c.openFront("p1",2));
        assertTrue(c.duty("p6",1));
        c.roster(team(7));
        assertEquals(1,c.wing("p6").number());
        assertEquals(1,c.operation("p6").duty());
        assertEquals(5,c.operation("p6").target().index());
        assertEquals(2,c.wing("p7").number());
        var other=c.operation("p7").target();
        assertTrue(c.prioritize("p1",2));
        c.roster(team(6));
        assertNull(c.wing("p6"));
        assertEquals(other,c.operation("p1").target());
        assertNull(c.operation("p7"));
        c=reload(c);
        c.roster(team(7));
        assertNotEquals(c.operation("p6").target(),c.operation("p4").target());
        assertFalse(c.prioritize("p2",2));
        assertEquals(7,c.operation("p7").total());
        c.roster(List.of());
        assertNull(c.operation("p1"));
        c.roster(team(3));
        assertEquals(3,c.operation("p1").total());
        assertNull(c.wing("p1"));
        assertEquals(c.save(),reload(c).save());
    }

    @Test void seniorIsReplacedOnDisconnectAndCannotReclaimAnotherPlayersTask() {
        var c=party(12);
        assertTrue(c.openFront("p7",2));
        assertTrue(c.duty("p7",1,500,100));
        assertTrue(c.disconnected("p7"));
        assertFalse(c.mayPlan("p7"));
        assertTrue(c.mayPlan("p8"));
        assertTrue(c.duty("p8",1,500,100));
        var connected=new ArrayList<>(team(12));
        connected.remove("p7");
        c.tick(online(connected),List.of());
        assertTrue(c.openFront("p8",0));
        assertEquals(3,c.operation("p12").target().index());
        c.tick(online(team(12)),List.of());
        assertTrue(c.mayPlan("p7"));
        assertFalse(c.mayPlan("p8"));
        assertEquals("p8",c.operation("p7").owners().getFirst());
        assertFalse(c.duty("p7",1,500,100));
        assertTrue(c.duty("p8",0,500,100));
        assertTrue(c.duty("p7",1,500,100));
        c.commanders("p1","p10");
        assertTrue(c.mayPlan("p10"));
        assertFalse(c.mayPlan("p7"));
    }

    @ParameterizedTest @ValueSource(booleans={true,false})
    void lastCrateServesHeadquartersPriorityUnlessAnotherOrderIsUrgent(boolean urgent) {
        var c=party(7);
        assertTrue(c.openFront("p1",0));
        assertTrue(c.openFront("p5",2));
        assertTrue(c.prioritize("p1",2));
        var l=c.logistics();
        int west=l.create(160,220,30),east=l.create(840,220,30);
        assertTrue(west>0 && east>0);
        assertTrue(l.deposit(2,Map.of(Item.SHELLS,6)));
        int first=l.order(Logistics.Mode.REQUEST,2,west,Item.SHELLS,6,6,3,Transport.WAGON,0,
                Logistics.Path.AUTO,null,60,"");
        int second=l.order(Logistics.Mode.REQUEST,2,east,Item.SHELLS,6,6,3,Transport.WAGON,0,
                Logistics.Path.AUTO,null,60,"");
        assertTrue(first>0 && second>0);
        if(urgent)assertTrue(l.manage(first,"urgent"));
        c=reload(c);
        var all=online(team(7));
        for(int i=0;i<300;i++)c.tick(all,List.of());
        l=c.logistics();
        int served=urgent?west:east,blocked=urgent?east:west;
        assertEquals(6,l.incoming(served,Item.SHELLS));
        assertEquals(0,l.incoming(blocked,Item.SHELLS));
        assertEquals(0,l.available(2).getOrDefault(Item.SHELLS,0));
        assertTrue(c.wing("p1").shortage().contains("№"+blocked),c.wing("p1").shortage());
        assertEquals("",c.wing("p5").shortage());
        var resumed=reload(c);
        assertEquals(c.wing("p1").shortage(),resumed.wing("p1").shortage());
        assertEquals(6,resumed.logistics().incoming(served,Item.SHELLS));
    }

    @Test void aThreatClosesTheChangeOfDutyUntilTheEnemyLeaves() {
        var c=party(7);
        var all=online(team(7));
        assertTrue(c.skipPreparation());
        assertTrue(c.duty("p2",1,500,100));
        var hostile=c.units().stream().filter(u->!u.human()).findFirst().orElseThrow();
        c.tick(all,List.of(new Campaign.Presence(hostile.id(),518,218,20)));
        assertFalse(c.duty("p2",0,508,218));
        assertFalse(c.wing("p2",2,508,218));
        assertEquals(1,c.operation("p2").duty());
        c.tick(all,List.of(new Campaign.Presence(hostile.id(),500,4800,20)));
        assertTrue(c.wing("p2",2,508,218));
        assertEquals(0,c.operation("p2").duty());
        assertEquals(2,c.wing("p2").number());
    }

    @Test void disconnectedSeniorsYieldAuthorityEvenIfTheyHadNoTask() {
        var c=party(7);
        assertTrue(c.disconnected("p5"));
        assertTrue(c.mayPlan("p6"));
        assertFalse(c.openFront("p5",2));
        assertFalse(c.disconnected("p5"));
        c.commanders("p1","p7");
        assertTrue(c.mayPlan("p7"));
        c.tick(List.of(new Campaign.Player("p7",500,100,false),
                new Campaign.Player("p6",500,100,true)),List.of());
        assertTrue(c.mayPlan("p6"));
        assertFalse(c.mayPlan("p7"));
        assertTrue(c.openFront("p6",2));
        assertEquals(5,c.operation("p7").target().index());
        c.tick(online(team(7)),List.of());
        assertTrue(c.mayPlan("p7"));
        assertFalse(c.mayPlan("p6"));
    }

    @Test void diminishedRosterDoesNotKeepAFreightPreferenceAndInactiveOrdersDoNotWarn() {
        var c=party(7);
        var l=c.logistics();
        int center=l.create(508,220,30),east=l.create(840,220,30);
        assertTrue(c.openFront("p5",2));
        assertTrue(c.prioritize("p1",2));
        assertTrue(l.deposit(2,Map.of(Item.SHELLS,6)));
        var orders=new ArrayList<Integer>();
        for(int slot:List.of(center,east))
            orders.add(l.order(Logistics.Mode.REQUEST,2,slot,Item.SHELLS,6,6,3,Transport.WAGON,0,
                    Logistics.Path.AUTO,null,60,""));
        c.roster(team(6));
        var all=online(team(6));
        for(int i=0;i<300;i++)c.tick(all,List.of());
        assertEquals(6,l.incoming(center,Item.SHELLS));
        assertEquals(0,l.incoming(east,Item.SHELLS));
        assertTrue(l.shortage().contains("№"+east));
        assertTrue(l.manage(orders.getLast(),"pause"));
        assertEquals("",l.shortage());
    }

    @Test void pausedDisconnectReleasesDutyAndRestoresOnlyAnUnclaimedPost() {
        var c=party(12);
        assertTrue(c.duty("p7",1,500,100));
        assertTrue(c.duty("p8",2,500,100));
        assertTrue(c.ready("p7",true));
        c.pause(true);
        assertTrue(c.disconnected("p7"));
        assertTrue(c.disconnected("p8"));
        c=reload(c);
        assertFalse(c.mayPlan("p7"));
        assertTrue(c.mayPlan("p9"));
        assertEquals(0,c.operation("p7").readyCount());
        assertEquals(List.of("","",""),c.operation("p9").owners());
        c.pause(false);
        assertFalse(c.duty("p7",1,500,100));
        assertTrue(c.duty("p9",2,500,100));
        assertTrue(c.reconnected("p7"));
        assertFalse(c.reconnected("p7"));
        assertTrue(c.reconnected("p8"));
        assertEquals(List.of("p7","p9",""),c.operation("p7").owners());
        assertTrue(c.mayPlan("p7"));
        assertFalse(c.operation("p7").ready());
        assertEquals(c.save(),reload(c).save());
    }

    @Test void aChangedObjectiveCancelsAnAbsentVolunteersPreviousAssignment() {
        var c=party(7);
        assertTrue(c.duty("p5",2,500,100));
        assertTrue(c.disconnected("p5"));
        assertTrue(c.openFront("p6",2));
        assertTrue(c.reconnected("p5"));
        assertEquals(0,c.operation("p5").duty());
        assertEquals(5,c.operation("p5").target().index());
    }

    @Test void departingElevenPlayersKeepsOrdersAndTheOriginalBudget() {
        var c=party(12);
        assertTrue(c.prioritize("p1",2));
        assertTrue(c.openFront("p7",2));
        assertTrue(c.duty("p12",1,500,100));
        assertTrue(c.duty("p1",1,500,100));
        c.recruit("p12",6);
        long squad=c.squads("p12").getFirst();
        c.order("p12",squad,"hold",500,100);
        int reserve=c.reserve();
        var target=c.operation("p12").target();
        var orders=c.assignments("p12");
        c.roster(List.of("p12"));
        c.commanders("p12","");
        c=Campaign.load(c.save());
        c.commanders("p12","");
        assertEquals(orders,c.assignments("p12"));
        assertEquals(reserve,c.reserve());
        assertEquals(target,c.operation("p12").target());
        assertEquals(1,c.operation("p12").duty());
        assertNull(c.operation("p1"));
        assertNull(c.wing("p12"));
        assertTrue(c.mayPlan("p12"));
    }

    @Test void returningVolunteerKeepsTheSameWingWhenItsRouteIsStillAvailable() {
        var c=party(7);
        assertTrue(c.duty("p7",2,500,100));
        var original=c.operation("p7").target();
        c.roster(team(6));
        c=reload(c);
        var reordered=new ArrayList<>(team(6));
        reordered.addFirst("p7");
        c.roster(reordered);
        assertEquals(2,c.wing("p7").number());
        assertEquals(2,c.operation("p7").duty());
        assertEquals(original,c.operation("p7").target());
        assertEquals(c.save(),reload(c).save());
    }

    @Test void inactiveVolunteerCannotTakeAJobOrAcceptTheOffensive() {
        var c=party(6);
        c.tick(List.of(new Campaign.Player("p1",500,100,false),
                new Campaign.Player("p2",500,100,true)),List.of());
        assertFalse(c.mayPlan("p1"));
        assertFalse(c.duty("p1",2));
        assertFalse(c.ready("p1",true));
        assertTrue(c.duty("p2",2));
        assertTrue(c.ready("p2",true));
        c.tick(online(team(6)),List.of());
        assertTrue(c.mayPlan("p1"));
        assertTrue(c.duty("p1",3));
        assertTrue(c.ready("p1",true));
    }

    @Test void damagedRolesAndUnknownMembershipRejected() {
        var c=party(7);
        assertTrue(c.duty("p1",1));
        var data=JsonParser.parseString(c.save()).getAsJsonObject();
        data.getAsJsonObject("plan").getAsJsonObject("second").getAsJsonArray("owners").set(0,
                new com.google.gson.JsonPrimitive("p1"));
        assertThrows(IllegalArgumentException.class,()->Campaign.load(data.toString()));
        var other=JsonParser.parseString(c.save()).getAsJsonObject();
        other.getAsJsonObject("plan").getAsJsonArray("right").add("stranger");
        assertThrows(IllegalArgumentException.class,()->Campaign.load(other.toString()));
    }
}
