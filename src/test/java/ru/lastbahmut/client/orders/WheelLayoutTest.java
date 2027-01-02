package ru.lastbahmut.client.orders;

import java.util.HashSet;
import org.junit.jupiter.api.Test;
import ru.lastbahmut.military.CommandPlan;
import static org.junit.jupiter.api.Assertions.*;
import static ru.lastbahmut.client.orders.WheelLayout.*;

class WheelLayoutTest {
    private final Ring ring=new Ring(6);
    @Test void cardHitboxesAreOutsideTheRingAndTheCancelButtonNeverConfirms() {
        assertTrue(button(SIDE,CONFIRM_Y,CONFIRM_Y));
        assertEquals(OUT,ring.part(SIDE,CONFIRM_Y));
        assertFalse(button(SIDE-1,CONFIRM_Y,CONFIRM_Y));
        assertFalse(button(SIDE,CANCEL_Y,CONFIRM_Y));
        assertFalse(button(SIDE+CARD,CONFIRM_Y,CONFIRM_Y));
        assertFalse(button(SIDE,CONFIRM_Y+BUTTON,CONFIRM_Y));
    }

    @Test void missGapCentreAndRimsAreNotOrdersOnEitherInputMode() {
        assertEquals(OUT,ring.part(0,-R-1));
        assertEquals(OUT,ring.part(Double.NaN,0));
        assertEquals(CENTER,ring.part(0,0));
        assertEquals(RIM,ring.part(0,HUB));
        assertEquals(RIM,ring.part(R,0));
        assertEquals(GAP,ring.part(78,0));
        assertEquals(0,ring.part(0,-75));
        assertEquals(3,ring.part(0,76));
        for(int i=0;i<6;i++)assertEquals(i,ring.part(ring.labelX(i),ring.labelY(i)));
        for(var run:ring.shape()) {
            assertNotEquals(CENTER,run.part());
            assertEquals(run.part(),ring.part(run.x(),run.y()));
            assertEquals(run.part(),ring.part(run.x()+run.width()-1,run.y()));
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
                assertEquals(CENTER,ring.part(0,layout.localY(h*.5f+9)));
                assertEquals(CENTER,ring.part(0,layout.localY(h*.5f-9)));
                for(int i=0;i<6;i++) {
                    double x=layout.x()+ring.labelX(i)*layout.scale();
                    double y=layout.y()+ring.labelY(i)*layout.scale();
                    assertEquals(i,ring.part(layout.localX(x),layout.localY(y)));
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
            int current=ring.next(CENTER,left);
            assertEquals(0,current);
            var visited=new HashSet<Integer>();
            for(int i=0;i<6;i++) {
                assertTrue(visited.add(current));
                assertEquals(current,ring.part(ring.labelX(current),ring.labelY(current)));
                current=ring.next(current,left);
            }
            assertEquals(0,current);
        }
    }

    @Test void allEightOrdersKeepTheirLabelsAndKeyboardTargetsInsideTheRing() {
        var eight=new Ring(8);
        int sector=CENTER;
        for(int i=0;i<8;i++) {
            sector=eight.next(sector,false);
            assertEquals(i,sector);
            assertEquals(i,eight.part(eight.labelX(i),eight.labelY(i)));
            assertTrue(eight.labelWidth(i)>=30);
        }
        assertEquals(0,eight.part(0,-75));
        assertEquals(4,eight.part(0,75));
        assertEquals(CENTER,eight.part(0,0));
        assertEquals(GAP,eight.part(30,-72));
        for(var run:eight.shape()) {
            assertEquals(run.part(),eight.part(run.x(),run.y()));
            assertEquals(run.part(),eight.part(run.x()+run.width()-1,run.y()));
        }
    }

    @Test void onlySupportedActionsAppearAndAllLayoutsKeepFollowAndAttackOpposite() {
        var six=java.util.Set.of("hold","follow","assault","retreat","patrol","cover");
        var old=OrderCatalog.forRules(six);
        assertEquals(java.util.List.of("follow","hold","cover","assault","retreat","patrol"),old.ring());
        assertEquals(six,java.util.Set.copyOf(old.desk()));
        var all=OrderCatalog.forRules(java.util.Set.copyOf(OrderCatalog.known()));
        assertEquals(java.util.List.of("follow","shelter","hold","cover","assault","retreat","gather","patrol"),all.ring());
        assertEquals(java.util.Set.copyOf(all.desk()),java.util.Set.copyOf(all.ring()));
        assertEquals(8,all.desk().size());
        assertEquals(ru.lastbahmut.military.Army.ORDERS,java.util.Set.copyOf(OrderCatalog.CURRENT.desk()));
    }
}
