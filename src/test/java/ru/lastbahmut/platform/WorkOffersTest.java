package ru.lastbahmut.platform;

import java.util.List;
import org.junit.jupiter.api.Test;
import ru.lastbahmut.api.FieldExchange.Cell;
import ru.lastbahmut.api.TerrainWindow;
import ru.lastbahmut.api.TerrainWindow.Column;
import ru.lastbahmut.api.TerrainWindow.Versions;
import ru.lastbahmut.api.WorkOffer;
import ru.lastbahmut.platform.WorkOffers.Review;

import static org.junit.jupiter.api.Assertions.*;

class WorkOffersTest {
    private static final Versions VERSION = new Versions(7,11,13);

    @Test void onlyTheExactOfferCanBeConfirmedOnTheLastValidTick() {
        var zero = new WorkOffer.Materials(0,0,0);
        var offer = new WorkOffer(42,0,160,VERSION,"",List.of(),null,WorkOffer.Kind.ROAD,
                List.of(new Cell(4,64,5),new Cell(5,64,5)),"",WorkOffer.Stage.QUOTE,List.of(),
                0,3,7,0,2,120,0,zero,zero,null,true,false);
        assertTrue(Review.valid(offer,42,160,VERSION));
        assertFalse(Review.valid(offer,42,161,VERSION));
        assertFalse(Review.valid(offer,41,160,VERSION));
        assertFalse(Review.valid(offer,42,160,new Versions(8,11,13)));
        assertFalse(Review.valid(offer,42,160,new Versions(7,12,13)));
        assertFalse(Review.valid(offer,42,160,new Versions(7,11,14)));
        assertFalse(Review.valid(null,42,160,VERSION));
    }

    @Test void hiddenColumnsCannotBeInferredFromAnAdjacentVisibleSurface() {
        var window = new TerrainWindow("campaign",1,3,4,3,1,VERSION,List.of(
                new Column(3,4,65,66,TerrainWindow.Feature.GROUND,TerrainWindow.Road.NONE,""),
                new Column(5,4,64,0,TerrainWindow.Feature.BLOCKED,TerrainWindow.Road.NONE,"log")));
        assertEquals(new Cell(3,66,4),Review.point(window,3,4));
        assertEquals(new Cell(5,0,4),Review.point(window,5,4));
        assertThrows(IllegalArgumentException.class,()->Review.point(window,4,4));
    }
}
