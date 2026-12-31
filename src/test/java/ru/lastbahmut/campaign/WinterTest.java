package ru.lastbahmut.campaign;

import org.junit.jupiter.api.Test;
import java.util.EnumSet;
import static org.junit.jupiter.api.Assertions.*;

class WinterTest {
    @Test void forecastMatchesEveryTransitionAndIsStableAfterReload() {
        var seen=EnumSet.noneOf(Winter.Weather.class);
        var previous=Winter.at(0);
        for(int tick=1;tick<40000;tick++) {
            var sky=Winter.at(tick);
            assertEquals(sky,Winter.at(tick));
            assertTrue(sky.remaining()>0 && sky.snowfall()>=0 && sky.snowfall()<=1);
            assertEquals(sky.next(),Winter.at(tick+sky.remaining()).now());
            assertTrue(Math.abs(previous.snowfall()-sky.snowfall())<.01);
            assertTrue(Math.abs(previous.gust()-sky.gust())<.01);
            seen.add(sky.now());
            previous=sky;
        }
        assertEquals(EnumSet.allOf(Winter.Weather.class),seen);
    }
}
