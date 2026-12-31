package ru.lastbahmut.solo;

import static org.junit.jupiter.api.Assertions.*;

import com.google.gson.JsonParser;
import java.util.List;
import org.junit.jupiter.api.Test;
import ru.lastbahmut.campaign.Campaign;
import ru.lastbahmut.campaign.Campaign.Player;
import ru.lastbahmut.front.Front;
import ru.lastbahmut.maps.BattleMap;
import ru.lastbahmut.maps.BattleMap.Point;
import ru.lastbahmut.military.Army;

class SoloTest {
    private static final String HERO="soldier";
    private static List<Player> at(Point pos,boolean active) {
        return List.of(new Player(HERO,pos.x()+.5,pos.z()+.5,active));
    }

    @Test void onlyExplicitlyStartedSoloCampaignPaysForAnOrdinaryControllablePatrol() {
        var multi=Campaign.start("blitz",1,2,1);
        multi.solo(HERO);
        assertNull(multi.solo());
        for(var mode:List.of("blitz","normal","long")) {
            var c=Campaign.start(mode,1,1,1);
            var map=BattleMap.load(mode);
            int before=c.reserve(),kits=c.kits(),size=mode.equals("blitz")?3:6;
            assertNull(c.solo());
            c.solo(HERO);
            c.solo(HERO);
            assertEquals(before-size,c.reserve());
            assertEquals(kits-size,c.kits());
            long id=c.solo().escort();
            assertEquals(List.of(id),c.squads(HERO));
            assertEquals(size,c.units().stream().filter(u->u.squad()==id).count());
            c.order(HERO,id,"hold",map.spawn(true).x(),map.spawn(true).z());
            c.command(HERO,""+id,"add_SIGNAL_patrol",map.spawn(true).x(),map.spawn(true).z()+20);
            for(int i=0;i<120;i++)c.tick(at(map.spawn(true),true),List.of());
            c=Campaign.load(c.save());
            assertEquals("hold",c.assignments(HERO).getFirst().action());
            assertEquals(1,c.commands(HERO).get(id).queue().size());
            c.solo(null);
            assertNull(c.solo());
            assertEquals(List.of(id),c.squads(HERO));
        }
    }

    @Test void helpRequiresTheSameNearbyVisibleMedicAndUsesOneRealDressingEvenAcrossSave() {
        var c=Campaign.start("normal",1,1,21);
        var base=BattleMap.load("normal").spawn(true);
        var patient=at(base,false);
        c.solo(HERO);
        long id=c.solo().escort();
        assertEquals(3,c.commands(HERO).get(id).bandages());
        for(int i=0;i<40;i++) {
            c.tick(patient,List.of());
            assertFalse(c.soloAid(base.x(),base.z(),fighter->true));
        }
        assertTrue(c.solo().work()>0);
        c.tick(patient,List.of());
        assertFalse(c.soloAid(base.x(),base.z(),fighter->false));
        assertEquals(0,c.solo().work());
        for(int i=1;i<=Solo.TREATMENT;i++) {
            c.tick(patient,List.of());
            if(i==90)c=Campaign.load(c.save());
            assertEquals(i==Solo.TREATMENT,c.soloAid(base.x(),base.z(),fighter->true));
        }
        assertEquals(2,c.commands(HERO).get(id).bandages());
        assertEquals("follow",c.assignments(HERO).getFirst().action());
    }

    @Test void objectivesReactToRealCapturesWithoutARewardOnLoad() {
        var map=BattleMap.load("long");
        var c=Campaign.start("long",1,1,2);
        c.solo(HERO);
        c.tick(at(map.spawn(true),true),List.of());
        assertNotNull(c.solo().order());
        var first=c.solo().order();
        c.solo().skip(c.ticks());
        for(int i=0;i<10;i++)c.tick(at(map.spawn(true),true),List.of());
        assertNotEquals(first.caption(),c.solo().order().caption());
        assertTrue(c.skipPreparation());
        var flag=map.flags().get(4);
        for(int i=0;i<1320;i++)c.tick(at(flag,true),List.of());
        assertEquals("human",c.objectives().get(4).owner());
        assertEquals(1,c.solo().completed());
        int arrows=c.arrows();
        c=Campaign.load(c.save());
        for(int i=0;i<20;i++)c.tick(at(flag,true),List.of());
        assertEquals(1,c.solo().completed());
        assertEquals(arrows,c.arrows());
        var next=c.solo().order();
        assertTrue(flag.z()!=next.z() || flag.x()!=next.x());
    }

    @Test void checkpointNeedsConnectedSecureGroundBehindTheCasualty() {
        var rear=new Point(500,64,100);
        var map=BattleMap.load("long");
        var army=new Army();
        var front=new Front(true,map);
        for(var p:map.flags())front.addFlag(p.x(),p.z(),Front.HUMAN);
        front.supply();
        var flag=map.flags().get(22);
        var post=Relay.select(front,army,1000,flag.x(),flag.z()+160,rear,p->true);
        assertEquals(flag.z()-32,post.z());
        var blocked=Relay.select(front,army,1000,flag.x(),flag.z()+160,rear,p->false);
        assertEquals(rear,blocked);
        army.form(Army.ENEMY,1,flag.x(),flag.z(),true);
        var safer=Relay.select(front,army,1000,flag.x(),flag.z()+160,rear,p->true);
        assertTrue(Math.hypot(safer.x()-flag.x(),safer.z()-flag.z())>100);
        assertTrue(safer.z()<flag.z());
        assertEquals(rear,Relay.select(front,army,1000,500,130,rear,p->true));
        var isolated=new Front(true,map);
        for(var p:map.flags())isolated.addFlag(p.x(),p.z(),p.z()==flag.z()?Front.HUMAN:Front.MOB);
        isolated.supply();
        assertEquals(rear,Relay.select(isolated,army,1000,flag.x(),flag.z()+160,rear,p->true));
    }

    @Test void corruptSavedOrderCannotAssignMyEscortToTheEnemy() {
        var c=Campaign.start("normal",1,1,5);
        c.solo(HERO);
        var raw=JsonParser.parseString(c.save()).getAsJsonObject();
        raw.getAsJsonObject("solo").addProperty("escort",c.units().stream().filter(u->!u.human()).findFirst().orElseThrow().squad());
        assertThrows(IllegalArgumentException.class,()->Campaign.load(raw.toString()));
    }
}
