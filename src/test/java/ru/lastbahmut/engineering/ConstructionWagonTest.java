package ru.lastbahmut.engineering;

import com.google.gson.Gson;
import com.google.gson.JsonParser;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import ru.lastbahmut.maps.BattleMap;
import ru.lastbahmut.maps.MapPlan;
import ru.lastbahmut.simulation.Navigation;
import static org.junit.jupiter.api.Assertions.*;

class ConstructionWagonTest {
    private final BattleMap map=BattleMap.load("long");
    private final Navigation nav=new Navigation(map);
    private final List<Blueprint> plans=new ArrayList<>();
    private final List<WorkOrder> jobs=new ArrayList<>();
    private ConstructionWagon wagon=new ConstructionWagon();
    private final Gson gson=new Gson();
    private boolean safe=true;

    private WorkOrder request(int x,int z,int cost,int steel) {
        int i=jobs.size();
        plans.add(new Blueprint(Blueprint.Kind.DITCH,x,z,0,1,4).at(map));
        var job=new WorkOrder(i+1,i,240,1,cost,"commander");
        job.steel=steel;
        job.prepaid(0,500,100);
        jobs.add(job);
        return job;
    }

    private void tick() {
        nav.advance();
        wagon.tick(nav,jobs,j->plans.get(j.site),j->true,j->safe,true);
    }

    @Test void winterLineUsesThreeLoadsAndCarriesBuildersOnlyFromTheDepot() {
        for(int i=0;i<25;i++)request(483-i%10*4,384+i/10*6,4,0);
        int trips=0;
        for(int t=0;t<9000 && jobs.stream().anyMatch(j->j.delivery!=null);t++) {
            int before=wagon.load();
            tick();
            if(t==0) {
                for(int seat=0;seat<6;seat++)assertTrue(wagon.board(nav,seat,497+seat,nav.floor(497+seat,101),101));
                assertFalse(wagon.board(nav,6,500,wagon.y(),100));
            }
            if(before>0 || wagon.load()==0)continue;
            trips++;
            assertEquals(trips==1?6:0,wagon.passengers());
            assertEquals(trips<=2?40:20,wagon.load());
            if(trips==1) {
                for(int i=0;i<200;i++)tick();
                wagon=gson.fromJson(gson.toJson(wagon),ConstructionWagon.class);
                jobs.replaceAll(j->gson.fromJson(gson.toJson(j),WorkOrder.class));
                wagon.validate(map,jobs,6);
                assertEquals(6,wagon.passengers());
            }
        }
        assertEquals(100,jobs.stream().mapToInt(j->j.unloaded).sum(),
                ()->wagon.status()+" at "+wagon.x()+" / "+wagon.z());
        assertEquals(3,trips);
        assertFalse(wagon.running());
        assertTrue(jobs.stream().allMatch(j->j.delivery==null && j.paid));
    }

    @Test void oversizedBillResumesAfterAnAlarmAndCannotUnloadTwice() {
        var job=request(483,384,60,20);
        for(int t=0;t<120;t++)tick();
        assertEquals(40,wagon.load());
        safe=false;
        double z=wagon.z();
        for(int t=0;t<900;t++)tick();
        assertEquals(z,wagon.z());
        assertEquals(0,job.unloaded);
        safe=true;
        for(int t=0;t<1600 && job.unloaded==0;t++)tick();
        assertEquals(40,job.unloaded);
        assertNotNull(job.delivery);
        for(int i=0;i<500;i++)
            assertFalse(job.advance(List.of("builder"),java.util.Set.of(),new java.util.HashSet<>(),n->fail()));
        assertEquals(50,job.percent());
        assertTrue(job.fieldStatus(wagon).contains("40/80"));
        for(int t=0;t<2000 && !wagon.carries(job.id);t++)tick();
        assertTrue(wagon.carries(job.id));
        assertTrue(job.fieldStatus(wagon).contains("40/80") && job.fieldStatus(wagon).contains("≈"),
                ()->job.fieldStatus(wagon));
        assertEquals(job.remaining,job.materialLimit());
        for(int t=0;t<3000;t++)tick();
        assertNull(job.delivery);
        assertEquals(80,job.unloaded);
        for(int i=0;i<500 && job.remaining>0;i++)
            job.advance(List.of("builder"),java.util.Set.of(),new java.util.HashSet<>(),n->fail());
        assertEquals(100,job.percent());
    }

    @Test void cancelledShareIsNotDonatedAndInconsistentCargoIsRejected() {
        var first=request(483,384,4,0);
        var second=request(479,384,12,2);
        var close=request(510,112,4,0);
        assertFalse(ConstructionWagon.needed(close,plans.get(close.site)));
        for(int t=0;t<100;t++)tick();
        assertEquals(18,wagon.load());
        var raw=JsonParser.parseString(gson.toJson(wagon)).getAsJsonObject();
        raw.getAsJsonObject("cargo").addProperty("1",5);
        var bad=gson.fromJson(raw,ConstructionWagon.class);
        assertThrows(IllegalStateException.class,()->bad.validate(map,jobs,1));
        wagon.cancel(first.id);
        jobs.remove(first);
        wagon.validate(map,jobs,1);
        assertEquals(14,wagon.load());
        for(int t=0;t<2000;t++)tick();
        assertEquals(0,first.unloaded);
        assertEquals(14,second.unloaded);
        assertEquals(0,close.unloaded);
    }

    @Test void depotBoardingRequiresAnUnobstructedPathAtTheRightLevel() {
        request(483,384,4,0);
        tick();
        assertTrue(wagon.loading());
        double x=wagon.x(),y=wagon.y(),z=wagon.z();
        assertFalse(wagon.board(nav,0,x,y+4,z));
        assertTrue(wagon.board(nav,1,x,y,z));
        nav.changes("barrier",List.of(new MapPlan.Change((int)x+2,(int)y,(int)z,MapPlan.Tile.STONE_BRICKS)));
        assertFalse(wagon.board(nav,2,x+4,y,z));
        assertEquals(1,wagon.passengers());
        var save=JsonParser.parseString(gson.toJson(wagon)).getAsJsonObject();
        save.addProperty("bayY",y+4);
        var invalid=gson.fromJson(save,ConstructionWagon.class);
        assertThrows(IllegalStateException.class,()->invalid.validate(map,jobs,2));
    }

    @Test void obstructionWhileUnloadingCannotSilentlyTransferTheCargoToARoof() {
        var job=request(483,384,4,0);
        for(int t=0;t<3000;t++) {
            tick();
            if(wagon.load()>0 && wagon.ticksLeft()==0 && wagon.z()>300)break;
        }
        assertEquals(4,wagon.load());
        assertEquals(0,wagon.ticksLeft());
        var saved=gson.toJson(wagon);
        wagon=gson.fromJson(saved,ConstructionWagon.class);
        wagon.validate(map,jobs,1);
        int x=(int)wagon.x(),y=(int)wagon.y(),z=(int)wagon.z();
        var roof=new MapPlan.Change(x,y+2,z,MapPlan.Tile.STONE_BRICKS);
        nav.changes("roof",List.of(roof));
        for(int t=0;t<40;t++)tick();
        assertEquals(0,job.unloaded);
        assertEquals(4,wagon.load());
        nav.changes("roof",List.of());
        for(int t=0;t<500 && wagon.running();t++)tick();
        assertEquals(4,job.unloaded);
        assertEquals(wagon.y(),job.dropY);
        assertEquals(map.feet((int)job.dropX,(int)job.dropZ),job.dropY);
    }
}
