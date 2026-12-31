package ru.lastbahmut.solo;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import org.junit.jupiter.api.Test;
import ru.lastbahmut.campaign.Campaign;
import ru.lastbahmut.front.Front;

class WinterOpeningTest {
    private static final String HERO="player";
    private static List<Campaign.Player> at(double x,double z) {
        return List.of(new Campaign.Player(HERO,x,z,true));
    }

    @Test void allThreeOpeningsBringResistanceAndPayForTheirPatrols() {
        for(int lane=0;lane<3;lane++) {
            var c=Campaign.start("long",1,1,4107);
            c.solo(HERO);
            int reserve=c.enemyReserve();
            assertEquals(9,c.units().stream().filter(u->!u.human() && u.z()<1500).count());
            assertEquals(ru.lastbahmut.campaign.Profile.LONG.potential(1,1),
                    reserve+c.units().stream().filter(u->!u.human()).count());
            assertTrue(c.openFront(HERO,lane));
            double x=c.solo().order().x();
            int first=-1;
            // Same approach for all lanes to measure the AI independently of the transport speed.
            for(int t=0;t<3600;t++) {
                double pct=Math.min(1,t/1450.);
                double px=500+(x-500)*pct,pz=100+650*pct;
                c.tick(at(px,pz),List.of());
                if(t==0) {
                    assertEquals(reserve,c.enemyReserve());
                    c=Campaign.load(c.save());
                }
                if(t%20==0 && c.units().stream().anyMatch(u->!u.human() && Math.hypot(u.x()-px,u.z()-pz)<30)) {
                    first=t/20;
                    break;
                }
            }
            assertTrue(first>0 && first<180,"No patrol reached approach "+lane);
        }
    }

    @Test void theCapturePanelFollowsTheServerAndFreezesWhileContested() {
        var c=Campaign.start("long",1,1,4107);
        c.solo(HERO);
        assertNull(c.captureNear(508,700));
        assertTrue(c.captureNear(508,750).action().contains("Штаб"));
        assertTrue(c.openFront(HERO,1));
        var player=at(508,750);
        c.tick(player,List.of());
        assertEquals(Front.PLANT,c.captureNear(508,750).total());
        assertEquals("Войдите в круг",c.captureNear(508,737).action());
        for(int t=0;t<Front.PLANT+10;t++)c.tick(player,List.of());
        var hold=c.captureNear(508,750);
        assertEquals("Удерживайте круг",hold.action());
        assertEquals(12,hold.radius());
        var id=c.units().stream().filter(u->!u.human()).findFirst().orElseThrow().id();
        c.tick(player,List.of(new Campaign.Presence(id,509,751,20)));
        var contested=c.captureNear(508,750);
        assertTrue(contested.blocked());
        assertEquals(hold.progress(),contested.progress());
        assertEquals("Вытесните врага из круга",contested.action());
        c.tick(player,List.of(new Campaign.Presence(id,509,700,20)));
        assertEquals(hold.progress()+1,c.captureNear(508,750).progress());
    }

    @Test void onlyTheCommanderCanChangeTheSelectedFrontAndOnlyToSuppliedApproaches() {
        var c=Campaign.start("long",1,1,4107);
        c.solo(HERO);
        assertFalse(c.redirect(HERO,5));
        assertTrue(c.openFront(HERO,1));
        c.tick(at(500,100),List.of());
        assertFalse(c.redirect("someone",5));
        assertFalse(c.redirect(HERO,0));
        assertFalse(c.redirect(HERO,8));
        assertTrue(c.redirect(HERO,5));
        c=Campaign.load(c.save());
        for(int t=0;t<12020;t++)c.tick(at(500,100),List.of());
        assertEquals(840,c.solo().order().x());
        assertEquals(750,c.solo().order().z());
    }
}
