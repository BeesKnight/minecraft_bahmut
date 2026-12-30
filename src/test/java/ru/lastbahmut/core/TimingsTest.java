package ru.lastbahmut.core;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;

class TimingsTest {
    @Test void nearestRankAndWindowRollover() {
        var w=new Timings.Window(20);
        assertEquals(0,w.p95());
        w.add(999);
        for(int i=1;i<=19;i++) w.add(i);
        assertEquals(19,w.p95());
        w.add(0);
        assertEquals(18,w.p95());
        for(int i=0;i<20;i++) w.add(7);
        assertEquals(7,w.p95());
    }
}
