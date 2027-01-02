package ru.lastbahmut.strategy;

import static org.junit.jupiter.api.Assertions.*;

import com.google.gson.Gson;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import ru.lastbahmut.campaign.Campaign;
import ru.lastbahmut.campaign.Winter;
import ru.lastbahmut.economy.Convoys;
import ru.lastbahmut.front.Front;
import ru.lastbahmut.maps.BattleMap;
import ru.lastbahmut.military.Army;

class CrossingTest {
    private final BattleMap map=BattleMap.load("blitz");
    private final BattleMap.Point b=map.point("bridge");
    private final Front front=new Front(true,b.z());
    private final Army army=new Army();
    private final Convoys stores=new Convoys(6);
    private final Army.Squad squad=army.form(Army.ENEMY,3,b.x(),b.z()+map.riverRadius()+2,true);
    private final AtomicInteger builds=new AtomicInteger();
    private Crossing crossing=new Crossing();
    private int tick;

    CrossingTest() {
        for(var flag:map.flags())front.addFlag(flag.x(),flag.z(),Front.MOB);
        front.bridge(false);
        crossing.connect(()->builds.incrementAndGet()==1);
        assertEquals(squad.id,crossing.dispatch(List.of(squad),army,front,map,stores,0));
    }

    private boolean step() { return crossing.advance(army,List.of(),front,map,stores,++tick); }

    @Test void pausesForDefendersAndOccupiedDeckAndReloadsWithoutChargingTwice() {
        var player=new Campaign.Player("a",b.x(),b.z(),true);
        assertFalse(crossing.advance(army,List.of(player),front,map,stores,++tick));
        var defenders=army.form("a",1,b.x(),b.z(),true);
        assertFalse(step());
        army.kill(defenders.leader,tick,t->{});
        for(int i=0;i<300;i++)assertFalse(step());
        var gson=new Gson();
        crossing=gson.fromJson(gson.toJson(crossing),Crossing.class);
        crossing.validate(tick);
        crossing.connect(()->false);
        for(int i=0;i<300;i++)assertFalse(step());
        assertTrue(stores.bridgeKitsReady());
        crossing.connect(()->builds.incrementAndGet()==1);
        assertTrue(step());
        assertFalse(step());
        assertFalse(stores.bridgeKitsReady());
        assertEquals(1,builds.get());
    }

    @Test void humanOrderAndLostCrewCancelWork() {
        for(int i=0;i<599;i++)assertFalse(step());
        crossing.connect(null);
        assertEquals(0,crossing.dispatch(List.of(squad),army,front,map,stores,tick));
        crossing.connect(()->builds.incrementAndGet()==1);
        assertEquals(squad.id,crossing.dispatch(List.of(squad),army,front,map,stores,tick));
        assertFalse(step());
        army.kill(squad.leader,tick,t->{});
        for(int i=0;i<600;i++)assertFalse(step());
        assertTrue(stores.bridgeKitsReady());
        assertEquals(0,builds.get());
    }

    @Test void noRestorationWhenStoreCutOffOrBankLost() {
        for(int i=0;i<599;i++)assertFalse(step());
        stores.receiving(false);
        assertFalse(step());
        assertEquals(0,crossing.dispatch(List.of(squad),army,front,map,stores,tick));
        stores.receiving(true);
        var lost=new Front(true,b.z());
        for(var flag:map.flags())lost.addFlag(flag.x(),flag.z(),Front.HUMAN);
        lost.bridge(false);
        assertEquals(0,crossing.dispatch(List.of(squad),army,lost,map,stores,tick));
        assertTrue(stores.bridgeKitsReady());
        assertEquals(0,builds.get());
    }

    @Test void campaignActuallyMarchesToBankAndOpensOnce() {
        for(var mode:List.of("blitz","normal","long"))march(mode);
    }

    @Test void aForcedBlizzardReducesTheRangeOfTheRepairWatch() {
        var winter = BattleMap.load("long");
        var bridge = winter.point("bridge");
        var line = new Front(true,winter);
        for (var flag : winter.flags()) line.addFlag(flag.x(),flag.z(),Front.MOB);
        line.bridge(false);
        var troops = new Army();
        var team = troops.form(Army.ENEMY,3,bridge.x(),bridge.z()+winter.riverRadius()+2,true);
        var supply = new Convoys(6);
        var work = new Crossing();
        work.connect(()->true);
        assertEquals(team.id,work.dispatch(List.of(team),troops,line,winter,supply,0));
        var player = new Campaign.Player("a",bridge.x()+16,bridge.z(),true);
        var clear = Winter.at(6600,Winter.Mode.CLEAR);
        var storm = Winter.at(2200,Winter.Mode.BLIZZARD);
        assertFalse(work.advance(troops,List.of(player),line,winter,supply,1,clear));
        for (int tick=2;tick<=Crossing.DURATION;tick++)
            assertFalse(work.advance(troops,List.of(player),line,winter,supply,tick,storm));
        assertTrue(work.advance(troops,List.of(player),line,winter,supply,Crossing.DURATION+1,storm));
        assertFalse(supply.bridgeKitsReady());
    }

    private void march(String mode) {
        builds.set(0);
        var c=Campaign.start(mode,1,6,42);
        assertTrue(c.skipPreparation());
        c.bridge(false);
        c.bridgeWork(()->builds.incrementAndGet()==1);
        var online=List.of(new Campaign.Player("a",250,50,true));
        for(int i=0;i<8500 && !c.bridgeOpen();i++) {
            c.tick(online,List.of());
            if(i==1000) {
                c=Campaign.load(c.save());
                c.bridgeWork(()->builds.incrementAndGet()==1);
            }
        }
        assertTrue(c.bridgeOpen(),mode + " " + c.enemyLogistics());
        assertEquals(1,builds.get());
    }
}
