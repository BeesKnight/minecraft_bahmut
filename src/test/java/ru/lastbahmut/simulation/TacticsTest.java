package ru.lastbahmut.simulation;

import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.Test;
import ru.lastbahmut.maps.BattleMap;
import ru.lastbahmut.military.Approach.Task;
import ru.lastbahmut.military.Army;

class TacticsTest {
    @Test void aPostAndAnAssignedShelterOverrideAStalePursuit() {
        var squad=add(82,455);
        var f=army.lead(squad);
        f.local=false;
        march.tactics.update(army,1);
        f.engagement.stand(1,90,460);
        f.post=new ru.lastbahmut.military.CommandPlan.Post(f.id,"Бойница",82,456);
        march.tactics.position(squad,f,0,0);
        assertEquals(82.5,f.targetX);
        assertEquals(456.5,f.targetZ);
        f.post=null;
        squad.issue("shelter",81,451,f);
        f.targetX=81.5;
        f.targetZ=451.5;
        march.tactics.position(squad,f,0,0);
        assertEquals(81.5,f.targetX);
        assertEquals(451.5,f.targetZ);
    }

    @Test void aColumnDoesNotFollowAPassengerOrAStationaryPost() {
        var squad=add(82,455);
        var lead=army.lead(squad);
        lead.post=new ru.lastbahmut.military.CommandPlan.Post(lead.id,"Бойница",82,455);
        var passenger=army.fighter(squad.members.get(1));
        army.passengerRoster(java.util.Set.of(passenger.id));
        var first=army.fighter(squad.members.get(2));
        var second=army.fighter(squad.members.get(3));
        first.x=85;
        second.x=83;
        var plan=squad.plan();
        plan.formation=ru.lastbahmut.military.CommandPlan.Formation.COLUMN;
        var drill=new Drill(march.navigation());
        drill.begin(army,squad,80,500);
        for(long id:squad.members.subList(0,4))drill.assign(plan,army.fighter(id),80,500);
        assertEquals(82.5,lead.targetX);
        assertEquals(first.x,second.targetX);
        assertEquals(first.z,second.targetZ);
    }

    private final Army army=new Army();
    private final March march=new March(BattleMap.load("blitz"));
    private Army.Squad add(int x,int z) {
        var squad=army.form("a",6,x,z,true);
        squad.issue("assault",80,500,army.lead(squad));
        army.lead(squad).local=true;
        return squad;
    }

    @Test void theRearRespondsToNearbyContactWithoutReissuingAnOrder() {
        var a=add(62,455);
        var b=add(82,455);
        var c=add(101,455);
        var d=add(80,444);
        march.tactics.update(army,1);
        assertEquals(Task.RIGHT,march.tactics.task(a));
        assertEquals(Task.PUSH,march.tactics.task(b));
        assertEquals(Task.LEFT,march.tactics.task(c));
        assertEquals(Task.RESERVE,march.tactics.task(d));
        march.tactics.update(army,41);
        assertEquals(Task.RESERVE,march.tactics.task(d));
        march.tactics.contact(b,45);
        march.tactics.update(army,51);
        assertEquals(Task.PUSH,march.tactics.task(d));
        assertEquals(80,d.x);
        assertEquals(500,d.z);
        for(var s:army.squads())assertTrue(Math.hypot(s.approach.postX-80,s.approach.postZ-500)<=8.01);
        assertNotEquals(a.approach.postX,b.approach.postX);
    }

    @Test void flanksExpireAndNewOrdersImmediatelyCancelTheManeuver() {
        var s=add(63,455);
        add(91,455);
        march.tactics.update(army,1);
        assertEquals(Task.RIGHT,march.tactics.task(s));
        march.tactics.update(army,241);
        assertEquals(Task.PUSH,march.tactics.task(s));
        s.issue("retreat",60,420,army.lead(s));
        assertNull(s.approach);
        assertEquals(Task.MARCH,march.tactics.task(s));
    }

    @Test void anExplosionGivesAReachableShortDetourWithoutMovingTheEntity() {
        var s=add(82,455);
        var lead=army.lead(s);
        lead.local=true;
        var far=army.lead(add(83,430));
        march.tactics.update(army,1);
        march.tactics.burst(army,81,455,6,1);
        march.move(army,true,false);
        assertEquals(80,lead.x);
        assertEquals(455,lead.z);
        assertTrue(lead.distance2(lead.targetX,lead.targetZ)<=16.01);
        assertTrue(march.navigation().clear(lead.x,lead.z,lead.targetX,lead.targetZ));
        assertEquals(0,far.shelterUntil);
        march.tactics.update(army,41);
        march.move(army,true,false);
        assertTrue(lead.targetZ>475);
        lead.shelterUntil=999999;
        assertThrows(IllegalArgumentException.class,()->march.tactics.validate(army,41));
    }

    @Test void noOneWaitsForeverForContact() {
        add(70,455);
        add(90,455);
        var r=add(80,442);
        march.tactics.update(army,1);
        assertEquals(Task.RESERVE,march.tactics.task(r));
        march.tactics.update(army,161);
        assertEquals(Task.PUSH,march.tactics.task(r));
    }

    @Test void theSameManeuverStartsWithOrWithoutAProjectionAndHighBurstsDoNotScatterTheGroundFloor() {
        var lead=army.lead(add(63,455));
        var ally=army.lead(add(91,455));
        lead.local=false;
        ally.local=false;
        march.tactics.update(army,1);
        assertEquals(Task.RIGHT,march.tactics.task(army.squad(lead.squad)));
        march.tactics.burst(army,lead.x,90,lead.z,6,1);
        assertEquals(0,lead.shelterUntil);
        march.tactics.burst(army,lead.x,64,lead.z,6,2);
        assertTrue(lead.shelterUntil>2);
    }
}
