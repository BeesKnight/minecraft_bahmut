package ru.lastbahmut.engineering;

import com.google.gson.Gson;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

final class ShellTest {
    @Test void launchAndLandingAreIndependentAndRemainFixedAcrossRestore() {
        var gun=new Blueprint(Blueprint.Kind.GUN,100,100,0,1);
        var shell=Shell.fire(gun,100,180,200,58);
        var gson=new Gson();
        var copy=gson.fromJson(gson.toJson(shell),Shell.class);
        assertEquals(shell,copy);
        assertEquals(gun.feet()+2.5,copy.at(200).y());
        assertEquals(58,copy.at(240).y());
        assertNull(copy.terrainHit(200,(x,z)->90));
        assertNull(copy.terrainHit(241,(x,z)->90));
        assertEquals(copy.at(240),copy.terrainHit(240,(x,z)->58));
        assertThrows(IllegalArgumentException.class,()->Shell.fire(gun,100,180,200,Double.NaN));
    }

    @Test void descendingArcHitsSlopeBeforeTarget() {
        var shell=Shell.fire(new Blueprint(Blueprint.Kind.GUN,100,100,0,1),100,140,0,60);
        Shell.Position hit=null;
        for(int i=1;i<=shell.duration() && hit==null;i++)
            hit=shell.terrainHit(i,(x,z)->z>126?69:64);
        assertNotNull(hit);
        assertEquals(69,hit.y(),1e-8);
        assertTrue(hit.z()>127 && hit.z()<140);
    }

    @Test void thinDiagonalChordAndReverseFaceDoNotSkipTheRidge() {
        var shell=Shell.fire(new Blueprint(Blueprint.Kind.GUN,200,200,-1,0),120,161,10);
        var hit=shell.terrainHit(11,(x,z)->x==199 && z==199 ? 75 : 64);
        assertNotNull(hit);
        assertEquals(199,(int)hit.x());
        assertEquals(199,(int)hit.z());
        assertEquals(200,hit.z(),1e-8);
        assertNull(shell.terrainHit(11,(x,z)->64));
    }

    @Test void bothEndpointsCanBeLegalEvenWhenTheArcExitsTheDimension() {
        assertThrows(IllegalArgumentException.class,()->new Shell(100,100,100,340,0,120,300,300));
        var inside=new Shell(100,100,100,340,0,120,286,286);
        assertEquals(319,inside.at(60).y());
    }
}
