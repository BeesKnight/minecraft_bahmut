package ru.lastbahmut.simulation;

import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.Test;

class EngagementTest {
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
