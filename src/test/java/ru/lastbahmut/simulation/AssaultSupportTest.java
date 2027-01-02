package ru.lastbahmut.simulation;

import static org.junit.jupiter.api.Assertions.*;

import com.google.gson.Gson;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import ru.lastbahmut.engineering.Blueprint;
import ru.lastbahmut.maps.BattleMap;
import ru.lastbahmut.military.Army;
import ru.lastbahmut.military.BreachRequest;
import ru.lastbahmut.siege.FireControl;

class AssaultSupportTest {
    private final BattleMap map=BattleMap.load("blitz");
    private final March march=new March(map);
    private final Army army=new Army();
    private final Army.Squad squad=army.form(Army.ENEMY,1,252.5,409.5,true);
    private final Army.Fighter lead=army.lead(squad);
    private final Blueprint wall=new Blueprint(Blueprint.Kind.WALL,250,400,0,1);
    private final List<Blueprint> plans=new ArrayList<>();
    private int now;

    AssaultSupportTest() {
        squad.issue("assault",252.5,386.5,lead);
        for(int i=-35;i<=35;i++)plans.add(new Blueprint(Blueprint.Kind.WALL,250+7*i,400,0,1));
        march.navigation().works(plans);
    }
    private void run(int ticks) {
        while(ticks-->0) {
            now++;
            march.move(army,true,false);
            if(now%20==0)march.support.update(army,now,t->{});
        }
    }

    @Test void takesAvailableBypassInsteadOfUsingACarriedCharge() {
        march.navigation().works(List.of(wall));
        run(300);
        assertTrue(lead.z<400);
        assertEquals(0,squad.obstruction.x);
    }

    @Test void walksSapperFromAnotherSquadAndReleasesOriginalOrdersAfterRealHit() {
        var helpers=army.form(Army.ENEMY,List.of("sapper"),252.5,410.5);
        var sapper=army.lead(helpers);
        helpers.issue("assault",252.5,410.5,sapper);
        run(180);
        assertEquals(sapper.id,squad.obstruction.helper);
        var resumed=new March(map);
        resumed.support.restore(army,now);
        resumed.support.direct(sapper,helpers);
        assertEquals(squad.obstruction.approachX,sapper.targetX);
        assertEquals(squad.obstruction.approachZ,sapper.targetZ);
        assertFalse(march.support.strike(army,sapper,(x,z)->true));
        run(80);
        assertFalse(march.support.strike(army,sapper,(x,z)->false));
        var hits=new AtomicInteger();
        assertTrue(march.support.strike(army,sapper,(x,z)->{
            assertEquals(400,z);
            assertTrue(wall.covers(x,z));
            hits.incrementAndGet();
            plans.remove(wall);
            march.navigation().works(plans);
            return true;
        }));
        assertEquals(1,hits.get());
        assertEquals(410.5,helpers.z);
        army.kill(sapper.id,now,t->{});
        run(200);
        assertTrue(lead.z<400);
        assertEquals(386.5,squad.z);
    }

    @Test void delayedSingleReportExpiresAndAnOrderChangeWithdrawsTheRequest() {
        run(200);
        var r=squad.obstruction;
        assertEquals(400,r.z);
        r.send(now,120);
        r.send(now+1,20);
        assertEquals(1,r.calls);
        var gson=new Gson();
        squad.obstruction=r=gson.fromJson(gson.toJson(r),BreachRequest.class);
        r.validate(map.width(),map.length(),now);
        assertTrue(march.support.targets(army,now+119).isEmpty());
        var reports=march.support.targets(army,now+120);
        assertEquals(1,reports.size());
        var gun=new Blueprint(Blueprint.Kind.GUN,250,510,0,-1);
        assertNotNull(FireControl.target(gun,reports,now+120,-1));
        assertNull(FireControl.target(gun,reports,now+120,now));
        assertTrue(march.support.targets(army,now+720).isEmpty());
        squad.issue("retreat",250,510,lead);
        assertTrue(march.support.targets(army,now+120).isEmpty());
    }

    @Test void smokeAndTheFirstOpaqueFacePreventReportsOfADistantWall() {
        march.terrain(null,(x,z)->z>402 && z<406);
        lead.z=406;
        lead.targetX=lead.x;lead.targetZ=390;
        for(int i=20;i<=160;i+=20)march.support.update(army,i,t->{});
        assertEquals(0,squad.obstruction.x);
        march.terrain(null,null);
        for(int i=180;i<=300;i+=20)march.support.update(army,i,t->{});
        assertEquals(400,squad.obstruction.z);
    }
}
