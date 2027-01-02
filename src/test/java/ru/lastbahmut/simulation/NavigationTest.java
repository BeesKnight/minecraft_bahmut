package ru.lastbahmut.simulation;

import com.google.gson.Gson;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import ru.lastbahmut.campaign.Campaign;
import ru.lastbahmut.engineering.Blueprint;
import ru.lastbahmut.maps.BattleMap;
import ru.lastbahmut.maps.MapPlan;
import ru.lastbahmut.medical.Rescue;
import static ru.lastbahmut.maps.MapPlan.Tile.*;
import ru.lastbahmut.military.Army;
import static org.junit.jupiter.api.Assertions.*;
import static ru.lastbahmut.engineering.Blueprint.Kind.*;

class NavigationTest {
    private final BattleMap map=BattleMap.load("blitz");
    private final Navigation nav=new Navigation(map);

    @Test void wallWarningRequiresSustainedLackOfProgressAndClearsOnMovement() {
        var army=new Army();
        var squad=army.form("a",3,250,175,true);
        var f=army.lead(squad);
        f.x=250.5;f.z=175.5;f.targetX=250.5;f.targetZ=190;
        nav.works(List.of(new Blueprint(WALL,250,176,0,1)));
        for(int i=0;i<60;i++)nav.observe(f);
        assertEquals("",nav.halt(f));
        nav.observe(f);
        assertEquals("Упёрся в стену",nav.halt(f));
        nav.works(List.of());
        f.z+=.7;
        nav.observe(f);
        assertEquals("",nav.halt(f));
    }

    @Test void recoilUsesMatchTimeAcrossReloadAndEndsAtTheHeldPost() {
        var march=new March(map);
        var army=new Army();
        var squad=army.form("a",List.of("infantry"),250.5,175.5);
        var f=army.lead(squad);
        f.x=250.5; f.z=175.5;
        squad.issue("hold",f.x,f.z,f);
        army.bind(march.navigation());
        march.tactics.recoil(f,0,-1,100);
        march.weather(101);
        march.tactics.update(army,101);
        march.move(army,true,false);
        assertEquals(175.9,f.z,1e-8);

        var gson=new Gson();
        var copy=gson.fromJson(gson.toJson(army),Army.class);
        var resumed=new March(map);
        copy.bind(resumed.navigation());
        var restored=copy.fighter(f.id);
        for(int tick=102;tick<=111;tick++) {
            march.weather(tick);
            march.tactics.update(army,tick);
            march.move(army,true,false);
            resumed.weather(tick);
            resumed.tactics.update(copy,tick);
            resumed.move(copy,true,false);
            assertEquals(f.x,restored.x);
            assertEquals(f.z,restored.z);
            if(tick==102)assertEquals(175.9+.364,f.z,1e-8);
            if(tick==110)assertEquals(176.7,f.z,1e-8);
        }
        assertEquals(176.7-.139,f.z,1e-8);
    }

    @Test void recoilCannotAccelerateShelterOrdersOrMoveLocalEntities() {
        var march=new March(map);
        var army=new Army();
        var squad=army.form("a",List.of("infantry"),250.5,175.5);
        var f=army.lead(squad);
        f.x=250.5; f.z=175.5;
        army.bind(march.navigation());
        march.tactics.recoil(f,0,-1,100);
        march.weather(101);
        march.tactics.update(army,101);
        f.local=true;
        march.move(army,true,false);
        assertEquals(175.5,f.z);
        f.local=false;
        f.shelterUntil=105;
        f.shelterX=f.x; f.shelterZ=170.5;
        march.move(army,true,false);
        assertEquals(175.5-.139,f.z,1e-8);
        f.shelterUntil=0;
        march.navigation().changes("barrier",List.of(new MapPlan.Change(250,64,176,STONE_BRICKS)));
        march.weather(102);
        march.tactics.update(army,102);
        march.move(army,true,false);
        assertTrue(f.z<176);
        assertTrue(march.navigation().canProject(f.role,f.x,f.y,f.z));
    }

    @Test void medicLeaderLeavesFormationStopsAtFourAndResumesAfterCare() {
        var march=new March(map);
        var army=new Army();
        var squad=army.form("a",List.of("infantry","infantry","infantry"),250.5,175.5);
        var medic=army.lead(squad);
        medic.duty="medic";
        medic.dressings=3;
        var rear=army.fighter(squad.members.getLast());
        rear.z=150.5;
        squad.issue("assault",250.5,190.5,medic);
        army.bind(march.navigation());
        double start=medic.z;
        march.move(army,true,false);
        assertEquals(start,medic.z);
        assertTrue(rear.z>150.5);

        var patient=new Rescue.Patient(100,squad.id,Rescue.Phase.BLEEDING,600,
                medic.x,medic.y,start+8,0,0);
        army.medicalTargets(id->id==medic.id?patient:null);
        march.move(army,true,false);
        assertEquals(patient.z(),medic.targetZ);
        assertEquals(patient.y(),medic.targetY);
        assertTrue(medic.z>start);
        medic.z=patient.z()-4;
        march.move(army,true,false);
        assertEquals(patient.z()-4,medic.z);
        assertEquals(medic.z,medic.targetZ);

        medic.local=true;
        medic.z=start;
        march.move(army,true,false);
        assertEquals(start,medic.z);
        assertEquals(patient.z(),medic.targetZ);
        medic.local=false;
        army.medicalTargets(id->null);
        rear.z=start;
        march.move(army,true,false);
        assertTrue(medic.z>start);
        assertEquals(0,medic.targetY);
        assertNotEquals(patient.z(),medic.targetZ);
    }

    @Test void squadContinuesItsOrderUntilTheNextLeaderIsAppointed() {
        var march=new March(map);
        var army=new Army();
        var squad=army.form("a",3,250.5,175.5,true);
        squad.issue("assault",250.5,190.5,army.lead(squad));
        army.kill(squad.leader,1,ignored->{});
        assertEquals(0,squad.leader);
        var remote=army.fighter(squad.members.getFirst());
        var local=army.fighter(squad.members.getLast());
        local.local=true;
        double start=remote.z, projected=local.z;
        march.move(army,true,false);
        assertTrue(remote.z>start);
        assertTrue(local.targetZ>projected);
        assertEquals(projected,local.z);
    }

    @Test void replanningInsideTheBridgeApproachKeepsTheDirectionOfTravel() {
        var first=new Navigation(map);
        first.bridge(true);
        var at=first.step(27,250.5,64,343.5,258,0,299,.139,"infantry");
        for(int i=0;i<13;i++)at=first.step(27,at.x(),at.y(),at.z(),258,0,299,.139,"infantry");
        nav.bridge(true);
        var resumed=nav.step(27,at.x(),at.y(),at.z(),258,0,299,.139,"infantry");
        var continuous=first.step(27,at.x(),at.y(),at.z(),258,0,299,.139,"infantry");
        assertTrue(resumed.z()<at.z());
        assertEquals(continuous,resumed);
    }

    @Test void winterFlankMarchNeverDetoursToTheCentreRoad() {
        var winter=new Navigation(BattleMap.load("long"));
        for(int start:new int[]{140,860}) {
            double x=start,z=1060;
            int goal=start==140?160:840;
            for(int t=0;t<2700;t++) {
                winter.advance();
                var step=winter.step(start,x,z,goal,750,.126);
                assertTrue(Math.hypot(step.x()-x,step.z()-z)<=.126001);
                assertTrue(Math.abs(step.x()-start)<=35,"Unexpected cross-map turn at "+step);
                x=step.x();z=step.z();
                if(step.arrived())break;
            }
            assertEquals(0,Math.hypot(x-goal,z-750),.01);
        }
    }

    @Test void winterEscortPassesTheGateAndConstructionAndReturnsFromTheVillage() {
        var map=BattleMap.load("long");
        var march=new March(map);
        var nav=march.navigation();
        var army=new Army();
        var spawn=map.spawn(true);
        var group=army.form("a",6,spawn.x(),spawn.z(),true);
        var obstacle=new Blueprint(WALL,474,420,0,1);
        var works=ru.lastbahmut.engineering.BuildSequence.forPlan(obstacle).steps();
        for(var id:List.of("village","barracks")) {
            var p=map.point(id);
            boolean back=id.equals("barracks");
            group.issue(back?"retreat":"follow",p.x(),p.z()+9,army.lead(group));
            group.demobilizing=back;
            for(int tick=0;tick<5600;tick++) {
                if(tick==0)nav.construction(Map.of(obstacle,List.of()));
                if(tick==900)nav.construction(Map.of(obstacle,works));
                if(tick==1800)nav.construction(Map.of());
                for(var fighter:army.fighters())fighter.local=tick%810<120;
                march.move(army,true,false);
                for(var f:army.fighters()) if(f.local) {
                    var q=nav.shared(group.id,f.id,f.role,f.x,f.z,f.targetX,f.targetZ);
                    double d=Math.hypot(q.x()-f.x,q.z()-f.z);
                    if(d<.01)continue;
                    double k=Math.min(1,.13/d);
                    double x=f.x+(q.x()-f.x)*k,z=f.z+(q.z()-f.z)*k;
                    assertTrue(nav.clear(f.x,f.z,x,z));
                    f.x=x;f.z=z;
                }
            }
            for(var f:army.fighters()) {
                assertTrue(f.distance2(p.x(),p.z())<=144,id+" fighter "+f.id+" stalled at "+f.x+" "+f.z);
                assertEquals("",nav.halt(f));
            }
        }
    }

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
    private static Navigation.Step reach(Navigation nav,Navigation.Step at,double x,int y,double z) {
        for(int tick=0;tick<600;tick++) {
            nav.advance();
            var step=nav.step(711,at.x(),at.y(),at.z(),x,y,z,.17,"archer");
            assertTrue(Math.hypot(step.x()-at.x(),step.z()-at.z())<=.17001);
            assertTrue(Math.abs(step.y()-at.y())<=1);
            if(step.arrived()) {
                assertEquals(x,step.x(),1e-6);
                assertEquals(y,step.y(),1e-6);
                assertEquals(z,step.z(),1e-6);
                return step;
            }
            at=step;
        }
        throw new AssertionError("Stopped at "+at+" towards "+x+", "+y+", "+z);
    }

    @Test void stairsReachTheGalleryAndReturnFromTheCorrectLevel() {
        var winter=new Navigation(BattleMap.load("long"));
        var start=new Navigation.Step(534.5,64,119.5,false);
        var landing=reach(winter,start,534.5,71,127.5);
        var corner=reach(winter,landing,538.5,71,127.5);
        var gallery=reach(winter,corner,538.5,71,115.5);
        assertEquals(71,winter.floor(gallery.x(),gallery.y(),gallery.z()));
        assertEquals(64,winter.floor(gallery.x(),gallery.z()));
        assertFalse(winter.visible(538.5,65.5,115.5,538.5,72.5,115.5));
        assertFalse(winter.clear(538.5,64,115.5,538.5,71,115.5,.3,2));
        reach(winter,gallery,534.5,64,119.5);
    }

    @Test void aLadderAddsOnlyTheVerticalEdgesItSpans() {
        var platform=new MapPlan.Change(251,68,176,SPRUCE_PLANKS);
        nav.changes("platform",List.of(platform));
        var blocked=nav.step(711,250.5,64,176.5,251.5,69,176.5,.17,"archer");
        assertFalse(blocked.arrived());
        var ladder=new ArrayList<MapPlan.Change>();
        for(int y=64;y<69;y++)ladder.add(new MapPlan.Change(250,y,176,LADDER_EAST));
        nav.changes("ladder",ladder);
        var up=reach(nav,new Navigation.Step(250.5,64,176.5,false),251.5,69,176.5);
        reach(nav,up,250.5,64,176.5);
        nav.changes("ladder",List.of());
        assertTrue(nav.canProject("worker",251.5,69,176.5));
        assertFalse(nav.canProject("ravager",251.5,69,176.5));
        assertEquals(64,nav.floor(251.5,176.5));
    }

    @Test void aHighProbeBlocksTheActualFloorOnlyUntilChunkUnload() {
        var floor=new MapPlan.Change(250,72,176,SPRUCE_PLANKS);
        nav.changes("deck",List.of(floor));
        var loaded=new java.util.concurrent.atomic.AtomicBoolean(true);
        nav.probe3d((x,y,z)->loaded.get() && x==250 && z==176 && y==74?1:-1);
        assertFalse(nav.canProject("worker",250.5,73,176.5));
        loaded.set(false);
        for(int i=0;i<20;i++)nav.advance();
        assertTrue(nav.canProject("worker",250.5,73,176.5));
        assertTrue(nav.canProject("worker",250.5,64,176.5));
    }

    @Test void terrainChangesInvalidateFootingAndReturnTheFirstRayContact() {
        int initial=nav.revision();
        var changes=List.of(new MapPlan.Change(250,63,176,AIR),new MapPlan.Change(250,65,177,COBBLESTONE));
        nav.changes("craters",changes);
        int changed=nav.revision();
        assertTrue(changed>initial);
        assertEquals(63,nav.floor(250.5,176.5));
        var hit=nav.hit(250.5,65.5,175.5,250.5,65.5,178.5);
        assertEquals(177,hit.z(),1e-6);
        assertEquals(.5,hit.fraction(),1e-6);
        nav.changes("craters",changes);
        assertEquals(changed,nav.revision());
        nav.changes("craters",List.of());
        assertEquals(64,nav.floor(250.5,176.5));
        assertNull(nav.hit(250.5,65.5,175.5,250.5,65.5,178.5));
    }

    @Test void sightUsesTheFiniteSmokeVolumeAndStopsBeforeAVisibleWallFace() {
        var march=new March(map);
        nav.works(List.of(new Blueprint(WALL,250,176,0,1)));
        assertTrue(nav.visible(250.5,65.5,181.5,250.5,65.5,177));
        assertFalse(nav.visible(250.5,65.5,181.5,250.5,65.5,176.9));
        march.navigation().clouds(List.of(new ru.lastbahmut.siege.BattleDamage.Cloud(250,65,176,300)));
        assertFalse(march.visible(250.5,65.5,169.5,250.5,65.5,182.5));
        assertTrue(march.visible(250.5,75.5,169.5,250.5,75.5,182.5));
        assertTrue(march.clearAir(250,65,155,250,65,166));
    }

    @Test void aGarrisonDirectlyAboveCannotBeHitThroughTheFloor() {
        var march=new March(map);
        var army=new Army();
        var archer=army.lead(army.form("a",List.of("archer"),250.5,176.5));
        var target=army.lead(army.form(Army.ENEMY,List.of("infantry"),250.5,176.5));
        archer.x=target.x=250.5;
        archer.z=target.z=176.5;
        march.navigation().changes("deck",List.of(new MapPlan.Change(250,68,176,SPRUCE_PLANKS)));
        march.navigation().elevation(new Navigation.Elevation() {
            public double feet(Army.Fighter f){return f==archer?64:69;}
            public double target(Army.Fighter f){return feet(f);}
            public void moved(Army.Fighter f,double feet){fail("Stationary targets");}
        });
        March.combat(army,100,false,s->{},march);
        assertEquals(20,target.health);
        assertEquals(24,archer.arrows);
    }

    @Test void overlappingTrenchesLoseTheParapetAtTheJunction() {
        var a=new Blueprint(DITCH,250,176,0,1,4);
        var b=new Blueprint(DITCH,250,177,1,0,4);
        for(var plans:List.of(List.of(a,b),List.of(b,a))) {
            nav.works(plans);
            assertEquals(62,nav.floor(250.5,177.5));
            assertEquals(AIR,nav.tileAt(250,64,177));
            assertTrue(nav.clear(250.5,176.5,250.5,178.5));
        }
    }

    @Test void everyDistantMarchGetsATurnEvenWithContinuousInvalidation() {
        var moved=new java.util.HashSet<Long>();
        for(int tick=0;tick<8;tick++) {
            nav.advance();
            nav.bridge(tick%2==0);
            for(long id=1;id<=100;id++) {
                var step=nav.step(id,250.5,163.5,250.5,211.5,.1);
                if(step.z()>163.5)moved.add(id);
            }
        }
        assertEquals(100,moved.size());
    }

    @Test void twoHundredAndFiftyFightersKeepTheFrameBudgetWhileWorksChange() {
        var march=new March(BattleMap.load("long"));
        var route=march.navigation();
        var army=new Army();
        for(int i=0;i<50;i++) {
            var s=army.form("s"+i,5,500,165+i*4,true);
            s.issue("follow",500,490,army.lead(s));
        }
        int ticks=800;
        long[] ns=new long[ticks];
        long searches=0,searchNanos=0,expanded=0;
        int queue=0;
        for(int t=0;t<ticks;t++) {
            long start=System.nanoTime();
            if(t%100==50)route.works(List.of(new Blueprint(WALL,500,385,0,1)));
            if(t%100==0)route.works(List.of());
            march.move(army,true,false);
            ns[t]=System.nanoTime()-start;
            var stats=route.stats();
            assertTrue(stats.expanded()<=18000);
            searches+=stats.plans();
            searchNanos+=stats.searchNanos();
            expanded+=stats.expanded();
            queue=Math.max(queue,stats.deferred());
        }
        assertEquals(250,army.fighters().size());
        assertTrue(searches>0 && expanded>0);
        java.util.Arrays.sort(ns);
        var vm=Runtime.getRuntime();
        System.out.printf(java.util.Locale.ROOT,
                "March 250 NPC %d ticks, p50 %.2f p95 %.2f p99 %.2f max %.2f ms, %d plans, %.4f ms/plan, %d nodes, peak deferred %d, heap end %.2f MiB%n",
                ticks,ns[ticks/2]/1e6,ns[ticks*95/100]/1e6,ns[ticks*99/100]/1e6,ns[ticks-1]/1e6,
                searches,searchNanos/1e6/searches,expanded,queue,(vm.totalMemory()-vm.freeMemory())/1048576.);
    }

    @Test void theEasternRidgeHidesTheRavineUntilTheObserverReachesItsLip() {
        var winter=new Navigation(BattleMap.load("long"));
        var hill=winter.map().point("eastLookout");
        var ravine=winter.map().point("ravine");
        double tx=ravine.x()+.5,tz=ravine.z()+.5;
        assertTrue(hill.y()>ravine.y());
        assertFalse(winter.visible(hill.x()+.5,hill.z()+.5,tx,tz));
        assertTrue(winter.visible(hill.x()+7.5,tz,tx,tz));
    }

    @Test void explainAClosedCrossingWithoutOpeningItWithAPatchOfRoad() {
        var profile=ru.lastbahmut.maps.routing.Routing.Profile.wagon(.4,.2);
        for(String id:List.of("mill","long")) {
            var route=new Navigation(BattleMap.load(id));
            var p=route.map().point("bridge");
            double x=p.x()+.5,z=p.z()+.5;
            assertTrue(route.support(x,p.y(),z,x,z+1,profile).passable());
            var bank=route.support(x+20,p.y(),z,x+20,z+1,profile);
            assertEquals(id.equals("long")?Navigation.Blockage.ICE:Navigation.Blockage.WATER,bank.blockage());
            route.bridge(false);
            route.changes("roads",List.of(new MapPlan.Change(p.x(),p.y()-1,p.z(),POLISHED_ANDESITE)));
            assertEquals(AIR,route.tileAt(p.x(),p.y()-1,p.z()));
            assertEquals(Navigation.Blockage.MISSING_BRIDGE,route.support(x,p.y(),z,x,z,profile).blockage());
        }
    }

    @Test void samplingTheStreetCannotOpenALiveBarrierAboveIt() {
        nav.changes("gallery",List.of(new MapPlan.Change(250,72,176,SPRUCE_PLANKS)));
        nav.probe3d((x,y,z)->x==250 && z==176 && y==74?1:-1);
        assertFalse(nav.canProject("worker",250.5,73,176.5));
        int revision=nav.revision();
        assertTrue(nav.canProject("worker",250.5,64,176.5));
        assertEquals(revision,nav.revision());
        assertFalse(nav.fits(250.5,73,176.5,.3,2));
        assertFalse(nav.visible(250.5,74.5,175.5,250.5,74.5,177.5));
    }

    @Test void anAscendingLocalWaypointChecksTheCeilingOnTheLanding() {
        var winter=new Navigation(BattleMap.load("long"));
        winter.probe3d((x,y,z)->x==534 && y==72 && z==127?1:-1);
        var stop=winter.waypoint(71,"worker",534.5,64,119.5,534.5,71,127.5);
        assertFalse(stop.arrived());
        assertFalse(winter.fits(534.5,71,127.5,.3,2));
        winter.probe3d(null);
        assertTrue(winter.canProject("worker",534.5,71,127.5));
    }

    @Test void aSavedMidRungPoseContinuesInBothDirectionsWithoutSkippingARung() {
        var ladder=new ArrayList<MapPlan.Change>();
        for(int y=64;y<69;y++)ladder.add(new MapPlan.Change(250,y,176,LADDER_EAST));
        nav.changes("ladder",ladder);
        assertTrue(nav.canProject("infantry",250.5,64.7,176.5));
        assertFalse(nav.canProject("ravager",250.5,64.7,176.5));
        assertFalse(nav.canProject("infantry",251.5,64.7,176.5));
        var up=nav.step(19,250.5,64.7,176.5,250.5,69,176.5,.17,"infantry");
        assertEquals(64.87,up.y(),1e-6);
        var down=nav.step(20,250.5,68.3,176.5,250.5,64,176.5,.17,"infantry");
        assertEquals(68.13,down.y(),1e-6);
        reach(nav,up,250.5,69,176.5);
        reach(nav,down,250.5,64,176.5);
    }

    @Test void afterACollapseAStationaryFighterLandsOnTheNextDeckOnly() {
        var army=new Army();
        var f=army.lead(army.form("a",List.of("infantry"),250.5,176.5));
        f.x=250.5; f.y=73; f.z=176.5;
        army.bind(nav);
        var lower=new MapPlan.Change(250,68,176,SPRUCE_PLANKS);
        var upper=new MapPlan.Change(250,72,176,SPRUCE_PLANKS);
        nav.changes("tower",List.of(lower,upper));
        nav.settle(f);
        assertEquals(73,f.y);
        nav.changes("tower",List.of(lower));
        f.local=true;
        nav.settle(f);
        assertEquals(73,f.y);
        f.local=false;
        for(int y=72;y>=69;y--) {
            nav.settle(f);
            assertEquals(y,f.y);
        }
        nav.settle(f);
        assertEquals(69,f.y);
        assertTrue(nav.canProject(f.role,f.x,f.y,f.z));
        assertFalse(nav.visible(f.x,f.y+1.5,f.z,f.x,65.5,f.z));
    }

    @Test void movementStraightUpALadderDoesNotTriggerAHalt() {
        var army=new Army();
        var f=army.lead(army.form("a",List.of("infantry"),250.5,176.5));
        f.targetX=f.x=250.5; f.targetZ=f.z=176.5; f.targetY=77;
        army.bind(nav);
        for(int tick=0;tick<100;tick++) {
            f.y=64+tick*.1;
            nav.observe(f);
            assertEquals("",nav.haltKey(f));
        }
    }

    @Test void siegeRayTraversesOpenSkyBeforeStrikingTheUpperDeck() {
        nav.changes("deck",List.of(new MapPlan.Change(250,72,176,SPRUCE_PLANKS)));
        assertNull(nav.hit(250.5,130,176.5,250.5,105,176.5));
        var impact=nav.hit(250.5,130,176.5,250.5,60,176.5);
        assertNotNull(impact);
        assertEquals(73,impact.y(),1e-6);
        assertEquals(57./70,impact.fraction(),1e-6);
    }

    @Test void aFlatEdgeStillChecksBothAdjacentColumnsAndTheWholeVehicle() {
        assertTrue(nav.clear(250.5,64,175.5,251.5,64,176.5,.3,2));
        nav.changes("corner",List.of(new MapPlan.Change(251,65,175,STONE_BRICKS)));
        assertFalse(nav.clear(250.5,64,175.5,251.5,64,176.5,.3,2));
        nav.changes("corner",List.of(new MapPlan.Change(251,66,176,STONE_BRICKS)));
        assertTrue(nav.clear(250.5,64,175.5,250.5,64,176.5,.3,2));
        assertFalse(nav.clear(250.5,64,175.5,250.5,64,176.5,.975,3));
    }
}
