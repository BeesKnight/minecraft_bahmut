package ru.lastbahmut.maps;

import java.util.List;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import ru.lastbahmut.maps.BattleMap.Point;
import ru.lastbahmut.maps.BattleMap.Site;
import ru.lastbahmut.simulation.Navigation;

import static org.junit.jupiter.api.Assertions.*;
import static ru.lastbahmut.maps.MapPlan.Tile.*;

final class FortressTest {
    @ParameterizedTest
    @ValueSource(strings={"long","normal","blitz"})
    void aBreachAdmitsTheFlankButClosingItLeavesTheInnerPassageOpen(String profile) {
        var map=BattleMap.load(profile);
        var nav=new Navigation(map);
        var plan=MapPlan.forMap(map);
        for(var site:map.sites()) {
            if(!site.id().equals("fort") && !site.id().equals("citadel"))continue;
            for(int side:new int[]{-1,1}) {
                var outside=SiteAccess.world(site,9*side,0,38);
                var wall=SiteAccess.world(site,9*side,0,37);
                var turn=SiteAccess.world(site,9*side,0,32);
                var end=SiteAccess.world(site,29*side,0,32);
                assertFalse(clear(nav,outside,turn));
                // Remove just one column of the real gate damage mask.
                nav.changes("breach",List.of(new MapPlan.Change(wall.x(),wall.y(),wall.z(),AIR),
                        new MapPlan.Change(wall.x(),wall.y()+1,wall.z(),AIR),
                        new MapPlan.Change(wall.x(),wall.y()+2,wall.z(),AIR)));
                assertTrue(clear(nav,outside,turn),site::id);
                assertTrue(clear(nav,turn,end),site::id);
                nav.changes("breach",List.of());
                assertFalse(clear(nav,outside,turn));
                assertTrue(clear(nav,end,turn),site::id);
                for(int exit:new int[]{19,29}) {
                    var yard=SiteAccess.world(site,exit*side,0,28);
                    var hall=SiteAccess.world(site,exit*side,0,32);
                    assertTrue(clear(nav,yard,hall),site::id);
                    assertTrue(clear(nav,hall,yard),site::id);
                }
                for(int y=0;y<7;y++) {
                    var rung=SiteAccess.world(site,26*side,y,31);
                    assertEquals(LADDER_SOUTH.rotated(site.rotation()),plan.tileAt(rung.x(),rung.y(),rung.z()));
                    var backing=SiteAccess.world(site,26*side,y,30);
                    assertEquals(STRIPPED_SPRUCE_LOG,plan.tileAt(backing.x(),backing.y(),backing.z()));
                }
                var above=SiteAccess.world(site,26*side,7,32);
                var below=SiteAccess.world(site,26*side,0,32);
                assertTrue(nav.fits(above.x()+.5,above.y(),above.z()+.5,.3,2));
                assertTrue(nav.fits(below.x()+.5,below.y(),below.z()+.5,.3,2));
                assertFalse(nav.visible(below.x()+.5,below.y()+1.6,below.z()+.5,
                        above.x()+.5,above.y()+1.6,above.z()+.5));
            }
        }
    }

    private static boolean clear(Navigation nav,Point a,Point b) {
        return nav.clear(a.x()+.5,a.y(),a.z()+.5,b.x()+.5,b.y(),b.z()+.5,.3,2);
    }

    @ParameterizedTest
    @ValueSource(strings={"long","normal","blitz"})
    void firingSlitsGiveSightWithoutOpeningAnotherDoor(String profile) {
        var map=BattleMap.load(profile);
        var nav=new Navigation(map);
        for(Site site:map.sites()) {
            if(!site.id().equals("fort") && !site.id().equals("citadel"))continue;
            for(int x:new int[]{-23,-15,15,23}) {
                var inside=SiteAccess.world(site,x,0,32);
                var yard=SiteAccess.world(site,x,0,28);
                assertFalse(clear(nav,inside,yard));
                assertTrue(nav.visible(inside.x()+.5,inside.y()+1.6,inside.z()+.5,
                        yard.x()+.5,yard.y()+1.6,yard.z()+.5));
                assertFalse(nav.visible(inside.x()+.5,inside.y()+.8,inside.z()+.5,
                        yard.x()+.5,yard.y()+.8,yard.z()+.5));
                assertFalse(nav.visible(inside.x()+1.5,inside.y()+1.6,inside.z()+.5,
                        yard.x()+1.5,yard.y()+1.6,yard.z()+.5));
            }
        }
    }
}
