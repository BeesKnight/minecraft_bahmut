package ru.lastbahmut.maps.routing;

import java.util.Arrays;
import java.util.Random;
import org.junit.jupiter.api.Test;
import ru.lastbahmut.maps.BattleMap;
import ru.lastbahmut.maps.BattleMap.Point;
import ru.lastbahmut.maps.MapPlan;
import static org.junit.jupiter.api.Assertions.*;
import static ru.lastbahmut.maps.routing.Routing.*;
import static ru.lastbahmut.maps.routing.Routing.Surface.*;

class RoutingTest {
    private static final Profile WAGON=Profile.wagon(.4,.2), FOOT=Profile.foot(.2);

    /** One-cell lanes in this fixture already represent swept, clearance-tested corridors. */
    private static final class Grid implements Terrain {
        final Surface[][] surface;
        final int[][] heights;
        long revision;
        Grid(int width,int length) {
            surface=new Surface[length][width];
            heights=new int[length][width];
            for (int[] row:heights) Arrays.fill(row,64);
        }
        void set(int x,int z,Surface s) { surface[z][x]=s; revision++; }
        void row(int z,Surface s) { Arrays.fill(surface[z],s); revision++; }
        @Override public int width() { return surface[0].length; }
        @Override public int length() { return surface.length; }
        @Override public long revision() { return revision; }
        @Override public int floor(int x,int y,int z) { return surface[z][x]==null?0:heights[z][x]; }
        @Override public Surface surface(int x,int y,int z) { return surface[z][x]; }
        @Override public boolean clear(Position a,Position b,Profile p) {
            return surface[a.v()][b.u()]!=null && surface[b.v()][a.u()]!=null;
        }
    }

    private static final Point A=new Point(0,64,0), B=new Point(80,64,0);

    @Test void elapsedTimeSelectsTheFastestPhysicalRouteInBothDirections() {
        for (int extra:new int[]{20,60}) {
            var grid=new Grid(81,extra+1);
            grid.row(0,SNOW);
            var router=new Routing(grid);
            assertEquals(400,router.route(A,B,WAGON).ticks(),1e-8);
            for (int z=1;z<=extra;z++) { grid.set(0,z,ROAD); grid.set(80,z,ROAD); }
            grid.row(extra,ROAD);
            if (extra==20) { grid.set(0,0,ROAD); grid.set(80,0,ROAD); }
            for (boolean reverse:new boolean[]{false,true}) {
                var trip=router.route(reverse?B:A,reverse?A:B,WAGON);
                assertEquals(Status.READY,trip.status());
                assertEquals(extra==20?120:80,trip.length(),1e-8);
                assertEquals(extra==20?300:400,trip.ticks(),1e-8);
                assertEquals(400,router.route(A,B,FOOT).ticks(),1e-8);
            }
            grid.row(0,ROAD);
            assertEquals(200,router.route(A,B,WAGON).ticks(),1e-8);
            assertEquals(400,router.route(A,B,FOOT).ticks(),1e-8);
            assertEquals(Status.ARRIVED,router.route(A,A,WAGON).status());
            grid.set(80,0,null);
            assertEquals(Status.NO_PATH,router.route(A,B,WAGON).status());
        }
    }

    @Test void incrementalSearchRestartsDuringConstructionAndReusesOnlyCurrentRoutes() {
        var grid=new Grid(81,1);
        grid.row(0,SNOW);
        var router=new Routing(grid);
        var search=router.search(A,B,WAGON);
        for (int i=0;i<10;i++) assertEquals(Status.CALCULATING,search.advance(2,1).status());
        grid.row(0,ROAD);
        var trip=search.advance(100,Long.MAX_VALUE);
        assertEquals(200,trip.ticks(),1e-8);
        assertEquals(2,router.stats().searches());
        assertSame(trip,router.route(A,B,WAGON));
        assertEquals(1,router.stats().cacheHits());
        grid.set(5,0,null);
        assertEquals(Failure.DISCONNECTED,search.advance(100,Long.MAX_VALUE).failure());
        assertEquals(3,router.stats().searches());
    }

    @Test void activeTripFindsNewFasterLaneAndStopsBeforeNewObstacle() {
        var grid=new Grid(81,3);
        grid.row(0,SNOW);
        grid.row(1,SNOW);
        grid.row(2,SNOW);
        var router=new Routing(grid);
        var p=Position.centre(A);
        var to=Position.centre(B);
        for (int i=0;i<10;i++) p=router.step(1,p,to,0,WAGON,Conditions.OPEN);
        assertEquals(.5,p.z());
        grid.row(2,ROAD); // Entirely outside the previous path
        for (int i=0;i<35;i++) p=router.step(1,p,to,0,WAGON,Conditions.OPEN);
        assertEquals(2.5,p.z());
        assertTrue(router.cartTicks(1)<200);
        for (int z=0;z<3;z++) grid.set(22,z,null);
        for (int i=0;i<60;i++) p=router.step(1,p,to,0,WAGON,Conditions.OPEN);
        assertEquals(Status.NO_PATH,router.status(1));
        assertTrue(p.x()<22);
        assertEquals(Double.POSITIVE_INFINITY,router.cartTicks(1));
        grid.set(22,2,ROAD);
        for (int i=0;i<250;i++) p=router.step(1,p,to,0,WAGON,Conditions.OPEN);
        assertEquals(Status.ARRIVED,router.status(1));
        assertEquals(to,p);
    }

    @Test void slopeSurfaceWeatherAndDelayPreserveFractionalMovement() {
        var grid=new Grid(25,1);
        for (int x=0;x<25;x++) {
            grid.set(x,0,x%2==0?ROAD:SNOW);
            grid.heights[0][x]=64+(x%5==1?1:0);
        }
        var router=new Routing(grid);
        var conditions=new Conditions() {
            @Override public double factor(int x,int y,int z) { return .5; }
            @Override public double delay(int x,int y,int z) { return x==15?17:0; }
        };
        var p=Position.centre(A);
        var to=new Position(24.5,64,.5);
        var narrow=new Profile(.8,.8,3,1,1,.4,.2,.4,.4);
        var r=router.search(p,to,0,narrow,conditions).advance(100,Long.MAX_VALUE);
        double length=14+10*Math.sqrt(2);
        assertEquals(length,r.length(),1e-8);
        assertEquals(length*7.5+17,r.ticks(),1e-8);
        int actual=0;
        while (router.status(9)!=Status.ARRIVED && actual<500) {
            p=router.step(9,p,to,0,narrow,conditions);
            assertEquals(r.at(++actual),p);
        }
        assertEquals((int)Math.ceil(r.ticks()),actual);
        var heavy=new Profile(2,4,3,1,.25,.3,.2,.3,.3);
        assertEquals(Status.NO_PATH,router.route(A,new Point(24,64,0),heavy).status());
    }

    @Test void destinationZoneAccessAndWeatherHaveTheirOwnRevision() {
        var grid=new Grid(81,5);
        for (int z=0;z<5;z++) grid.row(z,SNOW);
        var router=new Routing(grid);
        var access=new Conditions() {
            int state;
            @Override public long revision() { return state; }
            @Override public boolean allows(int x,int y,int z) { return state!=1 || x!=55; }
            @Override public double factor(int x,int y,int z) { return state==2?.5:1; }
        };
        var search=router.search(new Position(2.5,64,2.5),new Position(80.5,64,2.5),2,WAGON,access);
        assertEquals(380,search.advance(1000,Long.MAX_VALUE).ticks(),1e-8);
        access.state=1;
        assertEquals(Status.NO_PATH,search.advance(1000,Long.MAX_VALUE).status());
        access.state=2;
        assertEquals(760,search.advance(1000,Long.MAX_VALUE).ticks(),1e-8);
    }

    @Test void fractionalReloadRetainsTheGridBoundAfterTheFirstEdge() {
        var g=new Grid(241,81);
        for (int z=0;z<g.length();z++) g.row(z,SNOW);
        for (int x=0;x<g.width();x++) g.set(x,20+Math.max(0,x-200),ROAD);
        var goal=new Position(240.5,64,60.5);
        var from=new Position(.5,64,20.3);
        // A fresh planner has no route cache. The test bounds work, not machine speed.
        var router=new Routing(g);
        var result=router.search(from,goal,0,Profile.wagon(.3,.15),Conditions.OPEN)
                .advance(500,Long.MAX_VALUE);
        assertEquals(Status.READY,result.status());
        assertEquals(Math.hypot(1,.2)+199+40*Math.sqrt(2),result.length(),1e-8);
        assertEquals(result.length()/.3,result.ticks(),1e-8);
        assertEquals(from,result.start());
        assertEquals(goal,result.at(result.ticks()));
    }

    @Test void resumedDiagonalAccountsForTheShortIntermediateSurface() {
        var g=new Grid(2,2);
        g.row(0,ROAD);
        g.row(1,ROAD);
        g.set(1,0,SNOW);
        var r=new Routing(g);
        var from=new Position(.2,64,.1);
        var to=new Position(1.5,64,1.5);
        var route=r.search(from,to,0,WAGON,Conditions.OPEN).advance(20,Long.MAX_VALUE);
        double length=Math.hypot(1.3,1.4), snow=length*(.9/1.4-.8/1.3);
        assertEquals(length,route.length(),1e-8);
        assertEquals((length-snow)/.4+snow/.2,route.ticks(),1e-8);
        assertEquals(SNOW,route.segments().get(1).surface());
        assertEquals(snow,route.segments().get(1).length(),1e-8);
        assertEquals(to,route.at(route.ticks()));
    }

    @Test void roadFoundationCannotAccelerateARealWagonOrRepairTheBrokenBridge() {
        var map=BattleMap.load("long");
        var router=new Routing(map);
        var a=map.point("hollowBed").offset(-4,0,0);
        var b=a.offset(7,0,0);
        var snow=router.route(a,b,WAGON);
        assertEquals(35,snow.ticks(),1e-8);
        for (int x=a.x();x<=b.x();x++)
            router.change(new MapPlan.Change(x,a.y()-1,a.z(),MapPlan.Tile.DIRT));
        var base=router.route(a,b,WAGON);
        assertEquals(snow.ticks(),base.ticks(),1e-8);
        assertNotEquals(snow.revision(),base.revision());
        for (int x=a.x();x<=b.x();x++)
            router.change(new MapPlan.Change(x,a.y()-1,a.z(),
                    MapPlan.Tile.POLISHED_ANDESITE));
        var paved=router.route(a,b,WAGON);
        assertEquals(17.5,paved.ticks(),1e-8);
        assertFalse(paved.sections().isEmpty());
        assertTrue(paved.sections().stream().allMatch(s->s.revision()==paved.revision()));

        var bridge=map.point("bridge");
        var bank=bridge.offset(0,0,map.riverRadius()+4);
        assertEquals(Status.READY,router.route(bank,bridge,WAGON).status());
        router.bridge(false);
        router.road(bridge.x(),bridge.z(),true);
        assertEquals(Status.NO_PATH,router.route(bank,bridge,WAGON).status());
        router.bridge(true);
        assertEquals(Status.READY,router.route(bank,bridge,WAGON).status());
    }

    @Test void compareWithIndependentDijkstraOnRandomSmallMaps() {
        var random=new Random(3059);
        for (int i=0;i<120;i++) {
            var grid=new Grid(10,10);
            for (int z=0;z<10;z++) for (int x=0;x<10;x++) {
                grid.set(x,z,switch(random.nextInt(5)) {
                    case 0 -> null;
                    case 1,2 -> SNOW;
                    default -> ROAD;
                });
                grid.heights[z][x]+=random.nextInt(2);
            }
            grid.set(0,0,ROAD);
            grid.set(9,9,SNOW);
            var router=new Routing(grid);
            var from=new Point(0,grid.heights[0][0],0);
            var to=new Point(9,grid.heights[9][9],9);
            double reference=dijkstra(grid);
            var forward=router.route(from,to,WAGON);
            assertEquals(reference,forward.ticks(),1e-8,"map "+i);
            assertEquals(reference,router.route(to,from,WAGON).ticks(),1e-8,"reverse "+i);
            assertEquals(forward,new Routing(grid).route(from,to,WAGON));
        }
    }

    private static double dijkstra(Grid g) {
        double[] d=new double[100];
        boolean[] closed=new boolean[100];
        Arrays.fill(d,Double.POSITIVE_INFINITY);
        d[0]=0;
        while (true) {
            int best=-1;
            for (int i=0;i<100;i++)
                if (!closed[i] && Double.isFinite(d[i]) && (best<0 || d[i]<d[best])) best=i;
            if (best<0 || best==99) return d[99];
            closed[best]=true;
            int x=best%10,z=best/10;
            for (int v=Math.max(0,z-1);v<=Math.min(9,z+1);v++)
                for (int u=Math.max(0,x-1);u<=Math.min(9,x+1);u++) {
                    if (g.surface[v][u]==null || g.surface[v][x]==null || g.surface[z][u]==null) continue;
                    int index=v*10+u;
                    double distance=Math.sqrt(Math.abs(g.heights[v][u]-g.heights[z][x])+Math.abs(u-x)+Math.abs(v-z));
                    double seconds=(g.surface[v][u]==SNOW?2.5:1.25)+(g.surface[z][x]==SNOW?2.5:1.25);
                    d[index]=Math.min(d[index],d[best]+distance*seconds);
                }
        }
    }
}
