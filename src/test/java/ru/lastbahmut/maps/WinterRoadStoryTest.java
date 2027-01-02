package ru.lastbahmut.maps;

import com.google.gson.Gson;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import ru.lastbahmut.campaign.Campaign;
import ru.lastbahmut.economy.Depot.Item;
import ru.lastbahmut.engineering.clearance.Clearance;
import ru.lastbahmut.engineering.clearance.Clearance.Status;
import ru.lastbahmut.engineering.roads.RoadMap;
import ru.lastbahmut.engineering.roads.RoadNetwork;
import ru.lastbahmut.engineering.roads.RoadNetwork.Node;
import ru.lastbahmut.maps.debris.Debris;
import ru.lastbahmut.maps.routing.Routing;
import static org.junit.jupiter.api.Assertions.*;

/** The same relief, obstructions, campaign stock, crew-time ledger and moving cursor as the server.
 * Platform block writes and the physical delivery are tested separately. */
class WinterRoadStoryTest implements Clearance.Site {
    private final BattleMap map=BattleMap.load("long");
    private final BattleMap.Point west=map.point("hollowWest"), east=map.point("hollowEast");
    private final List<Node> line=List.of(new Node(west.x(),west.z()),new Node(east.x(),east.z()));
    private Campaign campaign=Campaign.start("long",1,3,4107);
    private Clearance clearance=new Clearance();
    private RoadNetwork roads=new RoadNetwork();
    private static final Gson JSON=new Gson();

    public boolean authorized(String actor) { return actor.equals("builder"); }
    public Status check(Debris d) {
        return campaign.friendlyAt(d.at().x(),d.at().z()) ? Status.READY : Status.DENIED;
    }
    public Status work(int id,String actor,Debris d,MapPlan.Change target) { return check(d); }
    public boolean remove(Debris slice) {
        var c=slice.blocks().getFirst();
        return campaign.navigation().tileAt(c.x(),c.y(),c.z())==c.tile();
    }
    public boolean credit(String token,Debris.Yield goods) {
        return campaign.logistics().deposit(0,Map.of(Item.TIMBER,goods.timber()));
    }
    private int timber() { return campaign.logistics().available(0).getOrDefault(Item.TIMBER,0); }
    private RoadMap ground() { return new RoadMap(map,campaign.navigation()::tileAt); }
    private void publish() {
        campaign.navigation().changes("debris",clearance.changes());
        campaign.navigation().changes("roads",roads.changes());
    }
    private void reload() {
        campaign=Campaign.load(campaign.save());
        clearance=JSON.fromJson(JSON.toJson(clearance),Clearance.class);
        roads=JSON.fromJson(JSON.toJson(roads),RoadNetwork.class);
        clearance.restore("winter",map);
        roads.validate(map);
        publish();
    }

    private Routing.Route journey(String phase,Routing.Profile profile) {
        Routing router=campaign.navigation().routing();
        var route=router.route(west,east,profile);
        assertEquals(Routing.Status.READY,route.status(),phase);
        var p=route.start();
        int elapsed=0;
        long id=1;
        do {
            p=router.step(id,p.x(),p.z(),east.x()+.5,east.z()+.5,profile);
            assertTrue(++elapsed<=route.ticks()+1,phase+" "+p);
        } while (router.status(id)!=Routing.Status.ARRIVED);
        router.forget(id);
        assertEquals(route.ticks(),elapsed,1);
        assertEquals(east.x()+.5,p.x(),1e-6);
        assertEquals(east.y(),p.y(),1e-6);
        assertEquals(east.z()+.5,p.z(),1e-6);
        System.out.printf(java.util.Locale.ROOT,"LB-ROAD %s length=%.3f ticks=%.3f actual=%d maxZ=%.1f%n",
                phase,route.length(),route.ticks(),elapsed,
                route.segments().stream().mapToDouble(s->s.to().z()).max().orElseThrow());
        return route;
    }

    private void section(int id) {
        var current=roads.current(id);
        for(int i=0;i<2;i++) {
            var issue=roads.advance(id,current.ticks()/2,ground(),(part,stage)->true);
            assertEquals(RoadNetwork.Issue.NONE,issue,current.toString());
            publish();
        }
        assertNotSame(current,roads.current(id));
    }

    @Test void detourClearBuildReloadHitRepair() {
        var cart=Routing.Profile.wagon(.4,.2);
        var foot=Routing.Profile.foot(.2);
        clearance.restore("winter",map);
        int stock=timber(),materials=campaign.materials();
        var area=Clearance.Area.strip(west.x(),west.z(),east.x(),east.z(),2);
        assertEquals(2,clearance.preview(area,this).entries().size());
        var ramp=map.point("sawmill").offset(0,0,9);
        var gate=SiteAccess.entrances(map,"fort").getFirst();
        var original=campaign.navigation().routing().route(ramp,gate,cart);
        assertEquals(Routing.Status.READY,original.status());
        var before=journey("detour",cart);
        assertTrue(before.segments().stream().anyMatch(s->s.to().z()>west.z()+12));
        var blocked=roads.quote(line,ground());
        assertEquals(RoadNetwork.Issue.BLOCKED,blocked.issue(),blocked::toString);
        assertEquals(Status.ACCEPTED,clearance.order("builder",true,0,"a",area,1,this).status());
        for(int i=1;i<=180;i++) {
            clearance.tick(this);
            publish();
            if(i==63 || i==101)reload();
        }
        assertTrue(clearance.orders().isEmpty(),clearance.orders()::toString);
        assertEquals(stock+10,timber());
        var cleared=journey("cleared",cart);
        var walk=journey("foot-snow",foot);
        var order=roads.order(roads.revision(),line,ground(),campaign::spendMaterial);
        assertTrue(order.id()>0,order.quote()::toString);
        assertEquals(materials-order.quote().cost(),campaign.materials());
        System.out.println("LB-ROAD order cost="+order.quote().cost()+" ticks="+order.quote().ticks()
                +" sections="+order.quote().sections().size());
        for(int i=0;i<order.quote().sections().size()/2;i++)section(order.id());
        journey("half",cart);
        reload();
        while(roads.current(order.id())!=null)section(order.id());
        var paved=journey("paved",cart);
        var shortcut=campaign.navigation().routing().route(ramp,gate,cart);
        assertEquals(Routing.Status.READY,shortcut.status());
        assertTrue(shortcut.ticks()<original.ticks());
        assertTrue(shortcut.segments().stream().anyMatch(s->Math.abs(s.to().z()-west.z())<2
                && Math.abs(s.to().x()-map.point("hollowLog").x())<2));
        System.out.printf(java.util.Locale.ROOT,"LB-TIMBER %.3f blocks %.3f ticks -> %.3f blocks %.3f ticks%n",
                original.length(),original.ticks(),shortcut.length(),shortcut.ticks());
        assertTrue(paved.ticks()<cleared.ticks() && paved.ticks()<before.ticks());
        assertEquals(walk.ticks(),journey("foot-road",foot).ticks(),1e-6);
        assertTrue(roads.damage((east.x()+west.x())/2,west.z(),3,(part,stage)->true)>0);
        reload();
        var hit=journey("damage",cart);
        assertTrue(hit.ticks()>paved.ticks());
        assertEquals(before.ticks(),hit.ticks(),1e-6);
        assertTrue(hit.segments().stream().anyMatch(s->s.to().z()>west.z()+12));
        var fix=roads.repair(roads.revision(),line,ground(),campaign::spendMaterial);
        assertTrue(fix.id()>0,fix.quote()::toString);
        while(roads.current(fix.id())!=null)section(fix.id());
        reload();
        assertEquals(paved.ticks(),journey("repaired",cart).ticks(),1e-6);
        assertEquals(stock+10,timber());
        assertEquals(materials-order.quote().cost()-fix.quote().cost(),campaign.materials());
    }
}
