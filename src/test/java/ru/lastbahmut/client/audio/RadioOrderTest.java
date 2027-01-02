package ru.lastbahmut.client.audio;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class RadioOrderTest {
    @Test void selectsTheTakeForThisListenerAndStopsAfterTheLastWord() {
        assertSame(RadioOrder.RU,RadioOrder.forLanguage("ru_ru"));
        assertSame(RadioOrder.EN,RadioOrder.forLanguage("en_us"));
        assertSame(RadioOrder.EN,RadioOrder.forLanguage("de_de"));
        assertEquals(0,RadioOrder.RU.line(-1));
        assertEquals(1,RadioOrder.RU.line(0));
        assertEquals(2,RadioOrder.RU.line(3590));
        assertEquals(1,RadioOrder.EN.line(3590));
        assertEquals(3,RadioOrder.EN.line(7300));
        assertEquals(2,RadioOrder.RU.line(7300));
        assertEquals(4,RadioOrder.EN.line(10200));
        assertEquals(4,RadioOrder.RU.line(12600));
        assertEquals(0,RadioOrder.EN.line(12600));
        assertEquals(0,RadioOrder.RU.line(13100));
    }
}
