package ru.lastbahmut.client;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

final class FieldBearingTest {
    @Test void minecraftYawAndPitchKeepThePinOnTheChosenSide() {
        var straight=FieldBearing.project(683,384,70,0,0,0,0,100);
        assertEquals(341,straight.x());
        assertEquals(0,straight.direction());
        assertTrue(straight.y()<192-20);
        assertEquals(-1,FieldBearing.project(683,384,70,0,0,100,0,10).direction());
        assertEquals(1,FieldBearing.project(683,384,70,0,0,-1,0,-100).direction());
        assertEquals(0,FieldBearing.project(683,384,70,90,10,-100,0,0).direction());
    }
    @Test void projectedSurfaceIsNeverMovedOffACliffOrOverTheCrosshair() {
        assertFalse(FieldBearing.project(854,480,70,0,0,0,0,30).onSurface());
        assertFalse(FieldBearing.project(854,480,70,0,0,5,-100,30).onSurface());
        assertFalse(FieldBearing.project(854,480,70,0,0,5,0,-30).onSurface());
        assertTrue(FieldBearing.project(854,480,70,0,0,5,-3,30).onSurface());
    }
    @Test void extremeAnglesStayInsideNarrowAndScaledScreens() {
        for(int w:new int[]{320,427,683,960,1280})
            for(int pitch=-90;pitch<=90;pitch+=5)for(int yaw=-180;yaw<=180;yaw+=5) {
                int h=Math.max(240,w*9/16);
                var p=FieldBearing.project(w,h,70,yaw,pitch,4500,62,55);
                assertTrue(p.x()>=22 && p.x()<=w-22);
                assertTrue(p.y()>=96 && p.y()<=h-117);
            }
    }
}
