package ru.lastbahmut.maps;
import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.Test;

class MapLensTest {
    @Test void cursorIsFixedAndAxesKeepTheSameScale() {
        var lens=new MapLens(500,2000);
        lens.resize(510,400); lens.near(250,930,350);
        double x=lens.worldX(170), z=lens.worldZ(130);
        lens.zoom(170,130,1.4);
        assertEquals(x,lens.worldX(170),1e-8);
        assertEquals(z,lens.worldZ(130),1e-8);
        assertEquals(170,lens.u(x)); assertEquals(130,lens.v(z));
        assertEquals(lens.worldX(30)-lens.worldX(10),lens.worldZ(30)-lens.worldZ(10),1e-8);
    }
    @Test void overviewMarginsAreNotAttackTargets() {
        var lens=new MapLens(500,2000);
        lens.resize(600,400); lens.all();
        assertTrue(lens.overview());
        assertFalse(lens.contains(50,150)); assertTrue(lens.contains(300,150));
        lens.near(1,1,160); lens.pan(10000,10000);
        assertEquals(0,lens.worldX(0),1e-8); assertEquals(0,lens.worldZ(0),1e-8);
        lens.pan(-10000,-10000);
        assertEquals(500,lens.worldX(600),1e-8); assertEquals(2000,lens.worldZ(400),1e-8);
        lens.zoom(100,50,.0001); assertTrue(lens.overview());
        lens.resize(360,270); assertEquals(135,lens.v(1000));
    }
}
