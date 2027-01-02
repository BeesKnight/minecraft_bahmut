package ru.lastbahmut.engineering;

import com.google.gson.Gson;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import ru.lastbahmut.maps.BattleMap;
import ru.lastbahmut.maps.MapPlan;
import ru.lastbahmut.simulation.Navigation;

import static org.junit.jupiter.api.Assertions.*;

final class MaterialDeliveryTest {
    private static final Gson JSON=new Gson();
    private final BattleMap map=BattleMap.load("blitz");

    private static WorkOrder order() {
        var job=new WorkOrder(12,0,20,2,6,"human");
        job.steel=2;
        job.prepaid(2,250,168);
        return job;
    }

    @Test void physicalPickupThenDetourAndReloadNeverChargeOrAdvanceWorkEarly() {
        var nav=new Navigation(map);
        var wall=new Blueprint(Blueprint.Kind.WALL,250,176,0,1);
        nav.works(List.of(wall));
        WorkOrder job=order();
        assertTrue(job.progress().contains("За материалом"));
        double x=250.5,z=164.5;
        boolean detour=false,carried=false,delivered=false,restored=false;
        for(int tick=0;tick<450;tick++) {
            nav.advance();
            var load=job.delivery;
            assertTrue(load.valid(map,1));
            assertFalse(job.advance(List.of("human"),Set.of(),new HashSet<>(),n->{fail();return false;}));
            assertEquals(0,job.percent());
            var step=load.step(nav,0,x,z,250.5,184.5,!carried);
            assertTrue(Math.hypot(step.x()-x,step.z()-z)<=.190001);
            assertTrue(nav.clear(x,z,step.x(),step.z()));
            x=step.x();z=step.z();
            if(tick==0) assertTrue(z>164.5 && !step.loaded());
            if(!carried && step.loaded()) assertTrue(Math.hypot(x-250.5,z-168.5)<=.3);
            carried|=step.loaded();
            detour|=Math.abs(x-250.5)>3.7;
            if(detour && !restored) {
                job=JSON.fromJson(JSON.toJson(job),WorkOrder.class);
                assertEquals(0,job.delivery.carrier());
                assertEquals(x,job.delivery.x(),1e-8);
                assertEquals(z,job.delivery.z(),1e-8);
                assertTrue(job.progress().contains("несёт"));
                nav=new Navigation(map);
                nav.works(List.of(wall));
                restored=true;
            }
            if(step.delivered()) {
                assertTrue(Math.hypot(x-250.5,z-184.5)<=.24);
                job.delivery=null;
                delivered=true;
                break;
            }
        }
        assertTrue(carried && restored && detour && delivered);
        job.prepaid(2,250,168);
        assertNull(job.delivery,"Paid section was reissued");
        job.advance(List.of("crew-0"),Set.of(),new HashSet<>(),n->{fail("Second withdrawal");return false;});
        assertTrue(job.remaining<job.total);
    }

    @Test void reliefMustReachTheDroppedLoadEvenWhenTheDepotHasSinceClosed() {
        var nav=new Navigation(map);
        WorkOrder job=order();
        var load=job.delivery;
        var start=load.step(nav,0,250.5,168.5,250.5,172.5,false);
        assertFalse(start.loaded());
        assertFalse(start.moving());
        assertEquals(-1,load.carrier());
        for(int i=0;i<20;i++) load.step(nav,0,load.x(),load.z(),250.5,172.5,true);
        assertTrue(load.z()>169.5);
        assertFalse(load.valid(map,0));
        assertThrows(IllegalStateException.class,()->load.step(nav,1,250.5,164.5,250.5,172.5,true));
        load.blocked(123);
        assertEquals(1,load.approach());
        assertTrue(load.delayed(182));
        assertFalse(load.delayed(183));
        assertTrue(load.valid(map,0));
        double dropped=load.z();
        job=JSON.fromJson(JSON.toJson(job),WorkOrder.class);
        assertEquals(-1,job.delivery.carrier());
        double z=164.5;
        for(int i=0;i<100;i++) {
            nav.advance();
            var step=job.delivery.step(nav,1,250.5,z,250.5,172.5,false);
            z=step.z();
            if(step.loaded()) {
                assertEquals(dropped,z,.30);
                break;
            }
            assertEquals(dropped,job.delivery.z());
        }
        assertEquals(1,job.delivery.carrier());
        var queue=new ArrayList<>(List.of(job));
        var sites=new ArrayList<>(List.of("site"));
        assertTrue(job.cancel(queue,sites,"human",false,true));
        assertNull(job.delivery);
        assertFalse(job.cancel(queue,sites,"human",false,true));
        assertTrue(job.paid);
    }

    @Test void legacyOrdersAndUnfundedDigsDoNotCreateBundles() {
        WorkOrder job=JSON.fromJson("""
                {"id":5,"site":0,"total":300,"remaining":240,"cost":8,"paid":true,"priority":3}
                """,WorkOrder.class);
        job.migrate(6,30);
        assertNull(job.delivery);
        var trench=new WorkOrder(7,1,30,3,0,"engineer");
        trench.prepaid(0,250,50);
        assertNull(trench.delivery);
        var roof=new WorkOrder(8,2,30,3,0,"engineer");
        roof.steel=3;
        roof.prepaid(1,278,106);
        assertEquals(1,roof.delivery.depot());
    }

    @Test void releasedParcelFollowsASingleLostStepAcrossSaveAndReload() {
        var nav=new Navigation(map);
        var load=order().delivery;
        double x=load.x(),z=load.z(),y=nav.floor(x,z);
        assertTrue(load.step(nav,0,x,y,z,x,y,z+5,true).loaded());
        load.release();
        var saved=JSON.fromJson(JSON.toJson(load),MaterialDelivery.class);
        nav.changes("crater",List.of(new MapPlan.Change((int)x,(int)y-1,(int)z,MapPlan.Tile.AIR)));
        assertFalse(saved.step(nav,1,x,y+4,z,x,y,z+5,false).loaded());
        assertEquals(y-1,saved.y());
        assertTrue(saved.step(nav,1,x,y-1,z,x,y,z+5,false).loaded());
        assertEquals(1,saved.carrier());
    }

    @Test void porterCannotMoveTheParcelToAnotherFloorByChangingPositionDuringHandling() {
        var nav=new Navigation(map);
        var load=order().delivery;
        double x=load.x(),z=load.z(),y=nav.floor(x,z);
        assertTrue(load.step(nav,0,x,y,z,x,y,z+5,true).loaded());
        assertFalse(load.step(nav,0,x,y+4,z,x,y,z+5,false).loaded());
        assertEquals(y,load.y());
        assertEquals(-1,load.carrier());
        assertTrue(load.picked());
        assertFalse(load.handling());
    }
}
