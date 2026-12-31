package ru.lastbahmut.simulation;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import ru.lastbahmut.campaign.Campaign;
import ru.lastbahmut.engineering.Blueprint;
import ru.lastbahmut.maps.BattleMap;
import ru.lastbahmut.military.Army;
import static org.junit.jupiter.api.Assertions.*;
import static ru.lastbahmut.engineering.Blueprint.Kind.*;

class NavigationTest {
    private final BattleMap map=BattleMap.load("blitz");
    private final Navigation nav=new Navigation(map);

    @Test void winterEscortCanLeaveThinShutterAndTurnAtTheRoadsidePost() {
        var winter=new Navigation(BattleMap.load("long"));
        for(var start:new double[][]{{447.82,547.81},{447.70,556.45},{445.30,494.31},{492.699999988,394.68325}}) {
            double x=start[0],z=start[1];
            for(int tick=0;tick<1500;tick++) {
                winter.advance();
                var step=winter.step(15,x,z,501,425,.17);
                assertTrue(Math.hypot(step.x()-x,step.z()-z)<=.17001);
                x=step.x();z=step.z();
                if(step.arrived())break;
            }
            assertEquals(0,Math.hypot(x-501,z-425),.01,"Stopped at "+x+" / "+z);
        }
    }

    @Test void onlyPlacedBlocksChangeTheRouteDuringConstruction() {
        var wall=new Blueprint(WALL,250,176,0,1);
        var steps=ru.lastbahmut.engineering.BuildSequence.forPlan(wall).steps();
        nav.construction(Map.of(wall,List.of()));
        assertTrue(nav.clear(250.5,168,250.5,183));
        nav.construction(Map.of(wall,steps));
        assertFalse(nav.clear(250.5,168,250.5,183));
        nav.construction(Map.of());
        assertTrue(nav.clear(250.5,168,250.5,183));
    }

    private List<Navigation.Step> walk(long id,double x,double z,double tx,double tz) {
        var result=new ArrayList<Navigation.Step>();
        for (int tick=0;tick<6000;tick++) {
            nav.advance();
            var step=nav.step(id,x,z,tx,tz,.18);
            assertTrue(Math.hypot(step.x()-x,step.z()-z)<=.180001,"Never jump a wall");
            assertTrue(nav.clear(x,z,step.x(),step.z()),"Swept footprint");
            assertTrue(nav.free(step.x(),step.z()),"Standing room at both ends");
            x=step.x();z=step.z();
            result.add(step);
            if (step.arrived()) return result;
        }
        fail("No route after 6000 ticks at "+x+", "+z);
        return result;
    }

    @Test void crewAndBothArmiesNavigateAroundAnApprovedWall() {
        var wall=new Blueprint(WALL,250,176,0,1);
        assertTrue(nav.clear(250.5,168,250.5,183));
        nav.works(List.of(wall));
        assertFalse(nav.clear(250.5,168,250.5,183));
        assertFalse(nav.clear(246.5,176.5,247.5,175.5));
        assertFalse(nav.free(246.85,176.5));
        assertFalse(nav.canProject("ravager",246.5,176.5));
        for(long id:new long[]{-1,2,3}) {
            var path=walk(id,250.5,168,250.5,183);
            assertTrue(path.stream().anyMatch(p -> Math.abs(p.x()-250.5)>3.7));
        }
        nav.works(Map.of(wall,0));
        assertTrue(nav.clear(250.5,168,250.5,183));
    }

    @Test void approvalChecksTheWholeFootprintAfterLoadingWithoutCachingOldOrders() {
        var saved=Campaign.start("blitz",1,1,1).save();
        var campaign=Campaign.load(saved);
        var first=campaign.units().getFirst();
        var blocked=new Blueprint(WALL,(int)first.x(),(int)first.z(),0,1);
        assertTrue(campaign.occupied(blocked));
        var wall=new Blueprint(WALL,250,176,0,1);
        assertFalse(campaign.occupied(wall));
        assertTrue(nav.intersects(wall.cells(200),"ravager",246.5,176.5));
        assertFalse(nav.intersects(wall.cells(200),"archer",246.5,176.5));
        nav.works(List.of(wall));
        assertTrue(nav.canProject("archer",246.7,176.5));
    }

    @Test void aMovingLeaderKeepsTheCurrentCornerUntilTheDestinationChangesMaterially() {
        nav.works(List.of(new Blueprint(WALL,250,176,0,1)));
        nav.advance();
        var first=nav.step(19,250.5,168,250.5,185,.18);
        assertTrue(nav.expanded()>0);
        nav.advance();
        nav.step(19,first.x(),first.z(),250.8,185,.18);
        assertEquals(0,nav.expanded());
    }

    @Test void bunkerUsesDoorsAndOnlyDamageOpensTheFiringSlit() {
        var bunker=new Blueprint(BUNKER,250,176,0,1);
        nav.works(List.of(bunker));
        assertTrue(nav.clear(250.5,170.5,250.5,176.5));
        assertFalse(nav.clear(250.5,176.5,250.5,183.5));
        assertTrue(nav.visible(250.5,176.5,250.5,183.5));
        var exit=walk(4,250.5,176.5,250.5,182.5);
        assertTrue(exit.stream().anyMatch(p -> p.z()<173));
        nav.works(Map.of(bunker,100));
        assertTrue(nav.clear(250.5,176.5,250.5,183.5));
    }

    @Test void deepTrenchRequiresAnExitAndFitsUnderItsCover() {
        var trench=new Blueprint(DITCH,250,176,0,1,4);
        nav.works(List.of(trench));
        assertEquals(63,nav.floor(250.5,176.5)); // firing step
        assertEquals(62,nav.floor(249.5,176.5)); // floor
        assertFalse(nav.clear(249.5,174.5,249.5,176.5));
        assertTrue(nav.clear(250.5,174.5,250.5,176.5));
        var route=walk(-3,249.5,174.5,249.5,176.5);
        assertTrue(route.stream().anyMatch(p -> p.x()<249 || p.x()>=250));
        nav.works(List.of(trench,new Blueprint(ROOF,250,176,0,1,4)));
        assertTrue(nav.clear(249.5,176.5,251.5,176.5));
        assertTrue(nav.free(250.5,177.5));
        assertFalse(nav.clear(250.5,178.5,250.5,177.5)); // parapet
    }

    @Test void worldProbeStopsAnUnplannedBarrierWithoutTeleporting() {
        int ground=7|7<<6;
        nav.probe((x,z) -> z==176 && x>=247 && x<=253 ? ground|24 : -1);
        var path=walk(42,250.5,168,250.5,184);
        for (var p : path) if (p.z()>175.7 && p.z()<177.3)
            assertFalse(p.x()>246.7 && p.x()<254.3);
        assertFalse(nav.canProject("infantry",250.5,176.5));
        nav.probe(null);
        assertTrue(nav.canProject("infantry",250.5,176.5));
    }

    @Test void activeSoldiersStayInTheirWorldAndRouteStillAppliesOnHandoff() {
        var army=new Army();
        var march=new March(map);
        var wall=new Blueprint(WALL,250,176,0,1);
        march.navigation().works(List.of(wall));
        for (String id : List.of("alex",Army.ENEMY)) {
            var squad=army.form(id,3,250,166,true);
            squad.issue("assault",250,188,army.lead(squad));
        }
        for (var f : army.fighters()) f.local=true;
        for(int i=0;i<100;i++) march.move(army,true,false);
        for (var f : army.fighters()) {
            assertEquals(166,f.z);
            f.local=false;
        }
        for(int i=0;i<400;i++) {
            march.move(army,true,false);
            for (var f : army.fighters()) assertTrue(march.navigation().free(f.x,f.z));
        }
        for (var f : army.fighters()) assertTrue(f.z>=187);
    }

    @Test void theFortressHasARealGateAndAnAbsentBridgeRequiresTheFord() {
        var gate=walk(2,165.5,48.5,249.5,50.5);
        assertTrue(gate.stream().anyMatch(p -> Math.abs(p.z()-50)>34));
        nav.bridge(false);
        var ford=walk(-5,250.5,395,250.5,265);
        assertTrue(ford.stream().anyMatch(p -> Math.abs(p.z()-330)<2 && Math.abs(p.x()-70)<4));
        nav.bridge(true);
        var deck=walk(-5,250.5,395,250.5,265);
        assertTrue(deck.stream().allMatch(p -> Math.abs(p.x()-250)<4));
    }
}
