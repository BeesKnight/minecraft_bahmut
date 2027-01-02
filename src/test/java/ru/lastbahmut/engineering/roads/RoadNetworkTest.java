package ru.lastbahmut.engineering.roads;

import com.google.gson.Gson;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import ru.lastbahmut.maps.BattleMap;
import ru.lastbahmut.maps.MapPlan;
import ru.lastbahmut.maps.MapPlan.Tile;
import ru.lastbahmut.simulation.Navigation;
import static org.junit.jupiter.api.Assertions.*;
import static ru.lastbahmut.engineering.roads.RoadNetwork.*;

final class RoadNetworkTest {
    private static final Ground FLAT=(x,z)->new Terrain(64,Surface.GROUND);
    private static final Builder BUILD=(s,t)->true;
    private static final List<Node> LINE=List.of(new Node(100,50),new Node(115,50));
    private final Gson gson=new Gson();

    @Test void blastIsMeasuredFromTheRoadSurfaceAtEachHeight() {
        var roads=new RoadNetwork();
        Ground ramp=(x,z)->new Terrain(x<102?63:64,Surface.GROUND);
        int id=roads.order(0,LINE,ramp,n->true).id();
        assertEquals(Issue.NONE,roads.advance(id,roads.current(id).ticks(),ramp,BUILD));
        long before=roads.revision();
        assertEquals(0,roads.damage(102,Double.NaN,50,2,BUILD));
        assertEquals(0,roads.damage(102,65.1,50,1,BUILD));
        assertEquals(before,roads.revision());
        assertEquals(1,roads.damage(102,65.0,50,1,BUILD));
        assertTrue(roads.blocked(102,50));
        assertEquals(0,roads.damage(102,65.0,50,1,BUILD));
        assertEquals(3,roads.damage(102,64.0,50,1,BUILD));
        assertTrue(roads.paved(101,50));
        assertEquals(1,roads.damage(101,63.0,50,0,BUILD));
    }

    @Test void onlyOneHoldAndNoPaymentOnStaleOrConflictingIntent(){
        var roads=new RoadNetwork();
        var paid=new AtomicInteger();
        var quote=roads.quote(LINE,FLAT);
        assertEquals(4,quote.sections().size());
        assertEquals(Issue.FUNDS,roads.order(0,LINE,FLAT,n->false).quote().issue());
        assertEquals(0,roads.revision());
        var order=roads.order(0,LINE,FLAT,n->paid.addAndGet(n)>0);
        assertEquals(quote,order.quote());
        assertEquals(Issue.STALE,roads.order(0,LINE,FLAT,n->paid.addAndGet(n)>0).quote().issue());
        var crossing=List.of(new Node(110,44),new Node(110,55));
        assertEquals(Issue.RESERVED,roads.order(roads.revision(),crossing,FLAT,n->paid.addAndGet(n)>0).quote().issue());
        assertEquals(quote.cost(),paid.get());
        assertTrue(roads.reserved(110,50));
        assertEquals(Issue.NONE,roads.advance(order.id(),Integer.MAX_VALUE,FLAT,BUILD));
        assertTrue(roads.paved(100,51));
        assertFalse(roads.paved(110,51));
        assertEquals(quote.cost()-quote.sections().getFirst().cost(),roads.cancel(order.id(),BUILD));
        assertTrue(roads.paved(100,51));
        assertFalse(roads.reserved(110,50));
        assertEquals(0,roads.cancel(order.id(),BUILD));
    }

    @Test void changingAccessAndFailedPhysicalWritesNeverPublishASection(){
        var roads=new RoadNetwork();
        var order=roads.order(0,LINE,FLAT,n->true);
        int id=order.id(),firstTicks=roads.current(id).ticks();
        for(Surface s:List.of(Surface.BRIDGE,Surface.UNSUPPLIED,Surface.OCCUPIED,Surface.WATER,Surface.BLOCKED)) {
            Ground blocked=(x,z)->new Terrain(64,x==100 && z==50?s:Surface.GROUND);
            var q=new RoadNetwork().quote(LINE,blocked);
            assertEquals(Issue.valueOf(s.name()),q.issue());
            assertEquals(new Node(100,50),q.blockedAt());
            assertEquals(q.issue(),roads.advance(id,firstTicks,blocked,(section,stage)->fail()));
            assertEquals(order.quote().ticks(),roads.workLeft(id));
        }
        assertEquals(Issue.CHANGED,roads.advance(id,firstTicks,FLAT,(section,stage)->stage!=Stage.PAVED));
        assertFalse(roads.paved(100,50));
        assertTrue(roads.changes().stream().allMatch(c->c.tile()==Tile.DIRT));
        var restored=gson.fromJson(gson.toJson(roads),RoadNetwork.class);
        assertEquals(-1,restored.cancel(id,(section,stage)->false));
        assertTrue(restored.reserved(100,50));
        assertEquals(order.quote().cost(),restored.cancel(id,(section,stage)->stage==Stage.RESTORE));
        assertTrue(restored.changes().isEmpty());
    }

    @Test void turningStripIsContinuousAndEveryColumnPricedOnce(){
        var roads=new RoadNetwork();
        var bent=List.of(new Node(100,50),new Node(110,55),new Node(110,50),new Node(100,50));
        var q=roads.quote(bent,FLAT);
        assertTrue(q.allowed());
        var cells=new HashSet<Cell>();
        for(var s:q.sections())for(var c:s.cells())assertTrue(cells.add(c));
        assertEquals(cells.size()*12,q.ticks());
        assertTrue(cells.contains(new Cell(110,64,56,Tile.DIRT)));
        assertEquals(Issue.SLOPE,roads.quote(LINE,(x,z)->new Terrain(x<109?64:66,Surface.GROUND)).issue());
        assertEquals(Issue.INVALID,roads.quote(List.of(new Node(2,2),new Node(2,900)),FLAT).issue());
        assertEquals(Issue.INVALID,roads.quote(List.of(new Node(2,2),new Node(2,Integer.MAX_VALUE)),FLAT).issue());
        assertEquals(Issue.PROTECTED,roads.quote(List.of(new Node(0,1),new Node(1,1)),FLAT).issue());
        assertTrue(roads.quote(LINE,(x,z)->new Terrain(64,x>=105 && x<=107?Surface.ROAD:Surface.GROUND)).cost()<roads.quote(LINE,FLAT).cost());
    }

    @Test void trimmingANaturalSnowCrestHasAnUndoRecordAndSurvivesARepair(){
        var map=BattleMap.load("long");
        var nav=new Navigation(map);
        var ground=new RoadMap(map,nav::tileAt);
        var roads=new RoadNetwork();
        var line=List.of(new Node(23,15),new Node(25,15));
        int feet=map.feet(24,15);
        assertTrue(ground.at(24,15).trim());
        int id=roads.order(0,line,ground,n->true).id();
        var section=roads.current(id);
        assertEquals(Issue.NONE,roads.advance(id,section.ticks()/2,ground,BUILD));
        nav.changes("roads",roads.changes());
        assertEquals(Tile.AIR,nav.tileAt(24,feet-1,15));
        assertEquals(Tile.DIRT,nav.tileAt(24,feet-2,15));
        roads.validate(map);
        assertEquals(section.cost(),roads.cancel(id,(part,stage)->RoadMap.changes(part,stage)
                .contains(new MapPlan.Change(24,feet-1,15,Tile.SNOW_BLOCK))));
        nav.changes("roads",roads.changes());
        assertEquals(Tile.SNOW_BLOCK,nav.tileAt(24,feet-1,15));
        id=roads.order(roads.revision(),line,ground,n->true).id();
        assertEquals(Issue.NONE,roads.advance(id,section.ticks(),ground,BUILD));
        nav.changes("roads",roads.changes());
        assertEquals(Tile.POLISHED_ANDESITE,nav.tileAt(24,feet-2,15));
        assertEquals(1,roads.damage(24,15,0,BUILD));
        assertEquals(Issue.CHANGED,roads.quoteRepair(line,ground).issue());
        nav.changes("roads",roads.changes());
        int repair=roads.repair(roads.revision(),line,ground,n->true).id();
        assertTrue(repair>0);
        for(int i=0;i<2;i++) {
            assertEquals(Issue.NONE,roads.advance(repair,roads.current(repair).ticks()/2,ground,BUILD));
            nav.changes("roads",roads.changes());
            assertEquals(i==0?Tile.COBBLESTONE:Tile.AIR,nav.tileAt(24,feet-1,15));
        }
        assertEquals(Tile.POLISHED_ANDESITE,nav.tileAt(24,feet-2,15));
        roads.validate(map);
    }

    @Test void winterHollowUsesTheRealSubgradeAndResumesBuildDamageAndRepair(){
        var map=BattleMap.load("long");
        var plan=MapPlan.forMap(map);
        var nav=new Navigation(map);
        var ground=new RoadMap(map,nav::tileAt);
        var roads=new RoadNetwork();
        var a=map.point("hollowWest");
        var b=map.point("hollowEast");
        var line=List.of(new Node(a.x(),a.z()),new Node(b.x(),b.z()));
        assertEquals(Surface.BRIDGE,ground.at(map.point("bridge").x(),map.point("bridge").z()).surface());
        var blocked=roads.quote(line,ground);
        assertEquals(Issue.BLOCKED,blocked.issue(),blocked::toString);
        var removed=new ArrayList<MapPlan.Change>();
        for(var d:plan.debris())if(d.at().z()==a.z() && d.at().x()>=a.x() && d.at().x()<=b.x())
            for(var c:d.blocks())removed.add(new MapPlan.Change(c.x(),c.y(),c.z(),Tile.AIR));
        nav.changes("debris",removed);
        var q=roads.quote(line,ground);
        assertTrue(q.allowed(),q::toString);
        assertFalse(q.junctions().isEmpty());
        int id=roads.order(q.revision(),line,ground,n->n==q.cost()).id();
        var first=q.sections().getFirst();
        assertEquals(Issue.NONE,roads.advance(id,first.ticks()/2,ground,BUILD));
        nav.changes("roads",roads.changes());
        assertEquals(roads.changes(),RoadMap.changes(first,Stage.BASE));
        roads=gson.fromJson(gson.toJson(roads),RoadNetwork.class);
        roads.validate(map);
        assertEquals(q.ticks()-first.ticks()/2,roads.workLeft(id));
        while(roads.current(id)!=null){
            assertEquals(Issue.NONE,roads.advance(id,Integer.MAX_VALUE,ground,BUILD));
            nav.changes("roads",roads.changes());
        }
        assertEquals(Issue.COMPLETE,roads.quote(line,ground).issue());
        var bed=map.point("hollowBed");
        assertTrue(bed.y()<a.y());
        assertEquals(Tile.POLISHED_ANDESITE,nav.tileAt(bed.x(),bed.y()-1,bed.z()));
        var complete=roads.changes();
        assertTrue(roads.damage(bed.x(),bed.z(),2,BUILD)>0);
        nav.changes("roads",roads.changes());
        assertTrue(roads.blocked(bed.x(),bed.z()));
        assertEquals(Tile.COBBLESTONE,nav.tileAt(bed.x(),bed.y(),bed.z()));
        assertEquals(Issue.BLOCKED,roads.quote(line,ground).issue());
        var repair=roads.repair(roads.revision(),line,ground,n->n>0 && n<q.cost());
        assertTrue(repair.id()>0,repair::toString);
        assertEquals(Issue.NONE,roads.advance(repair.id(),roads.current(repair.id()).ticks()/2,ground,BUILD));
        nav.changes("roads",roads.changes());
        roads=gson.fromJson(gson.toJson(roads),RoadNetwork.class);
        roads.validate(map);
        while(roads.current(repair.id())!=null){
            assertEquals(Issue.NONE,roads.advance(repair.id(),Integer.MAX_VALUE,ground,BUILD));
            nav.changes("roads",roads.changes());
        }
        roads.validate(map);
        assertEquals(complete,roads.changes());
        assertEquals(Tile.AIR,nav.tileAt(bed.x(),bed.y(),bed.z()));
        assertEquals(Issue.COMPLETE,roads.quoteRepair(line,ground).issue());
    }
}
