package ru.lastbahmut.siege;

import com.google.gson.Gson;
import java.util.List;
import org.junit.jupiter.api.Test;
import ru.lastbahmut.campaign.Campaign;
import ru.lastbahmut.engineering.Blueprint;
import ru.lastbahmut.maps.BattleMap;
import ru.lastbahmut.maps.MapPlan;
import ru.lastbahmut.siege.BattleDamage.Cell;
import ru.lastbahmut.siege.BattleDamage.Surface;
import static org.junit.jupiter.api.Assertions.*;

class BattleDamageTest {
    private final BattleMap map=BattleMap.load("blitz");
    private final BattleDamage damage=new BattleDamage();

    @Test void garrisonNeedsFortyFiveClearSecondsAndCannotDisplaceAnEngineer() {
        var cells=List.of(new Cell(256,64,84,Surface.COBBLESTONE));
        assertTrue(damage.mark(257,84,true,cells));
        int[] paid={0};
        Runnable charge=()->paid[0]++;
        for(int t=0;t<900;t+=20)assertFalse(damage.mend(1,t,true,charge));
        assertFalse(damage.mend(1,900,false,charge));
        for(int t=920;t<1820;t+=20)assertFalse(damage.mend(1,t,true,charge));
        var order=damage.assign(1,"engineer",1820,false);
        assertFalse(damage.mend(1,1820,true,charge));
        damage.validate(map,1820);
        damage.interrupt(order);
        for(int t=1840;t<2740;t+=20) {
            assertFalse(damage.mend(1,t,true,charge));
            assertFalse(damage.mend(1,t,true,charge));
        }
        assertEquals(0,paid[0]);
        assertTrue(damage.mend(1,2740,true,charge));
        assertFalse(damage.mend(1,2740,true,charge));
        assertEquals(1,paid[0]);
        damage.validate(map,2740);
    }

    @Test void allThreeCampaignMapsLeaveTheEnemyGunAndCrewSpaceClear() {
        for (String id : List.of("blitz","normal","long")) {
            var m=BattleMap.load(id);
            var pos=Campaign.start(id,1,6,365).enemyBattery();
            var gun=new Blueprint(Blueprint.Kind.GUN,pos.x(),pos.z(),0,-1);
            var fills=new MapPlan(m).fills();
            for (int x=gun.minX(); x<=gun.maxX(); x++) for (int z=gun.minZ(); z<=gun.maxZ(); z++) {
                for (int y=64;y<=65;y++) {
                    var actual=MapPlan.Tile.AIR;
                    for (var f : fills) if (f.x()<=x && x<f.x()+f.dx() && f.y()<=y && y<f.y()+f.dy()
                            && f.z()<=z && z<f.z()+f.dz()) actual=f.tile();
                    assertEquals(MapPlan.Tile.AIR,actual,id+" "+x+" "+y+" "+z);
                }
            }
        }
    }

    @Test void distinguishesRoadRiverFortressAndProtectedFoundationsOnAllMaps() {
        for (String id : List.of("blitz","normal","long")) {
            var m=BattleMap.load(id);
            int center=m.spawn(true).x(),start=m.spawn(true).z();
            assertTrue(BattleDamage.road(m,center,start+105));
            assertTrue(BattleDamage.road(m,m.point("westA").x()+50,m.flags().getFirst().z()));
            assertFalse(BattleDamage.road(m,center-29,start+65));
            assertFalse(BattleDamage.road(m,0,100));
            assertFalse(BattleDamage.road(m,center,m.point("bridge").z()));
            assertTrue(BattleDamage.bridge(m,center+.5,64,m.point("bridge").z()+.5));
            assertFalse(BattleDamage.bridge(m,center+.5,74,m.point("bridge").z()+.5));
            assertNotNull(BattleDamage.gate(m,center+.5,69,start+34.5));
            assertNotNull(BattleDamage.gate(m,center+8,64,m.spawn(false).z()-34));
            assertNull(BattleDamage.gate(m,center+30,64,start+34));
            for (var p : m.flags()) assertFalse(BattleDamage.road(m,p.x(),p.z()));
            for (boolean side : List.of(true,false))
                for (var p : m.magnets(side)) assertFalse(BattleDamage.road(m,p.x(),p.z()));
        }
    }

    @Test void repairingWaitsTenSecondsAndIsExclusiveAndResumable() {
        var cells=List.of(new Cell(250,63,160,Surface.ROAD));
        assertTrue(damage.mark(250,160,false,cells));
        assertFalse(damage.mark(250,160,false,cells));
        assertTrue(damage.crater(250.5,160.5));
        assertFalse(damage.crater(258,160));
        damage.assign(1,"a",40,false);
        assertThrows(IllegalArgumentException.class,() -> damage.assign(1,"b",40,false));
        var job=damage.repairs().getFirst();
        assertFalse(damage.finish(job,239));
        var gson=new Gson();
        var restored=gson.fromJson(gson.toJson(damage),BattleDamage.class);
        restored.validate(map,239);
        assertTrue(restored.finish(job,240));
        assertFalse(restored.finish(job,240));
        assertFalse(restored.crater(250.5,160.5));
    }

    @Test void dutyCrewRepairsOnlyRoadsAndStaysBusyForThirtySeconds() {
        assertTrue(damage.mark(257,84,true,List.of(new Cell(256,64,84,Surface.COBBLESTONE))));
        assertThrows(IllegalArgumentException.class,()->damage.assign(1,"knight",10,true));
        assertTrue(damage.mark(250,160,false,List.of(new Cell(250,63,160,Surface.ROAD))));
        damage.assign(2,"knight",10,true);
        assertThrows(IllegalArgumentException.class,()->damage.assign(2,"scout",10,true));
        assertEquals(1,damage.repairHands());
        var gson=new Gson();
        var restored=gson.fromJson(gson.toJson(damage),BattleDamage.class);
        restored.validate(map,20);
        var job=restored.repairs().getFirst();
        assertFalse(restored.finish(job,609));
        assertTrue(restored.finish(job,610));
        assertEquals(0,restored.repairHands());
        damage.interrupt(job);
        assertEquals(0,damage.repairHands());
        assertTrue(damage.crater(250.5,160.5));
    }

    @Test void paidSettlementRepairWaitsForClearCellsAndManualWorkHasPriority() {
        assertTrue(damage.mark(257,84,true,List.of(new Cell(256,64,84,Surface.COBBLESTONE))));
        assertFalse(damage.restoreGate(1,false));
        var order=damage.assign(1,"engineer",10,false);
        assertFalse(damage.restoreGate(1,true));
        damage.interrupt(order);
        var gson=new Gson();
        var restored=gson.fromJson(gson.toJson(damage),BattleDamage.class);
        restored.validate(map,10);
        assertTrue(restored.restoreGate(1,true));
        assertFalse(restored.restoreGate(1,true));
        assertTrue(restored.damage().isEmpty());
    }

    @Test void gatesAndCraterEditsCannotWriteToUnrelatedBlocks() {
        assertTrue(damage.mark(257,84,true,List.of(new Cell(256,64,84,Surface.COBBLESTONE))));
        damage.validate(map,0);
        assertFalse(damage.crater(257,84));
        var magnet=map.magnets(true).getFirst();
        assertTrue(damage.mark(250,175,false,List.of(new Cell(magnet.x(),64,magnet.z(),Surface.ROAD))));
        assertThrows(IllegalArgumentException.class,() -> damage.validate(map,10));
    }

    @Test void smokeExpiresOnGameTimeAndHighImpactsDoNotBlindTheGround() {
        damage.obscure(250,64,400,55);
        damage.obscure(100,82,400,55);
        assertTrue(damage.smoke(258,400));
        assertFalse(damage.smoke(259,400));
        assertFalse(damage.smoke(100,400));
        damage.expire(354);
        assertTrue(damage.smoke(250,400));
        damage.expire(355);
        assertFalse(damage.smoke(250,400));
    }

    @Test void concreteCracksRoofFallsAndFinalBreachKeepsEntranceAndPortsOpen() {
        var m=BattleMap.load("long");
        for (String id : FixedFort.IDS) {
            var center=m.point(id);
            assertEquals(id,FixedFort.nearest(m,center.x(),center.z()));
            assertTrue(FixedFort.changes(m,id,1000,751).isEmpty());
            var cracks=FixedFort.changes(m,id,751,750);
            assertTrue(cracks.size()>50);
            assertTrue(cracks.stream().allMatch(c -> c.tile()==FixedFort.Tile.CRACKED));
            assertTrue(FixedFort.changes(m,id,501,500).stream().allMatch(c -> c.y()>=67 && c.tile()==FixedFort.Tile.AIR));
            var breach=FixedFort.changes(m,id,251,250);
            assertTrue(breach.size()>=6);
            assertTrue(breach.stream().allMatch(c -> c.tile()==FixedFort.Tile.AIR));
            var rubble=FixedFort.changes(m,id,250,0);
            assertTrue(rubble.stream().anyMatch(c -> c.tile()==FixedFort.Tile.RUBBLE));
            var rebuilt=FixedFort.changes(m,id,0,1000);
            assertFalse(rebuilt.stream().anyMatch(c -> c.y()<67 && Math.abs(c.x()-center.x())<=1));
            assertFalse(rebuilt.stream().anyMatch(c -> c.y()==65 && Math.abs(c.x()-center.x())==6
                    && Math.abs(c.z()-center.z())<=2));
            assertTrue(rebuilt.stream().noneMatch(c -> c.tile()==FixedFort.Tile.AIR));
        }
    }
}
