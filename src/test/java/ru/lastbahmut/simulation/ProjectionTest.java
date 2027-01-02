package ru.lastbahmut.simulation;

import java.util.List;
import org.junit.jupiter.api.Test;
import ru.lastbahmut.engineering.Blueprint;
import ru.lastbahmut.maps.BattleMap;
import static org.junit.jupiter.api.Assertions.*;
import static ru.lastbahmut.simulation.Projection.Band.*;

class ProjectionTest {
    @Test void lastSupportedPoseSurvivesAirborneMotionAndAChunkRelease() {
        var nav=new Navigation(BattleMap.load("blitz"));
        var projection=new Projection();
        projection.attach(23,250.5,64,176.5);
        assertTrue(projection.belongsTo(23));
        assertFalse(projection.belongsTo(28));
        var pose=projection.observe(nav,"infantry",251.5,64.0625,176.5);
        assertEquals(new Projection.Pose(251.5,64,176.5),pose);
        assertEquals(pose,projection.observe(nav,"infantry",252.5,64.8,176.5));
        assertEquals(MODEL,projection.sample(0,false,1));
        assertEquals(pose,projection.observe(nav,"infantry",252.5,70,176.5));
        projection.attach(28,253.5,64,176.5);
        assertFalse(projection.belongsTo(23));
    }

    @Test void overlappingObserversShareOneProjectionAndOneThinkingSchedulePerUnit() {
        var units=new Projection[250];
        java.util.Arrays.setAll(units,i->new Projection());
        int full=0,local=0,decisions=0;
        // The adapter uses the smallest distance over observers, never a turn per observer.
        for(int i=0;i<units.length;i++) {
            double x=i<100?30:158;
            double closest=Double.POSITIVE_INFINITY;
            for(double observer:new double[]{0,6,12,17,18,24})
                closest=Math.min(closest,(x-observer)*(x-observer));
            var mode=units[i].sample(closest,true,0);
            if(mode==FULL)full++;
            if(mode==LOCAL)local++;
            for(int t=i%10;t<20;t+=10) if(units[i].think(i,t)) decisions++;
        }
        assertEquals(100,full);
        assertEquals(150,local);
        assertEquals(350,decisions);
        for(var unit:units) assertEquals(MODEL,unit.sample(0,false,1));
    }

    @Test void tenSecondsOfHysteresisNeverHoldAnUnloadedMob() {
        var p=new Projection();
        assertEquals(MODEL,p.sample(193*193,true,0));
        assertEquals(LOCAL,p.sample(192*192,true,1));
        assertEquals(FULL,p.sample(96*96,true,2));
        assertEquals(FULL,p.sample(150*150,true,201));
        assertEquals(LOCAL,p.sample(150*150,true,202));
        assertEquals(LOCAL,p.sample(199*199,true,401));
        assertEquals(MODEL,p.sample(199*199,true,402));
        assertEquals(FULL,p.sample(5,true,403));
        assertEquals(MODEL,p.sample(5,false,404));
        assertEquals(LOCAL,p.sample(160*160,true,405));
    }

    @Test void localCombatUsesNormalCooldownsButIdleMobsCheckHalfAsOften() {
        var p=new Projection();
        p.sample(120*120,true,30);
        assertFalse(p.think(2,30));
        assertTrue(p.think(2,40));
        p.fighting(40);
        for(int tick=40;tick<80;tick+=10)assertTrue(p.think(2,tick));
        assertFalse(p.think(2,90));
    }

    @Test void aSharedRoadLegNeverAllowsAFollowerToClipTheEdgeOfAWall() {
        var n=new Navigation(BattleMap.load("blitz"));
        n.works(List.of(new Blueprint(Blueprint.Kind.WALL,250,176,0,1)));
        var leader=n.shared(1,2,"heavy",245.5,167,245.5,191);
        assertTrue(leader.z()>177);
        var follower=n.shared(1,3,"infantry",249.5,167,249.5,191);
        assertTrue(n.clear(249.5,167,follower.x(),follower.z()));
        assertTrue(follower.z()<=175.7 || follower.x()<247);
    }
}
