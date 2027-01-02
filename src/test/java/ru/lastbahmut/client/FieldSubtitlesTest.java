package ru.lastbahmut.client;

import java.util.HashSet;
import java.util.List;
import org.junit.jupiter.api.Test;
import ru.lastbahmut.api.FieldCue;
import ru.lastbahmut.client.FieldSubtitles.Feed;
import ru.lastbahmut.client.FieldSubtitles.Layout;

import static org.junit.jupiter.api.Assertions.*;

class FieldSubtitlesTest {
    private final Feed feed=new Feed();

    @Test void onlyKnownActionBarTranslationsBecomeCombatSubtitles() {
        assertFalse(feed.receive(true,"subtitles.item.shield.block",FieldCue.BLOCK.caption,5));
        assertFalse(feed.receive(true,"lastbahmut.subtitle.unknown",FieldCue.HIT.caption,6));
        assertFalse(feed.receive(false,FieldCue.HIT.key,FieldCue.HIT.caption,7));
        assertNull(feed.current(8,0,0,0));
        var keys=new HashSet<String>();
        for(var cue:FieldCue.values()) {
            assertTrue(keys.add(cue.key));
            assertSame(cue,FieldCue.fromKey(cue.key));
            assertTrue(feed.receive(true,cue.key,cue.caption,10));
            var actual=feed.current(11,0,0,0);
            assertEquals(cue.caption,actual.text());
            assertEquals(0xff000000|cue.rgb,actual.color());
        }
    }

    @Test void sameKeyGroupsAcrossTranslationsAndExpiresWithoutClutteringTheHud() {
        assertTrue(feed.receive(true,FieldCue.HIT.key,"+ Попадание",0));
        assertTrue(feed.receive(true,FieldCue.HIT.key,"+ Hit",9999));
        assertEquals("+ Hit ×2",feed.current(9999,0,0,0).text());
        assertTrue(feed.receive(true,FieldCue.HIT.key,"+ Hit",10000));
        assertEquals("+ Hit",feed.current(11999,0,0,0).text());
        assertNull(feed.current(12000,0,0,0));
    }

    @Test void aBellOnlyUsesTheAlreadySelectedLampRelativeToTheCamera() {
        assertNull(feed.current(0,0,0,0));
        feed.bell(0,10,5);
        assertTrue(feed.current(6,0,0,0).text().endsWith("впереди"));
        assertTrue(feed.current(7,0,0,90).text().endsWith("слева"));
        assertTrue(feed.current(8,0,0,-90).text().endsWith("справа"));
        assertTrue(feed.current(9,0,0,180).text().endsWith("сзади"));
        assertTrue(feed.current(10,0,9,180).text().endsWith("рядом"));
        assertNull(feed.current(2505,0,0,0));
    }

    @Test void aCombatResultSupersedesTheBellAndCannotBeReplacedByAnotherBell() {
        feed.bell(20,0,0);
        feed.receive(true,FieldCue.SHIELD.key,FieldCue.SHIELD.caption,10);
        feed.receive(true,FieldCue.BREAK.key,FieldCue.BREAK.caption,11);
        feed.bell(-20,0,12);
        assertEquals(FieldCue.BREAK.caption,feed.current(20,0,0,0).text());
        assertNull(feed.current(2011,0,0,0));
        feed.bell(-20,0,2012);
        assertTrue(feed.current(2013,0,0,0).text().endsWith("справа"));
    }

    @Test void vanillaModeDoesNotConsumeMessagesAndLogoutClearsThePreviousFight() {
        for(int size:List.of(100,125,150,175)) {
            assertEquals(size,feed.percent());
            feed.cycle();
        }
        assertEquals(0,feed.percent());
        assertFalse(feed.receive(true,FieldCue.DRAW.key,FieldCue.DRAW.caption,0));
        feed.bell(0,15,0);
        assertNull(feed.current(10,0,0,0));
        feed.cycle();
        feed.cycle();
        assertTrue(feed.receive(true,FieldCue.INTERRUPT.key,"× Выстрел сорван",0));
        feed.clear();
        assertEquals(125,feed.percent());
        assertNull(feed.current(10,0,0,0));
        assertTrue(feed.receive(true,FieldCue.INTERRUPT.key,"× Выстрел сорван",11));
        assertEquals("× Выстрел сорван",feed.current(12,0,0,0).text());
    }

    @Test void everyScaleFitsTheExistingHeaderAtCommonAndNarrowGuiWidths() {
        for(int pixels:List.of(960,1366,1920,2560))for(int gui=1;pixels/gui>=320;gui++) {
            int width=pixels/gui;
            int leftOfRadar=width-Math.clamp(width/6,82,132)-8;
            int available=leftOfRadar-17-18;
            for(int size:List.of(100,125,150,175))for(int measured:List.of(60,114,172,251,427)) {
                var line=Layout.fit(size,measured,available,9);
                assertTrue(line.width()<=available);
                assertTrue(line.y()>=20);
                assertTrue(line.y()+9*line.scale()<=36);
                assertTrue(line.scale()>0 && line.scale()<=size/100f);
                if(measured==60)assertEquals(size/100f,line.scale());
            }
        }
    }
}
