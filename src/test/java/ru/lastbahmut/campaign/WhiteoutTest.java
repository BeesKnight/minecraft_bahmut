package ru.lastbahmut.campaign;

import com.google.gson.JsonParser;
import java.util.List;
import org.junit.jupiter.api.Test;
import ru.lastbahmut.maps.BattleMap;
import ru.lastbahmut.maps.Grid;
import ru.lastbahmut.military.Army;
import ru.lastbahmut.simulation.March;
import ru.lastbahmut.strategy.General;

import static org.junit.jupiter.api.Assertions.*;

class WhiteoutTest {
    private static final int CLEAR=2200, STORM=6600;
    private static final BattleMap MAP=BattleMap.load("long");

    @Test void bothArmiesLoseDistantTargetsAndKeepTheirAmmunition() {
        var terrain=new March(MAP);
        var army=new Army();
        var a=army.lead(army.form("a",List.of("archer"),502,302));
        var b=army.lead(army.form(Army.ENEMY,List.of("pillager"),502,322));
        terrain.weather(CLEAR);
        March.combat(army,CLEAR,false,s->{},terrain);
        assertEquals(23,a.arrows);
        assertEquals(23,b.arrows);
        double after=a.health;
        terrain.weather(STORM);
        assertFalse(terrain.visible(a.x,a.z,b.x,b.z));
        March.combat(army,STORM,false,s->{},terrain);
        assertEquals(23,a.arrows);
        assertEquals(23,b.arrows);
        assertEquals(after,a.health);
        b.z=a.z+11;
        March.combat(army,STORM+20,false,s->{},terrain);
        assertEquals(22,a.arrows);
        assertEquals(22,b.arrows);
        terrain.terrain(null,(x,z)->true);
        March.combat(army,STORM+40,false,s->{},terrain);
        assertEquals(22,a.arrows);
    }

    @Test void concealedPlayerDoesNotRefreshEnemyCoordinates() {
        var army=new Army();
        var staff=new General(0);
        var terrain=new March(MAP);
        staff.conditions(terrain,true,true);
        var patrol=army.form(Army.ENEMY,List.of("infantry"),502,4800);
        var old=List.of(new General.Scout(500,4780));
        var hidden=List.of(new General.Scout(500,4777));
        terrain.weather(CLEAR);
        staff.observe(army,old,MAP,CLEAR,true,s->{});
        staff.observe(army,List.of(),MAP,CLEAR+300,true,s->{});
        assertEquals(4780,staff.reports(CLEAR+300).getFirst().z());
        terrain.weather(STORM);
        staff.observe(army,hidden,MAP,STORM,true,s->{});
        staff.observe(army,List.of(),MAP,STORM+300,true,s->{});
        assertTrue(staff.reports(STORM+300).isEmpty());
        var near=List.of(new General.Scout(500,4792));
        staff.observe(army,near,MAP,STORM+320,true,s->{});
        staff.observe(army,hidden,MAP,STORM+340,true,s->{});
        staff.observe(army,List.of(),MAP,STORM+550,true,s->{});
        assertEquals(4792,staff.reports(STORM+550).getFirst().z());
        assertEquals(1,patrol.members.size());
    }

    @Test void weatherIsAuthoritativeAfterLoadingAndDoesNotAffectOtherMaps() {
        var snapshot=JsonParser.parseString(Campaign.start("long",1,1,1).save()).getAsJsonObject();
        snapshot.addProperty("time",STORM);
        var c=Campaign.load(snapshot.toString());
        assertEquals(12,c.sightRange(96));
        assertEquals(12,c.sightRange(24));
        assertTrue(c.visible(500,302,500,314));
        assertFalse(c.visible(500,302,500,315));
        c.pause(true);
        c.tick(List.of(new Campaign.Player("a",500,302,true)),List.of());
        assertEquals(STORM,c.ticks());
        assertEquals(12,Campaign.load(c.save()).sightRange(32));
        for(var mode:List.of("normal","blitz")) {
            var field=new March(BattleMap.load(mode));
            field.weather(STORM);
            assertEquals(96,field.sight(96));
            assertEquals(24,field.sight(24));
        }
        assertEquals(32,Winter.at(CLEAR).sight(32));
        assertTrue(Winter.at(0).sight(32)<32 && Winter.at(0).sight(32)>12);
        assertTrue(Winter.at(6400).sight(32)<Winter.at(6100).sight(32));
    }

    @Test void entireGridAndBridgeLineSurviveReload() {
        var c=Campaign.start("long",1,1,1);
        assertEquals(1000,MAP.width());
        assertEquals(5000,MAP.length());
        assertEquals(29,Grid.slot(999,4999,MAP));
        for(int i=0;i<30;i++) {
            var f=MAP.flags().get(i);
            assertEquals(i,Grid.slot(f.x(),f.z(),MAP));
            assertEquals(i<3,c.friendlyAt(f.x(),f.z()));
        }
        assertTrue(c.friendlyAt(999,499));
        assertFalse(c.friendlyAt(500,500));
        assertFalse(c.friendlyAt(1000,499));
        c.bridge(false);
        c=Campaign.load(c.save());
        assertFalse(c.bridgeOpen());
        assertEquals(12,c.objectives().stream().filter(o->!o.magnet() && o.z()>3000 && o.supplied()).count());
        assertTrue(c.friendlyAt(0,499));
        assertFalse(c.friendlyAt(508,750));
    }

    @Test void firstEnemyColumnDeploysBehindTheFrontWithoutAppearingBesideAPlayer() {
        for(boolean observed:List.of(false,true)) {
            // A solo force has only two uncommitted kits after paying for its opening patrols.
            var c=Campaign.start("long",1,2,7);
            var patrols=c.units().stream().map(Campaign.Unit::id).toList();
            assertTrue(c.skipPreparation());
            int reserve=c.enemyReserve();
            var observer=new Campaign.Player("a",500,observed?1252:100,true);
            c.tick(List.of(observer),List.of());
            var mobile=c.units().stream().filter(u->!u.human() && !patrols.contains(u.id())).toList();
            assertEquals(5,mobile.size());
            assertEquals(reserve-mobile.size(),c.enemyReserve());
            for(var f:mobile) {
                assertTrue(Math.abs(f.z()-(observed?1752:1252))<=3);
                assertTrue(Math.hypot(f.x()-observer.x(),f.z()-observer.z())>=192);
            }
            c=Campaign.load(c.save());
            double start=mobile.getFirst().z();
            for(int i=0;i<100;i++)c.tick(List.of(observer),List.of());
            assertTrue(c.units().stream().anyMatch(f->f.id()==mobile.getFirst().id() && f.z()<start-5));
        }
    }
}
