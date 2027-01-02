package ru.lastbahmut.engineering.clearance;

import com.google.gson.Gson;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import ru.lastbahmut.engineering.clearance.Clearance.Area;
import ru.lastbahmut.engineering.clearance.Clearance.Status;
import ru.lastbahmut.maps.BattleMap;
import ru.lastbahmut.maps.MapPlan;
import ru.lastbahmut.maps.debris.Debris;
import static org.junit.jupiter.api.Assertions.*;
import static ru.lastbahmut.engineering.clearance.Clearance.Status.*;

final class ClearanceTest {
    private static final Gson JSON=new Gson();
    private final BattleMap map=BattleMap.load("long");
    private final MapPlan plan=MapPlan.forMap(map);
    private final Debris log=plan.debris().get(0);
    private final Debris fence=plan.debris().get(1);
    private final Area hollow=Area.strip(530,460,559,460,2);
    private final Site site=new Site();
    private Clearance clearance=new Clearance();

    ClearanceTest() { clearance.restore("winter",map); }

    private static final class Site implements Clearance.Site {
        final Map<String,Status> denied=new HashMap<>();
        final Set<MapPlan.Change> removed=new HashSet<>();
        final Map<String,Debris.Yield> received=new HashMap<>();
        boolean authorized=true,treasury=true,ack=true,intact=true;
        int payments;
        @Override public Status check(Debris d) { return denied.getOrDefault(d.id(),READY); }
        @Override public boolean authorized(String actor) { return authorized; }
        @Override public Status work(int order,String actor,Debris d,MapPlan.Change target) { return READY; }
        @Override public boolean remove(Debris slice) {
            if(!intact)return false;
            assertEquals(1,slice.blocks().size());
            assertTrue(removed.add(slice.blocks().getFirst()));
            return true;
        }
        @Override public boolean credit(String token,Debris.Yield yield) {
            payments++;
            if(!treasury)return false;
            received.putIfAbsent(token,yield);
            return ack;
        }
    }

    private void tick(int count) { for(int i=0;i<count;i++)clearance.tick(site); }
    private void restart() {
        clearance=JSON.fromJson(JSON.toJson(clearance),Clearance.class);
        clearance.restore("winter",map);
    }

    @Test void quoteUsesFootprintsAndLimitsSelectionToRegisteredOwnedObjects() {
        var q=clearance.preview(hollow,site);
        assertEquals(READY,q.status());
        assertEquals(2,q.entries().size());
        assertEquals(new Debris.Yield(10,0,0),q.materials());
        assertEquals(180,q.ticks());
        assertEquals(1,q.cover());
        assertEquals(log,clearance.preview(Area.box(540,457,540,457),site).entries().getFirst().debris());
        assertEquals(log,clearance.preview(Area.strip(537,457,540,457,0),site).entries().getFirst().debris());
        assertEquals(EMPTY,clearance.preview(Area.object("player/building"),site).status());
        assertEquals(INVALID,clearance.preview(Area.sector(map.sectors()),site).status());
        assertEquals(INVALID,clearance.preview(Area.strip(1,1,1,1,Integer.MAX_VALUE),site).status());
        assertEquals(INVALID,clearance.preview(Area.box(2,2,-1,1),site).status());
        site.denied.put(fence.id(),DENIED);
        assertEquals(1,clearance.preview(hollow,site).entries().size());
    }

    @Test void stalePrivateAndDuplicateOrdersCannotMutateOrStealClaims() {
        assertEquals(DENIED,clearance.order("p",false,0,"a",hollow,1,site).status());
        assertEquals(STALE,clearance.order("p",true,1,"a",hollow,1,site).status());
        assertEquals(INVALID,clearance.order("p",true,0,"a",hollow,6,site).status());
        assertEquals(0,clearance.revision());
        var first=clearance.order("a",true,0,"a",Area.object(log.id()),2,site);
        assertEquals(ACCEPTED,first.status());
        restart();
        assertEquals(REPEATED,clearance.order("a",true,0,"a",hollow,2,site).status());
        var second=clearance.order("b",true,1,"a",Area.object(log.id()),3,site);
        assertEquals(EXISTING,second.status());
        assertEquals(first.order(),second.order());
        assertEquals(1,clearance.revision());
        var third=clearance.order("b",true,1,"b",hollow,4,site);
        assertEquals(ACCEPTED,third.status());
        assertEquals(2,clearance.tasks(site).size());
        assertEquals(80,clearance.orders().getLast().total());
        tick(100);
        assertEquals(2,site.payments);
        assertEquals(2,site.received.size());
        assertEquals(log.kind().materials,clearance.credited(first.order()));
        assertEquals(fence.kind().materials,clearance.credited(third.order()));
        assertEquals(EMPTY,clearance.preview(hollow,site).status());
    }

    @Test void sectorSnapshotSkipsUnsafeTargetsWithoutSubscribingToFutureObjects() {
        for(var d:plan.debris())if(!d.equals(log) && !d.equals(fence))site.denied.put(d.id(),DENIED);
        site.denied.put(log.id(),FIRE);
        assertEquals(1,clearance.preview(Area.sector(0),site).blocked());
        var receipt=clearance.order("a",true,0,"a",Area.sector(0),5,site);
        assertEquals(ACCEPTED,receipt.status());
        assertEquals(fence.at().x(),clearance.tasks(site).getFirst().x());
        assertEquals(fence.blocks().getFirst(),clearance.target(receipt.order()));
        tick(81);
        assertEquals(FIRE,clearance.orders().getFirst().status());
        assertEquals(100,clearance.orders().getFirst().remaining());
        assertEquals(180,clearance.orders().getFirst().total());
        site.denied.clear();
        site.authorized=false;
        tick(120);
        assertEquals(DENIED,clearance.orders().getFirst().status());
        assertEquals(1,site.payments);
        site.authorized=true;
        tick(120);
        assertEquals(2,site.payments);
        assertTrue(clearance.orders().isEmpty());
    }

    @Test void cancellationKeepsPartialPhysicalDismantlingAndUnacknowledgedPayment() {
        site.treasury=false;
        int id=clearance.order("a",true,0,"x",hollow,1,site).order();
        tick(140);
        restart();
        assertEquals(1,clearance.pending());
        assertEquals(DENIED,clearance.cancel("a",false,clearance.revision(),"y",id).status());
        assertEquals(CANCELLED,clearance.cancel("a",true,clearance.revision(),"y",id).status());
        assertEquals(PENDING,clearance.orders().getFirst().status());
        restart();
        assertEquals(40,clearance.preview(hollow,site).ticks());
        assertEquals(REPEATED,clearance.cancel("a",true,clearance.revision(),"y",id).status());
        var next=clearance.order("b",true,clearance.revision(),"z",hollow,1,site);
        assertEquals(ACCEPTED,next.status());
        site.treasury=true;
        site.ack=false;
        tick(40);
        assertEquals(2,clearance.pending());
        assertEquals(2,site.received.size());
        restart();
        assertEquals(new Debris.Yield(0,0,0),clearance.credited(id));
        assertEquals(new Debris.Yield(0,0,0),clearance.credited(next.order()));
        site.ack=true;
        tick(1);
        assertEquals(0,clearance.pending());
        assertEquals(2,site.received.size());
        assertEquals(new Debris.Yield(6,0,0),site.received.get("winter/"+log.id()));
        assertEquals(new Debris.Yield(4,0,0),site.received.get("winter/"+fence.id()));
        int finalCount=site.payments;
        restart();
        tick(100);
        assertEquals(finalCount,site.payments);
        assertEquals(log.kind().materials,clearance.credited(id));
        assertEquals(fence.kind().materials,clearance.credited(next.order()));
        assertTrue(clearance.orders().isEmpty());
        assertEquals(log.blocks().size()+fence.blocks().size(),clearance.changes().size());
        assertTrue(clearance.changes().stream().allMatch(c->c.tile()==MapPlan.Tile.AIR));
    }

    @Test void changedBlockAtFinalStrokePreventsRewardAndOtherBlocksRemainProtected() {
        var d=plan.debris().stream().filter(r->r.blocks().stream()
                .map(c->(c.x()>>4)+(c.z()>>4)*1024).distinct().count()>1).findFirst().orElseThrow();
        clearance.order("a",true,0,"request",Area.object(d.id()),1,site);
        tick(d.kind().ticks-1);
        site.intact=false;
        tick(1);
        assertEquals(CHANGED,clearance.orders().getFirst().status());
        assertEquals(0,site.payments);
        assertEquals(d.blocks().size()-1,site.removed.size());
        restart();
        site.intact=true;
        tick(1);
        assertEquals(Set.copyOf(d.blocks()),site.removed);
        assertEquals(1,site.payments);
        assertEquals(d.kind().materials,site.received.get("winter/"+d.id()));
    }

    @Test void partialLowCoverRetainsTheSameSurveyIdAndTopAfterCancellationAndReload() {
        var p=map.point("hollowLog");
        var area=Area.object(log.id());
        assertEquals(p.y()+1,clearance.topAt(p.x(),p.z()).y());
        int order=clearance.order("a",true,0,"a",area,1,site).order();
        tick(20);
        assertEquals(p.y(),clearance.topAt(p.x(),p.z()).y());
        assertEquals(CANCELLED,clearance.cancel("a",true,clearance.revision(),"b",order).status());
        restart();
        assertEquals(p.y(),clearance.topAt(p.x(),p.z()).y());
        assertEquals(log.id(),clearance.preview(area,site).entries().getFirst().debris().id());
        assertEquals(ACCEPTED,clearance.order("a",true,clearance.revision(),"c",area,1,site).status());
        tick(80);
        assertNull(clearance.topAt(p.x(),p.z()));
        assertNull(clearance.topAt(-1,p.z()));
        assertNull(clearance.topAt(p.x(),Integer.MAX_VALUE));
        restart();
        assertNull(clearance.topAt(p.x(),p.z()));
        assertEquals(1,site.payments);
    }

    @Test void alteredObjectDefersWithoutFundingItsRemovalOrBlockingTheOtherJob() {
        int order=clearance.order("a",true,0,"a",hollow,1,site).order();
        tick(30);
        site.denied.put(log.id(),CHANGED);
        tick(81);
        assertEquals(CHANGED,clearance.orders().getFirst().status());
        assertEquals(fence.kind().materials,clearance.credited(order));
        restart();
        tick(50);
        assertEquals(70,clearance.orders().getFirst().remaining());
        assertTrue(clearance.tasks(site).isEmpty());
        site.denied.clear();
        tick(70);
        assertTrue(clearance.orders().isEmpty());
        assertEquals(new Debris.Yield(10,0,0),clearance.credited(order));
        assertEquals(2,site.payments);
    }

    @Test void loadingUnregisteredWorkDoesNotCreateSalvage() {
        clearance.order("a",true,0,"req",hollow,2,site);
        tick(1);
        var corrupted=JSON.fromJson(JSON.toJson(clearance).replace(log.id(),"own/wall"),Clearance.class);
        assertThrows(IllegalStateException.class,()->corrupted.restore("winter",map));
    }
}
