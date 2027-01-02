package ru.lastbahmut.client.cartography;

import java.util.List;
import org.junit.jupiter.api.Test;
import ru.lastbahmut.client.cartography.MapMenu.Action;
import ru.lastbahmut.client.cartography.MapSurvey.*;
import static org.junit.jupiter.api.Assertions.*;

class MapMenuTest {
    @Test void contextFitsAtAnEdgeWithNegativeScreenOffsetAndSharesFocusWithPointer() {
        var menu=MapMenu.open(90,60,269,199,-80,-20,350,220,null,0,null);
        assertTrue(menu.left()+MapMenu.WIDTH<270);
        assertEquals(-1,menu.row(menu.left(),menu.top()+16));
        assertEquals(-1,menu.row(menu.left()+MapMenu.WIDTH,menu.top()+19));
        int end=menu.top()+MapMenu.ROW*(menu.actions().size()+1);
        assertTrue(end<200);
        assertEquals(-1,menu.row(menu.left()+5,end));
        assertEquals(menu.cycle(-1,-1),menu.row(menu.left()+5,end-1));
        assertEquals(menu.cycle(-1,1),menu.row(menu.left(),menu.top()+MapMenu.ROW));
        assertEquals(Action.SHOW,menu.actions().getFirst());
        assertFalse(menu.actions().contains(Action.FLOOR));
    }

    @Test void noAmbiguousGroundOrderOrWaypointOnUpperLevels() {
        var survey=new MapSurvey("match","long",1000,5000);
        survey.replace(new Tile(0,0,2,1,List.of(new Cell(11,144,5,Feature.LADDER))));
        var ground=MapMenu.open(11,5,60,72,5,50,370,290,null,0,survey);
        assertEquals(Action.FLOOR,ground.actions().getLast());
        assertEquals(2,ground.nextFloor());
        assertEquals(144,ground.nextY());
        var upper=MapMenu.open(11,5,60,72,5,50,370,290,null,2,survey);
        assertEquals(List.of(Action.SURFACE,Action.ZOOM),upper.actions());
    }
}
