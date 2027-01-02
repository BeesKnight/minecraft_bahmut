package ru.lastbahmut.client.desk;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static ru.lastbahmut.client.desk.DeskPage.*;

class DeskPageTest {
    @Test void shortcutsUseStablePageNumbersForRadioFlightAndMedicine() {
        assertSame(RADIO,pages(true,"ACTIVE","mill").get(4));
        assertSame(CARE,pages(true,"ACTIVE","mill").get(3));
        for(String profile:new String[]{"blitz","normal","long"}) {
            var tabs=pages(true,"ACTIVE",profile);
            assertSame(INTEL,tabs.get(3));
            assertSame(CARE,tabs.get(4));
            assertSame(RADIO,tabs.get(5));
            assertSame(JOURNAL,tabs.get(6));
        }
        assertSame(FRONT,pages(true,"ACTIVE","long").get(7));
        assertSame(RIDES,pages(true,"ACTIVE","long").get(8));
    }

    @Test void noLobbyOrOldOrderPageAtLateEntryOrFinish() {
        assertTrue(pages(false,"ACTIVE","long").isEmpty());
        assertSame(JOIN,fallback("ACTIVE"));
        assertSame(LOBBY,fallback("LOBBY"));
        assertSame(END,pages(true,"FINISHED","mill"));
        assertSame(RESULTS,END.getFirst());
    }
}
