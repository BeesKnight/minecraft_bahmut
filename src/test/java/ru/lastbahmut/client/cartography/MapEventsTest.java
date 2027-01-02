package ru.lastbahmut.client.cartography;

import java.util.List;
import org.junit.jupiter.api.Test;
import ru.lastbahmut.api.Board.Mark;
import static org.junit.jupiter.api.Assertions.*;

class MapEventsTest {
    private final MapEvents events=new MapEvents();

    @Test void keepSilentOnInitialSnapshotAndDoNotRevealAnUnpublishedContact() {
        events.observe(List.of(new Mark(8,5,"",0,"flag")),false,10,500,0);
        events.observe(List.of(new Mark(11,91,"",0,"intel",false,false)),false,10,500,1);
        assertNull(events.last());
        events.observe(List.of(new Mark(11,91,"",0,"intel",true,false)),false,10,500,2);
        assertTrue(events.flash(5).danger());
        events.observe(List.of(),false,10,500,7);
        assertNull(events.flash(8));
        assertNull(events.last());
    }

    @Test void routeWarningIsBriefAndDoesNotRestartOnRepeatedSnapshots() {
        events.observe(List.of(),false,10,500,0);
        events.observe(List.of(),true,10,500,10);
        events.observe(List.of(),true,10,500,105);
        assertTrue(events.flash(109).danger());
        assertNull(events.flash(110));
        events.observe(List.of(),false,10,500,111);
        assertFalse(events.flash(111).danger());
    }
}
