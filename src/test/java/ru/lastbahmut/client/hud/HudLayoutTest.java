package ru.lastbahmut.client.hud;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class HudLayoutTest {
    @Test void allGuiScalesClearTheCrosshairVoiceAndVanillaBarsEvenWithRadioAndCombatSubtitles() {
        for(int[] res:new int[][]{{854,480},{1280,720},{1920,1080},{320,240}}) {
            for(int gui=1;res[0]/gui>=320 && res[1]/gui>=240;gui++) {
                int w=res[0]/gui,h=res[1]/gui;
                for(boolean effects:new boolean[]{false,true})for(boolean map:new boolean[]{false,true}) {
                    var layout=HudLayout.fit(w,h,map,effects);
                    assertTrue(layout.leftWidth()>=210);
                    assertTrue(HudLayout.LEFT+layout.leftWidth()<=layout.mapLeft());
                    assertTrue(layout.mapTop()+layout.mapSize()<=h/2-8);
                    if(effects)assertTrue(layout.mapTop()>=55);
                    assertEquals(map,layout.mapSize()>0);
                    for(int font:new int[]{100,115,130})for(int lines=1;lines<=3;lines++) {
                        int box=Math.ceilDiv((6+11*lines)*font,100);
                        int top=layout.promptTop(box,46);
                        assertTrue(top>=46);
                        assertTrue(top+box<=h/2-16 || top>=h/2+16);
                        assertTrue(top+box<=h-94);
                    }
                }
            }
        }
    }

    @Test void oversizedPromptIsDeclinedInsteadOfCoveringVitals() {
        var layout=HudLayout.fit(427,240,true,true);
        assertEquals(-1,layout.promptTop(90,46));
        assertEquals(46,layout.promptTop(22,46));
        assertTrue(HudLayout.fit(854,480,true,true).promptTop(22,46)>240);
    }
}
