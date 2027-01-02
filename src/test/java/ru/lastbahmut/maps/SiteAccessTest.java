package ru.lastbahmut.maps;

import java.io.IOException;
import java.io.StringReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import ru.lastbahmut.maps.BattleMap.Point;
import ru.lastbahmut.simulation.Navigation;
import static org.junit.jupiter.api.Assertions.*;
import static ru.lastbahmut.maps.MapPlan.Tile.*;

final class SiteAccessTest {
    @ParameterizedTest
    @ValueSource(strings={"long","blitz","normal","mill"})
    void entrancesHaveARealFloorHeadroomAndAnEngineeringExclusion(String profile) {
        var map=BattleMap.load(profile);
        var plan=MapPlan.forMap(map);
        var nav=new Navigation(map);
        for(var site:map.sites()) {
            var entrances=SiteAccess.entrances(map,site.id());
            switch(site.kind()) {
                case "loading","unloading","flag","pad","junction","spawn","bridge" -> { }
                default -> assertFalse(entrances.isEmpty(),site::id);
            }
            for(var p:entrances) {
                String label=site.id()+" "+p;
                assertTrue(SiteAccess.protectedCell(map,p.x(),p.z()),label);
                assertNotEquals(AIR,plan.tileAt(p.x(),p.y()-1,p.z()),label);
                assertEquals(AIR,plan.tileAt(p.x(),p.y(),p.z()),label);
                assertEquals(AIR,plan.tileAt(p.x(),p.y()+1,p.z()),label);
                assertTrue(nav.fits(p.x()+.5,p.y(),p.z()+.5,.3,2),label);
            }
        }
        for(var stop:Workstations.all(map)) {
            assertTrue(SiteAccess.protectedCell(map,stop.x(),stop.z()),stop::toString);
            assertEquals(stop.label(),TerrainText.ru(stop.labelKey()));
            assertFalse(TerrainText.format("en_us",stop.labelKey()).isBlank());
        }
    }

    @Test void alternateSitePlacementDoesNotShareTheBundledStationIndex() {
        var map=BattleMap.load("blitz");
        var stop=Workstations.all(map).stream().filter(s->s.id().equals("sawmill")).findFirst().orElseThrow();
        var moved=BattleMap.parse("blitz",file->{
            try(var in=SiteAccessTest.class.getResourceAsStream("/data/lastbahmut/maps/blitz/"+file)) {
                var text=new String(in.readAllBytes(),StandardCharsets.UTF_8);
                return new StringReader(file.equals("sites.json")?text.replace("[288,0,236]","[296,0,236]"):text);
            } catch(IOException e) { throw new UncheckedIOException(e); }
        });
        assertEquals(stop,Workstations.at(map,stop.x(),stop.y(),stop.z()));
        assertNull(Workstations.at(moved,stop.x(),stop.y(),stop.z()));
        assertEquals(stop.tile(),Workstations.at(moved,stop.x()+8,stop.y(),stop.z()).tile());
        assertEquals(stop,Workstations.at("blitz",stop.x(),stop.y(),stop.z()));
    }

    @Test void bothHamletExitsAreClearAndTheLitterAndCargoPadsStayAvailable() {
        var map=BattleMap.load("long");
        var nav=new Navigation(map);
        var doors=SiteAccess.entrances(map,"hamlet");
        var yard=map.point("hamlet").offset(0,0,9);
        walk(nav,yard,doors.getFirst());
        walk(nav,doors.getFirst(),doors.getLast());
        for(int x:new int[]{-3,-2,4})for(int z:new int[]{-1,1}) {
            var pad=yard.offset(x,0,z);
            assertTrue(nav.fits(pad.x()+.5,pad.y(),pad.z()+.5,.4,3),pad::toString);
            assertTrue(SiteAccess.protectedCell(map,pad.x(),pad.z()));
        }
    }

    @Test void protectTheHospitalRouteAndKeepTheHollowBuildable() {
        var map=BattleMap.load("long");
        for(String id:List.of("hospital","fieldHospital","cityHospital")) {
            var p=SiteAccess.entrances(map,id).getFirst();
            for(int x=-1;x<=1;x++)for(int dz=0;dz<=5;dz++)
                assertTrue(SiteAccess.protectedCell(map,p.x()+x,p.z()-dz),id);
        }
        var gate=CityCourtyard.GATE;
        for(int x=CityCourtyard.WEST;x<=gate.x()+2;x++)
            assertTrue(SiteAccess.protectedCell(map,x,gate.z()));
        var start=map.point("hollowWest");
        for(int x=start.x();x<=map.point("hollowEast").x();x++)
            for(int z=start.z()-1;z<=start.z()+1;z++)assertFalse(SiteAccess.protectedCell(map,x,z));
    }

    @Test void bothFlightsLeadToTheQuarryFloorAndBack() {
        var map=BattleMap.load("long");
        var nav=new Navigation(map);
        for(var id:List.of("quarry","mine","passMine","coal")) {
            var floor=map.point(id).offset(0,-2,0);
            for(var entrance:SiteAccess.entrances(map,id)) {
                walk(nav,entrance,floor);
                walk(nav,floor,entrance);
            }
        }
    }

    @Test void theRampHasTwoOpenApproachesAndNoRoadUnderTheTimber() {
        var map=BattleMap.load("long");
        var nav=new Navigation(map);
        for(var id:List.of("sawmill","largeSawmill")) {
            var platform=SiteAccess.entrances(map,id).getLast();
            var yard=map.point(id).offset(9,0,8);
            var side=map.point(id).offset(7,0,6);
            walk(nav,yard,platform);
            walk(nav,platform,side);
            walk(nav,side,platform);
            walk(nav,platform,yard);
            assertFalse(nav.fits(platform.x()+.5,platform.y()-1,platform.z()+.5,.3,2));
        }
    }

    @Test void bothLodestoneTowersCanBeAssaultedFromTheGallery() {
        var map=BattleMap.load("long");
        var nav=new Navigation(map);
        for(var id:List.of("human2","mob2")) {
            var doors=SiteAccess.entrances(map,id);
            walk(nav,doors.getFirst(),doors.getLast());
            walk(nav,doors.getLast(),doors.getFirst());
            var room=MagnetRoom.of(id);
            var p=map.point(id);
            assertTrue(room.canCapture(1.5,0,.5,true));
            assertFalse(room.canCapture(1.5,0,.5,false));
            assertFalse(room.canCapture(1.5,6,.5,true));
            assertFalse(room.canCapture(3.5,0,.5,true));
            assertFalse(nav.visible(p.x()+1.5,p.y()+7.6,p.z()+.5,p.x()+1.5,p.y()+1.6,p.z()+.5));
        }
    }

    @Test void cityPassagesLeadUpToCoverAndTheVillageHasOpenOrchards() {
        var map=BattleMap.load("long");
        var plan=MapPlan.forMap(map);
        var nav=new Navigation(map);
        int blocks=0,trees=0;
        for(var f:plan.fills()) {
            if(f.tile()==OAK_LOG && f.z()>500 && f.z()<750 && f.dy()==3)trees++;
            if(f.tile()!=LADDER_EAST || f.z()<3000 || f.z()>3356 || f.dy()!=5)continue;
            int x=f.x()+4,z=f.z()+4;
            if(plan.tileAt(x+5,64,z+3)!=WOOD_STAIRS_WEST)continue;
            blocks++;
            assertTrue(nav.clear(x-7+.5,z+.5,x+7+.5,z+.5));
            assertFalse(nav.visible(x-2+.5,70.6,z+3.5,x-6+.5,65.6,z+3.5));
            var inside=new Point(x,69,z+3);
            var outside=new Point(x+7,64,z+3);
            walk(nav,outside,inside);
            walk(nav,inside,outside);
        }
        assertTrue(blocks>=8,"Too few open tenements: "+blocks);
        assertTrue(trees>=6,"No village orchard");
    }

    private static void walk(Navigation nav,Point from,Point to) {
        double x=from.x()+.5,y=from.y(),z=from.z()+.5;
        for(int i=0;i<240;i++) {
            nav.advance();
            var step=nav.step(172,x,y,z,to.x()+.5,to.y(),to.z()+.5,.21,"worker");
            assertTrue(Math.abs(step.y()-y)<=1,"Skipped a floor");
            x=step.x(); y=step.y(); z=step.z();
            if(step.arrived())break;
        }
        String label=from+" -> "+to+" stopped at "+x+"/"+y+"/"+z;
        assertEquals(to.y(),y,.01,label);
        assertEquals(to.x()+.5,x,.05,label);
        assertEquals(to.z()+.5,z,.05,label);
    }
}
