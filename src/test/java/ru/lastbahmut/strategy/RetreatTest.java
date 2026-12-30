package ru.lastbahmut.strategy;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static ru.lastbahmut.strategy.Retreat.Decision.*;

class RetreatTest {
    @Test void reinforcementChangesChoiceAndHighScoresHaveToBeConsecutive() {
        var s = new Retreat();
        assertEquals(ASSIST, s.assess(4,10,4,6,true,false,false,false,false,true));
        assertEquals(75,s.score());
        assertEquals(ASSIST, s.assess(4,10,4,6,true,false,false,true,false,true));
        assertEquals(55,s.score());
        assertEquals(ASSIST, s.assess(4,10,4,6,true,false,false,false,false,true));
        assertEquals(RETREAT, s.assess(4,10,4,6,true,false,false,false,false,true));
        assertEquals(HOLD, s.assess(10,10,10,1,false,false,false,false,false,true));
        assertEquals(RETREAT, s.assess(10,10,10,1,false,false,false,false,true,true));
        assertEquals(SHELTER, s.assess(10,10,10,1,false,false,false,false,true,false));
    }
}
