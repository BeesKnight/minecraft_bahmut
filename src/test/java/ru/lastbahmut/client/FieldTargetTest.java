package ru.lastbahmut.client;

import java.util.List;
import org.junit.jupiter.api.Test;
import ru.lastbahmut.api.Board;
import ru.lastbahmut.client.FieldTarget.GunHit;
import ru.lastbahmut.engineering.Blueprint;
import static org.junit.jupiter.api.Assertions.*;

class FieldTargetTest {
    private static Board.Gun gun(int id,int x,int dx,int dz) {
        return new Board.Gun(id,new Blueprint(Blueprint.Kind.GUN,x,80,dx,dz),4,0,true,true,0,0,false,0,0);
    }

    @Test void bothGunShortcutsUseThePartUnderTheCrosshairInsteadOfTheFirstBattery() {
        var first=gun(1,20,0,-1);
        for(var target:List.of(gun(2,35,0,1),gun(3,46,1,0),gun(4,58,-1,0),gun(5,70,0,-1))) {
            var guns=List.of(first,target);
            for(var c:target.plan().cells(100))
                assertSame(target,new GunHit(c.x(),c.y(),c.z(),c.tile()).find(guns));
        }
    }

    @Test void unmatchedOrDisappearedPartsCannotOpenANeighbouringGun() {
        var guns=List.of(gun(1,20,0,-1));
        assertNull(new GunHit(20,64,80,null).find(guns));
        assertNull(new GunHit(20,64,80,Blueprint.Material.TUBE).find(guns));
        assertNull(new GunHit(20,66,80,Blueprint.Material.TUBE).find(guns));
        assertNull(new GunHit(23,65,80,Blueprint.Material.TUBE).find(guns));
        assertNull(new GunHit(20,65,80,Blueprint.Material.TUBE).find(List.of()));
    }
}
