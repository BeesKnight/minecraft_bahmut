package ru.lastbahmut.front;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class FrontTest {
    @Test void theTowerStairsNeitherCaptureNorContestButTheRoomCountsForAllThreeSimultaneousAttacks() {
        var front=setup(true);
        var tower=front.magnets().get(5);
        for(int tick=1;tick<=600;tick++) {
            front.present(tower.x+3.5,tower.z-1.5,true,true);
            front.advance(tick,s->{});
        }
        assertEquals(0,tower.progress());
        for(int tick=601;tick<=1200;tick++) {
            front.present(tower.x+3.5,tower.z-1.5,false,false);
            for(var p:front.magnets())if(p.owner()==Front.MOB)front.present(p.x+.5,p.z+1.5,true,true);
            front.advance(tick,s->{});
            if(tick<1200)assertEquals(Front.NEUTRAL,front.winner());
        }
        assertEquals(3,front.lost(Front.MOB));
        assertEquals(Front.HUMAN,front.winner());
    }


    @Test void onlyAnAccessibleRoomCountsAndOnlyAnInsideDefenderCanContest() {
        var front=new Front(true,330);
        front.addMagnet(false,0,200,500);
        var point=front.magnets().getFirst();
        front.access((target,x,z,actor,unit)->Front.room(switch(actor) {
            case "roof" -> 70;
            case "basement" -> 60;
            default -> 64;
        }, !"wall".equals(actor)));
        for(int tick=1;tick<=700;tick++) {
            for(var id:java.util.List.of("roof","basement","wall"))
                front.present(202,500,true,true,id,0);
            front.present(200,504,true,true,"steps",0);
            front.advance(tick,s->{});
        }
        assertEquals(0,point.progress());
        for(int tick=701;tick<=1301;tick++) {
            front.present(202,500,true,true,"attacker",0);
            front.present(202,502,false,false,tick<=702?"defender":"roof",0);
            front.advance(tick,s->{});
        }
        assertEquals(599,point.progress());
        front.advance(1302,s->{}); // disconnected attacker
        assertFalse(point.disabled());
        front.present(201,500,true,true,"attacker",0);
        front.advance(1303,s->{});
        assertTrue(point.disabled());
    }

    private final List<String> events = new ArrayList<>();
    private long tick;

    private Front setup(boolean humanPriority) {
        Front f = new Front(humanPriority,200);
        for (int i = 0; i < 9; i++) f.addFlag(80+160*(i%3),100+200*(i/3), i<3 || i==4 ? 1 : 0);
        for (int i = 0; i < 3; i++) {
            f.addMagnet(true,i,220+20*i,30);
            f.addMagnet(false,i,220+20*i,570);
        }
        f.supply();
        return f;
    }

    @Test void aRoadClosureSurvivesASeparateBridgeRepairAndLeavesTheOtherFlankSupplied() {
        var map = ru.lastbahmut.maps.BattleMap.load("long");
        var front = new Front(true,map);
        for (var point : map.flags()) front.addFlag(point.x(),point.z(),Front.HUMAN);
        front.supply();
        var bridge = front.links().stream().filter(Front.Link::bridge).findFirst().orElseThrow();
        assertTrue(front.supplyLink(bridge.first(),bridge.second(),false));
        assertFalse(front.supplyLink(bridge.second(),bridge.first(),false));
        assertTrue(front.flag(bridge.second()).supplied());
        front.bridge(false);
        assertTrue(front.flag(bridge.second()).supplied());
        var ford = front.links().stream().filter(l -> !l.bridge() && l.first() / 3 == bridge.first() / 3
                && l.second() / 3 == bridge.second() / 3).findFirst().orElseThrow();
        assertTrue(front.supplyLink(ford.first(),ford.second(),false));
        assertFalse(front.flag(bridge.second()).supplied());
        assertEquals(Front.HUMAN,front.flag(bridge.second()).owner());
        front.bridge(true);
        assertTrue(front.flag(bridge.second()).supplied());
        assertFalse(front.links().stream().filter(l -> l.first()==bridge.first() && l.second()==bridge.second())
                .findFirst().orElseThrow().open());
        assertTrue(front.supplyLink(bridge.first(),bridge.second(),true));
        assertFalse(front.supplyLink(bridge.first(),bridge.second(),true));
        assertFalse(front.supplyLink(0,front.flags().size()-1,false));
    }

    @Test void anUnseenBasementCannotContestAndAGenuineDisputeSurvivesReload() {
        var front = setup(true);
        var flag = front.flag(4);
        front.flagAccess((point,x,z,actor,unit) -> !"basement".equals(actor));
        front.present(flag.x,flag.z,true,true,"guard",0);
        front.present(flag.x,flag.z,false,true,"basement",0);
        front.advance(1,events::add);
        assertFalse(flag.disputed());
        assertTrue(flag.ready(1));
        front.present(flag.x,flag.z,true,true,"guard",0);
        front.present(flag.x,flag.z,false,true,"attacker",0);
        front.advance(2,events::add);
        assertTrue(flag.disputed());
        assertFalse(flag.ready(2));
        var json = new com.google.gson.Gson();
        var restored = json.fromJson(json.toJson(front),Front.class);
        restored.validate(setup(true),2);
        assertTrue(restored.flag(4).disputed());
        assertFalse(restored.flag(4).ready(2));
        restored.present(flag.x,flag.z,true,true);
        restored.advance(3,events::add);
        assertTrue(restored.flag(4).ready(3));
    }

    @Test void simultaneousFightingOnTwoFlanksSharesNeitherProgressNorOpponents() {
        var front = setup(true);
        var west = front.flag(3);
        var east = front.flag(5);
        for (int time=1; time<=Front.PLANT+Front.FLAG; time++) {
            front.present(west.x,west.z,true,true);
            front.present(east.x,east.z,true,true);
            front.present(east.x,east.z,false,true);
            front.advance(time,events::add);
        }
        assertEquals(Front.HUMAN,west.owner());
        assertEquals(Front.NEUTRAL,east.owner());
        assertTrue(east.disputed());
        assertEquals(0,east.progress());
        assertEquals(1,front.gains(true));
        assertEquals(Front.NEUTRAL,front.winner());
    }

    @Test void controlSurvivesIsolationAndRequiresAPlantAndAFullMinute() {
        var f = setup(false);
        assertTrue(f.flag(4).supplied());
        f.bridge(false);
        assertFalse(f.flag(4).supplied());
        assertEquals(1,f.flag(4).owner());
        f.bridge(true);
        assertTrue(f.flag(4).supplied());
        for (int i = 0; i < 1300; i++) {
            assertEquals(1, f.flag(4).owner());
            f.present(240,300,false,true);
            f.advance(++tick,events::add);
        }
        assertEquals(-1,f.flag(4).owner());
    }

    @Test void bodyCountDoesNotAccelerateAndContestationPauses() {
        var f = setup(false);
        for (int i=0; i<800; i++) {
            f.present(220,570,true,true);
            f.present(220,570,true,true);
            if (i>=400 && i<600) f.present(220,570,false,false);
            assertEquals(0,f.lost(-1));
            f.advance(++tick,events::add);
        }
        assertEquals(1,f.lost(-1));
    }

    @Test void contestedLastSecondDoesNotWriteARecordEveryTick() {
        var f=setup(false);
        int writes=0;
        for(int i=0;i<800;i++) {
            f.present(220,570,true,true);
            if(i>=580)f.present(220,570,false,true);
            f.advance(++tick,events::add);
            if(f.decisiveTick())writes++;
        }
        assertEquals(1,writes);
        assertEquals(0,f.lost(-1));
    }

    @Test void earlierStartWinsAndEqualStartUsesSeedPriority() {
        for (boolean priority : List.of(true,false)) for (boolean earlier : List.of(true,false)) {
            var f = setup(priority);
            if (earlier) {
                f.present(260,570,true,true);
                f.advance(++tick,events::add);
            }
            for (int i=0; i<600; i++) {
                for (int x : List.of(220,240,260)) {
                    f.present(x,570,true,true);
                    f.present(x,30,false,true);
                }
                if (earlier && i==0) f.present(260,570,false,true);
                f.advance(++tick,events::add);
            }
            assertEquals(3,f.lost(1));
            assertEquals(3,f.lost(-1));
            assertEquals(earlier || priority ? 1 : -1, f.winner());
        }
    }

    @Test void unattendedFlagDecaysAfterGrace() {
        var f = setup(false);
        for (int i=0; i<180; i++) { f.present(80,300,true,true); f.advance(++tick,events::add); }
        assertEquals(80,f.flag(3).progress());
        for (int i=0; i<99; i++) f.advance(++tick,events::add);
        assertEquals(80,f.flag(3).progress());
        f.advance(++tick,events::add);
        assertEquals(78,f.flag(3).progress());
        for (int i=0; i<50; i++) f.advance(++tick,events::add);
        assertFalse(f.flag(3).contested());
    }
}
