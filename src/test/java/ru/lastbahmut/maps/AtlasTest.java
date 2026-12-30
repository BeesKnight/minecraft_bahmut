package ru.lastbahmut.maps;

import java.util.Arrays;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.*;

final class AtlasTest {
    @ParameterizedTest
    @ValueSource(strings = {"mill", "blitz", "normal", "long"})
    void worldXZCorrespondToOpaquePagePixels(String profile) {
        BattleMap map = BattleMap.load(profile);
        Atlas page = Atlas.render(profile);
        assertEquals(map.width(), page.width());
        assertEquals(map.length(), page.height());
        assertEquals(map.width() * map.length(), page.pixels().length);
        assertTrue(Arrays.stream(page.pixels()).allMatch(c -> c >>> 24 == 255));

        BattleMap.Point crossing = map.point("bridge");
        int z = crossing.z(), x = crossing.x();
        int deep = pixel(page, x - 30, z);
        assertTrue(blue(deep) > red(deep) + 35, "open water or ice");
        assertTrue(green(pixel(page, x - 30, z + map.riverRadius())) > green(deep), "shallows");
        assertWarm(pixel(page, x, z), "timber deck");
        assertWarm(pixel(page, map.point("westA").x(), z), "western crossing");
        BattleMap.Point hospital = map.point("hospital");
        assertWarm(pixel(page, hospital.x(), hospital.z()), "hospital roof");
        int light = pixel(page, hospital.x(), hospital.z() - 10);
        int shade = pixel(page, hospital.x(), hospital.z() + 10);
        assertTrue(green(light) > green(shade) + 20, "hospital casts a shadow to the south");
        BattleMap.Point bunker = map.point("bunker");
        int moss = pixel(page, bunker.x(), bunker.z());
        assertTrue(green(moss) > red(moss) && green(moss) > blue(moss), "camouflaged roof");
    }

    @Test void outputDependsOnlyOnBundledMap() {
        Atlas a = Atlas.render("mill");
        Atlas b = Atlas.render("mill");
        assertArrayEquals(a.pixels(), b.pixels());
        assertNotSame(a.pixels(), b.pixels());
        assertThrows(IllegalArgumentException.class, () -> Atlas.render("unknown"));
    }

    private static int pixel(Atlas page, int x, int z) {
        return page.pixels()[z * page.width() + x];
    }

    private static int red(int c) { return c >> 16 & 255; }
    private static int green(int c) { return c >> 8 & 255; }
    private static int blue(int c) { return c & 255; }

    private static void assertWarm(int argb, String name) {
        assertTrue(red(argb) > blue(argb) + 25, name);
    }
}
