package ru.lastbahmut.front;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class FrontTest {
    private final List<String> events = new ArrayList<>();
    private long tick;

    private Front setup(boolean humanPriority) {
        Front f = new Front(humanPriority,200);
        for (int i = 0; i < 9; i++) f.addFlag(80+160*(i%3),100+200*(i/3), i<3 || i==4 ? 1 : 0);
        for (int i = 0; i < 3; i++) {
            f.addMagnet(true,i,220+20*i,30);
            f.addMagnet(false,i,220+20*i,570);
        }
        f.supply();
        return f;
    }

    @Test void controlSurvivesIsolationAndRequiresAPlantAndAFullMinute() {
        var f = setup(false);
        assertTrue(f.flag(4).supplied());
        f.bridge(false);
        assertFalse(f.flag(4).supplied());
        assertEquals(1,f.flag(4).owner());
        f.bridge(true);
        assertTrue(f.flag(4).supplied());
        for (int i = 0; i < 1300; i++) {
            assertEquals(1, f.flag(4).owner());
            f.present(240,300,false,true);
            f.advance(++tick,events::add);
        }
        assertEquals(-1,f.flag(4).owner());
    }

    @Test void bodyCountDoesNotAccelerateAndContestationPauses() {
        var f = setup(false);
        for (int i=0; i<800; i++) {
            f.present(220,570,true,true);
            f.present(220,570,true,true);
            if (i>=400 && i<600) f.present(220,570,false,false);
            assertEquals(0,f.lost(-1));
            f.advance(++tick,events::add);
        }
        assertEquals(1,f.lost(-1));
    }

    @Test void contestedLastSecondDoesNotWriteARecordEveryTick() {
        var f=setup(false);
        int writes=0;
        for(int i=0;i<800;i++) {
            f.present(220,570,true,true);
            if(i>=580)f.present(220,570,false,true);
            f.advance(++tick,events::add);
            if(f.decisiveTick())writes++;
        }
        assertEquals(1,writes);
        assertEquals(0,f.lost(-1));
    }

    @Test void earlierStartWinsAndEqualStartUsesSeedPriority() {
        for (boolean priority : List.of(true,false)) for (boolean earlier : List.of(true,false)) {
            var f = setup(priority);
            if (earlier) {
                f.present(260,570,true,true);
                f.advance(++tick,events::add);
            }
            for (int i=0; i<600; i++) {
                for (int x : List.of(220,240,260)) {
                    f.present(x,570,true,true);
                    f.present(x,30,false,true);
                }
                if (earlier && i==0) f.present(260,570,false,true);
                f.advance(++tick,events::add);
            }
            assertEquals(3,f.lost(1));
            assertEquals(3,f.lost(-1));
            assertEquals(earlier || priority ? 1 : -1, f.winner());
        }
    }

    @Test void unattendedFlagDecaysAfterGrace() {
        var f = setup(false);
        for (int i=0; i<180; i++) { f.present(80,300,true,true); f.advance(++tick,events::add); }
        assertEquals(80,f.flag(3).progress());
        for (int i=0; i<99; i++) f.advance(++tick,events::add);
        assertEquals(80,f.flag(3).progress());
        f.advance(++tick,events::add);
        assertEquals(78,f.flag(3).progress());
        for (int i=0; i<50; i++) f.advance(++tick,events::add);
        assertFalse(f.flag(3).contested());
    }
}
