package ru.lastbahmut.front;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import ru.lastbahmut.maps.BattleMap;
import ru.lastbahmut.maps.MapPlan;
import ru.lastbahmut.simulation.Navigation;

import static org.junit.jupiter.api.Assertions.*;

class CaptureSurfaceTest {
    @Test void feetOnTheFlagPlatformCountButATunnelRoofAndAnOpaqueWallDoNot() {
        var map = BattleMap.load("long");
        var nav = new Navigation(map);
        var site = map.point("flag1");
        var flag = new Front.Point("flag1",site.x(),site.z(),false,Front.NEUTRAL);
        double x = site.x()+.5, z = site.z()+2.5;
        int y = site.y();
        assertTrue(CaptureSurface.flag(nav,flag,x,y,z));
        assertFalse(CaptureSurface.flag(nav,flag,x,y-4,z));
        assertFalse(CaptureSurface.flag(nav,flag,x,y+5,z));
        assertFalse(CaptureSurface.flag(nav,flag,x,y+1,z));
        var wall = new ArrayList<MapPlan.Change>();
        for (int h = 0; h < 3; h++)
            wall.add(new MapPlan.Change(site.x(),y+h,site.z()+1,MapPlan.Tile.STONE_BRICKS));
        nav.changes("flag-test",wall);
        assertFalse(CaptureSurface.flag(nav,flag,x,y,z));
        nav.changes("flag-test",List.of());
        assertTrue(CaptureSurface.flag(nav,flag,x,y,z));
        nav.changes("flag-support",List.of(new MapPlan.Change(site.x(),y-1,site.z()+2,MapPlan.Tile.AIR)));
        assertFalse(CaptureSurface.flag(nav,flag,x,y,z));
    }

    @Test void anActorOneCellFromTheLodestoneCanContestOnlyOnItsOwnFloor() {
        var map = BattleMap.load("long");
        var nav = new Navigation(map);
        var site = map.point("mob2");
        var magnet = new Front.Point("mob2",site.x(),site.z(),true,Front.MOB);
        double x = site.x()+.5, z = site.z()+1.5;
        assertTrue(CaptureSurface.magnet(nav,magnet,x,site.y(),z));
        assertFalse(CaptureSurface.magnet(nav,magnet,x,site.y()+6,z));
        assertFalse(CaptureSurface.magnet(nav,magnet,x,site.y()-4,z));
        assertFalse(CaptureSurface.magnet(nav,magnet,x+3,site.y(),z));
    }
}
