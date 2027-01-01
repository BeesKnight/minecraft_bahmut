package ru.lastbahmut.engineering;

import com.google.gson.Gson;
import org.junit.jupiter.api.Test;
import ru.lastbahmut.campaign.Campaign;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

final class WorkOrderTest {
    @Test void bridgeDutyReservesOneWorkerAcrossReloadAndReleasesOnlyOnce() {
        var c=Campaign.start("long",1,2,42);
        var job=new WorkOrder(1,-1,600,3,8,"scout");
        assertFalse(job.callBridgeCrew(c));
        c.bridge(false);
        int reserve=c.reserve(),materials=c.materials();
        assertFalse(new WorkOrder(2,0,600,3,8,"scout").callBridgeCrew(c));
        assertTrue(job.callBridgeCrew(c));
        assertFalse(job.callBridgeCrew(c));
        assertEquals(reserve-1,c.reserve());
        var codec=new Gson();
        for(int tick=0;tick<1200;tick++) {
            if(tick==600) {
                job=codec.fromJson(codec.toJson(job),WorkOrder.class);
                c=Campaign.load(c.save());
                assertTrue(job.duty());
                assertEquals(1,c.workersHired());
            }
            assertEquals(tick==1199,job.advance(List.of("crew-bridge"),Set.of(),new HashSet<>(),c::spendMaterial));
        }
        job.releaseBridgeCrew(c);
        job.releaseBridgeCrew(c);
        assertEquals(reserve,c.reserve());
        assertEquals(materials-8,c.materials());
        assertEquals(0,c.workersHired());
    }

    @Test void sortingAndChargesAreStableAcrossSaveAndReload() {
        var a=new WorkOrder(1,0,10,2,4,"a");
        var b=new WorkOrder(2,1,10,1,2,"a");
        var c=new WorkOrder(3,2,10,1,0,"a");
        var jobs=new ArrayList<>(List.of(c,a,b));
        jobs.sort(WorkOrder.ORDER);
        assertEquals(List.of(b,c,a),jobs);
        var used=new HashSet<String>();
        AtomicInteger stock=new AtomicInteger(12);
        for(var job:jobs) assertFalse(job.advance(job.workers,Set.of(),used,n->stock.addAndGet(-n)>=0));
        assertEquals(10,stock.get());
        assertEquals(10,b.percent());
        assertEquals(0,c.percent());
        assertEquals("Бригада занята",a.status);
        var gson=new Gson();
        var copy=gson.fromJson(gson.toJson(b),WorkOrder.class);
        assertEquals(b.remaining,copy.remaining);
        assertEquals(b.id,copy.id);
        for (int i=1;i<10;i++) assertEquals(i==9,copy.advance(copy.workers,Set.of(),new HashSet<>(),
                n->{ fail("Already charged"); return false; }));
        assertEquals(100,copy.percent());
    }

    @Test void pendingWorkDoesNotConsumeAvailableWorkersOrSupplies() {
        var job=new WorkOrder(1,0,10,3,7,"a");
        var used=new HashSet<String>();
        assertFalse(job.advance(List.of(),Set.of(),used,n->{ fail("No staff");return true; }));
        assertFalse(job.advance(job.workers,Set.of(),used,n->false));
        assertFalse(job.paid);
        assertTrue(job.status.contains("7"));
        assertTrue(used.isEmpty());
        assertEquals(100,job.remaining);
        assertFalse(job.advance(List.of("a","b","c"),Set.of("b"),used,n->true));
        assertEquals(78,job.remaining);
        assertEquals(Set.of("a","b","c"),used);
        assertTrue(job.canManage("a",false));
        assertFalse(job.canManage("b",false));
        assertTrue(job.canManage("b",true));
        assertThrows(IllegalArgumentException.class,()->WorkOrder.checkedPriority(0));
        assertThrows(IllegalArgumentException.class,()->WorkOrder.checkedPriority(6));
    }

    @Test void cancellingAPlanReleasesOnlyItsOwnFootprintOnce() {
        var plan=new WorkOrder(10,0,120,1,1,"builder");
        var repair=new WorkOrder(11,1,40,2,1,"repairer");
        var bridge=new WorkOrder(12,-1,600,3,8,"repairer");
        var sites=new ArrayList<>(List.of("plan","gun"));
        var jobs=new ArrayList<>(List.of(plan,repair,bridge));
        assertFalse(plan.cancel(jobs,sites,"other",false,true));
        assertTrue(plan.cancel(jobs,sites,"builder",false,true));
        assertFalse(plan.cancel(jobs,sites,"builder",false,true));
        assertEquals(11,repair.id);
        assertEquals(0,repair.site);
        assertEquals(-1,bridge.site);
        assertTrue(repair.cancel(jobs,sites,"leader",true,false));
        assertEquals(List.of("gun"),sites);
        assertEquals(List.of(bridge),jobs);
    }

    @Test void oldSnapshotKeepsWorkAndAlreadySpentMaterials() {
        var job=new Gson().fromJson("""
            {"site":3,"remaining":266,"workers":["first","helper"]}
            """,WorkOrder.class);
        job.migrate(7,40);
        job.migrate(8,50);
        assertEquals(7,job.id);
        assertTrue(job.paid);
        assertEquals(400,job.total);
        assertEquals(266,job.remaining);
        assertEquals("first",job.owner);
        assertEquals(3,job.priority);
        assertFalse(job.advance(job.workers,Set.of(),new HashSet<>(),n->{fail();return false;}));
        assertEquals(250,job.remaining);
    }

    @Test void eightSectionsAreAdjacentAndNeverOverlapInAnyDirection() {
        for(int[] axis:new int[][]{{0,1},{0,-1},{1,0},{-1,0}}) {
            var line=Blueprint.ahead("trench",100,110,axis[0],axis[1]);
            var cells=new HashSet<Blueprint.Cell>();
            for(int i=0;i<8;i++) {
                var section=line.section(i);
                if (i>0) assertFalse(section.intersects(line.section(i-1)));
                for(var cell:section.cells(100)) assertTrue(cells.add(cell));
            }
            assertEquals(48,cells.size());
            assertThrows(IllegalArgumentException.class,()->line.section(8));
        }
    }
}
