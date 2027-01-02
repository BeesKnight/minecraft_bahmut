package ru.lastbahmut.maps.routing;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import org.junit.jupiter.api.Test;
import ru.lastbahmut.maps.BattleMap;
import ru.lastbahmut.maps.MapPlan;
import ru.lastbahmut.military.Army;
import ru.lastbahmut.simulation.March;
import static org.junit.jupiter.api.Assertions.*;

/** Repeatable headless workload for the movement subsystem, not a Minecraft server TPS test. */
class RoutingLoadTest {
    private static final int WARMUP=120, TICKS=600, WAGONS=4;
    private static long heap() {
        var runtime=Runtime.getRuntime();
        return runtime.totalMemory()-runtime.freeMemory();
    }
    private static double percentile(long[] ns,double quantile) {
        Arrays.sort(ns);
        return ns[(int)Math.ceil(quantile*ns.length)-1]/1e6;
    }

    @Test void winterMarchAndConcurrentRoadChanges() {
        var map=BattleMap.load("long");
        var march=new March(map);
        var nav=march.navigation();
        var router=nav.routing();
        var army=new Army();
        var west=map.point("hollowWest");
        var east=map.point("hollowEast");
        var spawn=map.spawn(true);
        for (int i=0;i<25;i++) {
            double z=spawn.z()+100.5+6*i;
            var squad=army.form("column"+i,10,spawn.x()+.5,z,true);
            squad.issue("follow",spawn.x()+.5,z+125,army.lead(squad));
        }
        var paving=new ArrayList<MapPlan.Change>();
        for (int x=west.x()+8;x<west.x()+32;x++) for (int z=west.z()-1;z<=west.z()+1;z++)
            paving.add(new MapPlan.Change(x,map.feet(x,z)-1,z,MapPlan.Tile.POLISHED_ANDESITE));
        var fallen=List.of(new MapPlan.Change(west.x()+3,west.y(),west.z()+10,MapPlan.Tile.COBBLESTONE));
        var carts=new Routing.Position[WAGONS];
        var goals=new Routing.Position[WAGONS];
        var profile=Routing.Profile.wagon(.4,.2);
        carts[0]=Routing.Position.centre(west);
        goals[0]=Routing.Position.centre(east);
        for (int i=1;i<WAGONS;i++) {
            var a=spawn.offset(0,0,i*500);
            carts[i]=Routing.Position.centre(a);
            goals[i]=Routing.Position.centre(a.offset(0,0,500));
        }

        long[] frame=new long[TICKS],search=new long[TICKS],changes=new long[6];
        var start=router.stats();
        long initial=0,peakHeap=0,peakQueued=0,footNodes=0;
        double advance=0;
        for (int t=-WARMUP;t<TICKS;t++) {
            if (t==0) { start=router.stats(); initial=heap(); }
            long begin=System.nanoTime();
            boolean open=t<0 || (t/100)%2==1;
            if (t>=0 && t%100==0) {
                nav.changes("surface",open?List.of():paving);
                nav.changes("rubble",open?List.of():fallen);
            }
            march.move(army,open,false);
            var prior=router.stats();
            for (int i=0;i<WAGONS;i++) {
                var old=carts[i];
                carts[i]=router.step(-i-1,old,goals[i],0,profile,Routing.Conditions.OPEN);
                if (t>=0) advance+=Math.hypot(carts[i].x()-old.x(),carts[i].z()-old.z());
            }
            var stats=router.stats();
            if (t>=0) {
                frame[t]=System.nanoTime()-begin;
                if (t%100==0) changes[t/100]=frame[t];
                search[t]=stats.nanos()-prior.nanos();
                footNodes+=nav.expanded();
                peakQueued=Math.max(peakQueued,stats.queued());
                peakHeap=Math.max(peakHeap,heap());
            }
        }
        var end=router.stats();
        assertEquals(250,army.fighters().size());
        assertTrue(end.searches()>start.searches());
        assertTrue(advance>0);
        long[] active=Arrays.stream(search).filter(t->t>0).toArray();
        System.out.printf(Locale.ROOT,
                "LB-ROUTE-LOAD seed=%d npc=250 wagons=%d warmup=%d ticks=%d mutations=%d "+
                "tickP95=%.3fms tickMax=%.3fms changeP95=%.3fms planningTicks=%d searchP95=%.3fms "+
                "searchTotal=%.3fms searches=%d cacheHits=%d nodes=%d footNodes=%d queuedPeak=%d "+
                "queuedEnd=%d heapStart=%.2fMiB heapPeak=%.2fMiB distance=%.2f%n",
                map.seed(),WAGONS,WARMUP,TICKS,changes.length*3,
                percentile(frame,.95),percentile(frame,1),percentile(changes,.95),active.length,
                percentile(active,.95),(end.nanos()-start.nanos())/1e6,end.searches()-start.searches(),
                end.cacheHits()-start.cacheHits(),end.expanded()-start.expanded(),footNodes,peakQueued,
                end.queued(),initial/1048576.,peakHeap/1048576.,advance);
    }
}
