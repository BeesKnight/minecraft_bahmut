package ru.lastbahmut.client.orders;

import java.util.HashSet;
import org.junit.jupiter.api.Test;
import ru.lastbahmut.military.CommandPlan;
import static org.junit.jupiter.api.Assertions.*;
import static ru.lastbahmut.client.orders.WheelLayout.*;

class WheelLayoutTest {
    @Test void cardHitboxesAreOutsideTheRingAndTheCancelButtonNeverConfirms() {
        assertTrue(button(SIDE,CONFIRM_Y,CONFIRM_Y));
        assertEquals(OUT,part(SIDE,CONFIRM_Y));
        assertFalse(button(SIDE-1,CONFIRM_Y,CONFIRM_Y));
        assertFalse(button(SIDE,CANCEL_Y,CONFIRM_Y));
        assertFalse(button(SIDE+CARD,CONFIRM_Y,CONFIRM_Y));
        assertFalse(button(SIDE,CONFIRM_Y+BUTTON,CONFIRM_Y));
    }

    @Test void missGapCentreAndRimsAreNotOrdersOnEitherInputMode() {
        assertEquals(OUT,part(0,-R-1));
        assertEquals(OUT,part(Double.NaN,0));
        assertEquals(CENTER,part(0,0));
        assertEquals(RIM,part(0,HUB));
        assertEquals(RIM,part(R,0));
        assertEquals(GAP,part(78,0));
        assertEquals(0,part(0,-75));
        assertEquals(3,part(0,76));
        for(int i=0;i<SECTORS;i++)assertEquals(i,part(labelX(i),labelY(i)));
        for(var run:SHAPE) {
            assertNotEquals(CENTER,run.part());
            assertEquals(run.part(),part(run.x(),run.y()));
            assertEquals(run.part(),part(run.x()+run.width()-1,run.y()));
        }
    }

    @Test void screenSpacePreservesCrosshairVitalsAndTopBannerAcrossGuiScales() {
        for(int height:new int[]{480,720,1080})for(int scale=1;scale<=height/240;scale++)
            for(int percent:new int[]{75,100,125,150}) {
                int w=Math.ceilDiv(height==480?854:height*16/9,scale);
                int h=Math.ceilDiv(height,scale);
                var layout=fit(w,h,percent);
                if(h>=480)assertEquals(h*.5f,layout.y());
                assertTrue(layout.y()-layout.scale()*R>=20);
                assertTrue(layout.y()+layout.scale()*(R+1)<=h-60);
                assertTrue(layout.x()-layout.scale()*(SIDE+CARD)>=0);
                assertTrue(layout.x()+layout.scale()*(SIDE+CARD)<=w);
                assertEquals(CENTER,part(0,layout.localY(h*.5f+9)));
                assertEquals(CENTER,part(0,layout.localY(h*.5f-9)));
                for(int i=0;i<SECTORS;i++) {
                    double x=layout.x()+labelX(i)*layout.scale();
                    double y=layout.y()+labelY(i)*layout.scale();
                    assertEquals(i,part(layout.localX(x),layout.localY(y)));
                }
            }
    }

    @Test void eachFighterHasOneVisibleDotWithinTheCard() {
        for(var shape:CommandPlan.Formation.values())for(int count=1;count<=16;count++) {
            var seen=new HashSet<FormationSketch.Dot>();
            for(int i=0;i<count;i++) {
                var dot=FormationSketch.dot(shape,i,count);
                assertTrue(seen.add(dot));
                assertTrue(Math.abs(dot.x())<CARD/2);
                assertTrue(Math.abs(dot.y())<=16);
            }
        }
    }

    @Test void keyboardCanReachEverySectorFromTheCentreInBothDirections() {
        for(boolean left:new boolean[]{false,true}) {
            int current=next(CENTER,left);
            assertEquals(0,current);
            var visited=new HashSet<Integer>();
            for(int i=0;i<SECTORS;i++) {
                assertTrue(visited.add(current));
                assertEquals(current,part(labelX(current),labelY(current)));
                current=next(current,left);
            }
            assertEquals(0,current);
        }
    }
}
