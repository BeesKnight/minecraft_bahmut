package ru.lastbahmut.client.ui;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

class HudSettingsTest {
    @TempDir Path profile;

    @Test void onlyAnExplicitChangeWritesToTheCurrentProfile() throws IOException {
        var path=profile.resolve("config/lastbahmut-hud.properties");
        var vanilla=Files.writeString(profile.resolve("options.txt"),"unchanged");
        assertEquals(HudSettings.DEFAULT,HudSettings.read(path));
        assertFalse(Files.exists(path));
        for(var mode:HudSettings.Mode.values()) {
            var next=new HudSettings(mode,false,false,130,0,true,175);
            next.write(path);
            assertEquals(next,HudSettings.read(path));
        }
        HudSettings.DEFAULT.write(path);
        assertEquals(HudSettings.DEFAULT,HudSettings.read(path));
        assertEquals("unchanged",Files.readString(vanilla));
        assertFalse(Files.readString(path).contains("volume"));
    }

    @Test void malformedOptionsCannotHideAllHintsOrBreakScaling() throws IOException {
        var path=Files.writeString(profile.resolve("hud.properties"),"""
                mode=INVALID
                scale=-100
                minimap=oops
                clickOrders=oops
                hints=?
                motion=101
                subtitles=hello
                """);
        assertEquals(HudSettings.DEFAULT,HudSettings.read(path));
        Files.writeString(path,"mode=MINIMAL\nscale=115\nmotion=50\nsubtitles=0\n");
        assertEquals(new HudSettings(HudSettings.Mode.MINIMAL,true,true,115,50,false,0),HudSettings.read(path));
    }

    @Test void theModeButtonCyclesWithoutAKeyBinding() {
        var mode=HudSettings.DEFAULT.mode();
        assertSame(HudSettings.Mode.DETAILED,mode.next());
        assertSame(HudSettings.Mode.MINIMAL,mode.next().next());
        assertSame(mode,mode.next().next().next());
    }
}
