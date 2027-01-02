package ru.lastbahmut.campaign;

import com.google.gson.JsonParser;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class PostWatchTest {
    private static final List<Campaign.Player> ONLINE=List.of(new Campaign.Player("a",508,750,true),
            new Campaign.Player("b",508,750,true),new Campaign.Player("c",508,750,true));

    private static void run(Campaign c,int ticks) {
        for(int i=0;i<ticks;i++) {
            if(i%20==0)for(var f:c.units())if(!f.human() && f.z()<1200)c.killed(f.id());
            c.tick(ONLINE,List.of());
        }
    }

    private static Campaign village(boolean claimed) {
        var c=Campaign.start("long",1,3,4107);
        c.roster(List.of("a","b","c"));
        c.commanders("a","");
        if(claimed)assertTrue(c.duty("c",1));
        assertTrue(c.skipPreparation());
        run(c,2000);
        return c;
    }

    private static long patrol(Campaign c) {
        return JsonParser.parseString(c.save()).getAsJsonObject().getAsJsonObject("postWatch").get("team").getAsLong();
    }
    private static List<Campaign.Unit> group(Campaign c,long id) {
        return c.units().stream().filter(u->u.squad()==id).toList();
    }

    @Test void eachMagnetKeepsAnArcherAndTheGatePatrolComesFromTheOriginalBudget() {
        for(int size=3;size<=12;size++) {
            var c=Campaign.start("long",1,size,4107);
            int people=4*size;
            var guards=c.units().stream().filter(Campaign.Unit::human).toList();
            assertEquals(people,guards.size());
            assertEquals(Profile.LONG.men(size),c.reserve()+guards.size());
            long id=patrol(c);
            assertEquals(3,group(c,id).size());
            assertEquals(3,guards.stream().filter(u->u.squad()!=id && "archer".equals(u.role()))
                    .map(Campaign.Unit::squad).distinct().count());
            Campaign.load(c.save());
        }
    }

    @Test void volunteerKeepsControlAndAnUnclaimedPostReceivesTheSamePaidPatrolOnFoot() {
        var c=village(true);
        long id=patrol(c);
        assertTrue(group(c,id).stream().allMatch(u->u.z()<150));
        int reserve=c.reserve();
        assertTrue(c.duty("c",0));
        run(c,60);
        assertTrue(c.operation("a").summary().contains("идёт к знамени"),c.operation("a").summary());
        assertTrue(group(c,id).stream().allMatch(u->u.z()<180 && u.targetZ()>700));
        c=Campaign.load(c.save());
        run(c,5200);
        assertTrue(c.operation("b").summary().contains("держит знамя"),c.operation("b").summary());
        assertEquals(3,group(c,id).size());
        assertTrue(group(c,id).stream().allMatch(u->Math.hypot(u.x()-508,u.z()-750)<12));
        assertEquals(reserve,c.reserve());
        assertTrue(c.duty("b",1));
        assertFalse(c.duty("a",1));
        assertEquals("b",c.operation("c").owners().getFirst());
        c=Campaign.load(c.save());
        run(c,40);
        assertTrue(group(c,id).stream().allMatch(u->u.z()>700 && u.targetZ()<150));
        assertTrue(c.duty("b",0));
        run(c,80);
        assertTrue(group(c,id).stream().allMatch(u->u.targetZ()<150),"No second assignment before the return");
    }

    @Test void anInjuredSergeantsSuccessorInheritsTheRecallAndNeverReplacesCasualties() {
        var c=village(false);
        long id=patrol(c);
        var sergeant=group(c,id).stream().filter(u->c.isCommander(u.id())).findFirst().orElseThrow();
        assertTrue(group(c,id).stream().allMatch(u->u.targetZ()>700));
        c.killed(sergeant.id());
        assertTrue(c.operation("a").summary().contains("смену сержанта"));
        assertTrue(c.duty("a",1));
        var restored=Campaign.load(c.save());
        run(restored,120);
        assertEquals(2,group(restored,id).size());
        assertTrue(group(restored,id).stream().allMatch(u->u.targetZ()<150));
        assertTrue(group(restored,id).stream().anyMatch(u->restored.isCommander(u.id())));
        group(restored,id).forEach(u->restored.killed(u.id()));
        assertTrue(restored.duty("a",0));
        run(restored,20);
        assertTrue(group(Campaign.load(restored.save()),id).isEmpty());
    }

    @Test void redirectingOrSplittingThePartyRecallsThePatrolBeforeSaving() {
        var c=village(false);
        long id=patrol(c);
        var second=Campaign.load(c.save());
        c.commanders("a","");
        assertTrue(c.redirect("a",3));
        c=Campaign.load(c.save());
        run(c,120);
        assertTrue(group(c,id).stream().allMatch(u->u.targetZ()<150));
        second.roster(List.of("a","b","c","d","e","f","g"));
        second=Campaign.load(second.save());
        run(second,120);
        assertTrue(group(second,id).stream().allMatch(u->u.targetZ()<150));
    }

    @Test void aRearAlarmAndAStrandedMemberPreventReuseOfThePatrol() {
        var c=village(false);
        run(c,800);
        long id=patrol(c);
        var enemy=c.units().stream().filter(u->!u.human() && u.z()>4000).findFirst().orElseThrow();
        var incursion=new Campaign.Presence(enemy.id(),508,250,20);
        for(int i=0;i<25;i++)c.tick(ONLINE,List.of(incursion));
        assertTrue(group(c,id).stream().allMatch(u->u.targetZ()<150));
        var lost=group(c,id).getFirst();
        var away=new Campaign.Presence(lost.id(),lost.x(),lost.z(),20);
        c.killed(enemy.id());
        for(int i=0;i<1500;i++)c.tick(ONLINE,List.of(away));
        assertTrue(group(c,id).stream().allMatch(u->u.targetZ()<150));
        assertEquals(lost.z(),group(c,id).getFirst().z());
        assertTrue(c.operation("a").summary().contains("возвращается"));
    }

    @Test void joiningASmallerGameDoesNotManufactureAReplacementWatch() {
        var c=Campaign.start("long",1,2,4107);
        c.roster(List.of("a","b","c"));
        assertTrue(c.skipPreparation());
        run(c,2000);
        assertTrue(c.operation("a").summary().contains("нет свободного караула"));
        assertEquals(8,c.units().stream().filter(Campaign.Unit::human).count());
        assertTrue(c.duty("c",1));
        assertEquals("c",Campaign.load(c.save()).operation("b").owners().getFirst());
    }
}
