package ru.lastbahmut.simulation;

import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.Test;

class EngagementTest {
    @Test void restorationKeepsTheDrawGuardFlankAndHurtWindowOnTheSameClock() {
        var state=new Engagement();
        state.hit(9,100,1,0);
        state.recordDamage(100,4);
        state.breakGuard(100);
        state.recoil(100,17,19);
        state.start(8,101,25,30);
        var gson=new com.google.gson.Gson();
        var restored=gson.fromJson(gson.toJson(state),Engagement.class);
        restored.validate(105);
        assertTrue(restored.standing(105));
        assertEquals(17,restored.moveX());
        assertEquals(state.recoilSpeed(105),restored.recoilSpeed(105));
        assertEquals(4,restored.recentDamage(109));
        assertEquals(0,restored.recentDamage(110));
        assertFalse(restored.canBlock(149));
        assertTrue(restored.canBlock(150));
        assertTrue(restored.flank(11,150,0,1));
        assertFalse(restored.flank(11,151,0,1));
        assertEquals(Engagement.Draw.WAIT,restored.draw(110,8,25,30));
        assertEquals(Engagement.Draw.FIRE,restored.draw(111,8,25,30));
        assertEquals(Engagement.Draw.WAIT,restored.draw(111,8,25,30));
    }

    @Test void replacementOrderCancelsPursuitWithoutForgivingReloadOrARecentWound() {
        var state=new Engagement();
        state.start(1,10,3,7);
        state.recordDamage(12,5);
        state.hit(1,12,0,1);
        state.stand(12,4,7);
        state.redirect();
        assertFalse(state.standing(12));
        assertFalse(state.canAim(26));
        assertTrue(state.canAim(27));
        assertEquals(5,state.recentDamage(13));
    }

    @Test void onlyDifferentAttackersFromSeparateDirectionsGainAnOpening() {
        var duel=new Engagement();
        assertEquals(6,duel.damage(6,1,1,1,0));
        duel.hit(1,1,1,0);
        assertEquals(6,duel.damage(6,1,3,-1,0));
        assertEquals(6,duel.damage(6,2,3,7,2));
        assertEquals(6,duel.damage(6,2,3,0,0));
        assertEquals(8,duel.damage(6,2,3,0,5));
        assertEquals(5.4f,duel.damage(4,2,51,-3,0),.001);
        assertEquals(6,duel.damage(6,2,52,-1,0));
        assertEquals(32,duel.damage(30,2,5,-1,0));
    }

    @Test void coverAndChangingTargetsRequireAnotherDraw() {
        var state=new Engagement();
        state.start(51,10,1,2);
        assertFalse(state.due(51,19));
        assertFalse(state.due(52,20));
        state.lower();
        assertFalse(state.due(51,20));
        state.start(51,25,1,2);
        assertTrue(state.due(51,35));
        assertEquals(3,state.leadX(100,24));
        assertEquals(-.5,state.leadZ(1,11));
        state.shoot(35);
        assertFalse(state.canAim(64));
        assertTrue(state.canAim(65));
    }

    @Test void aWoundCancelsTheShotButDoesNotShortenReload() {
        var state=new Engagement();
        state.start(42,1,1,2);
        assertTrue(state.hit(42,8,1,2));
        assertFalse(state.due(42,11));
        assertFalse(state.canAim(22));
        assertTrue(state.canAim(23));
        state.shoot(34);
        assertFalse(state.hit(42,35,1,2));
        assertFalse(state.canAim(63));
    }

    @Test void axeOpeningIsTimedOnTheCampaignClock() {
        var state=new Engagement();
        assertTrue(state.canBlock(0));
        state.breakGuard(120);
        assertFalse(state.canBlock(169));
        assertTrue(state.canBlock(170));
    }
}
