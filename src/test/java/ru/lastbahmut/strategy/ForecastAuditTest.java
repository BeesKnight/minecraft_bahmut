package ru.lastbahmut.strategy;

import java.util.Random;
import org.junit.jupiter.api.Test;
import ru.lastbahmut.campaign.Profile;
import ru.lastbahmut.front.Front;
import ru.lastbahmut.maps.BattleMap;
import ru.lastbahmut.military.Army;
import static org.junit.jupiter.api.Assertions.*;

/** Controlled openings, never a substitute for logs from complete multiplayer matches. */
class ForecastAuditTest {
    @Test void routeForecastUsesOnlyAvailableReportsAndPublicRoads() {
        // Different from the 41897 calibration sample. The general is queried only after the estimate.
        int[] counts=new int[2],hits=new int[2];
        var random=new Random(94031);
        var map=BattleMap.load("long");
        int trials=4800;
        for(int i=0;i<trials;i++) {
            var general=new General(0);
            var army=new Army();
            var front=new Front(true,map);
            int[] depth={1+random.nextInt(7),1+random.nextInt(7),1+random.nextInt(7)};
            int n=0;
            for(var p:map.flags()) {
                front.addFlag(p.x(),p.z(),n/3<=depth[n%3]?Front.HUMAN:Front.MOB);
                n++;
            }
            front.supply();
            if(random.nextInt(5)==0)front.bridge(false);
            int ranks=1+random.nextInt(3);
            int start=random.nextInt(3);
            var scout=new java.util.ArrayList<General.Witness>();
            for(int idx=0;idx<ranks;idx++) {
                int lane=(start+idx)%3;
                var post=front.flag(depth[lane]*3+lane);
                var friendly=army.form(Army.GUARD,4+random.nextInt(8),post.x,post.z-8,true);
                friendly.issue("hold",post.x,post.z-8,army.lead(friendly));
                var enemy=army.form(Army.ENEMY,4+random.nextInt(13),post.x,post.z+8,true);
                enemy.issue("hold",post.x,post.z+8,army.lead(enemy));
                scout.add(new General.Witness("observer"+idx,post.x,post.z));
            }
            general.observe(army,scout,map,100,front,msg->{});
            long now=200+random.nextInt(1200);
            general.observe(army,scout,map,now,front,msg->{});
            var pick=general.friendly().outlook(now,front,map);
            if(pick==null) {
                assertTrue(general.friendly().reports(now).isEmpty());
                continue;
            }
            assertNotEquals(pick.primary(),pick.alternative());
            assertFalse(pick.description().isBlank());
            assertNull(general.friendly().outlook(pick.expires(),front,map));
            int sent=general.plan(army,front,map,Profile.LONG,1,3,64,100,now,i);
            if(sent==0)continue;
            int group=pick.percent()==70?0:1;
            counts[group]++;
            int actual=general.lane();
            if(actual==pick.primary())hits[group]++;
            assertTrue(pick.result(actual,now).isEmpty());
            assertTrue(pick.result(actual,pick.expires()).isEmpty());
            assertTrue(pick.result(actual,now+1).endsWith("correct="+(pick.primary()==actual?1:0)));
        }
        for(int k=0;k<2;k++) {
            int pct=70+10*k;
            double accuracy=100.*hits[k]/counts[k];
            System.out.printf("LB-FORECAST model=%d issued=%d correct=%d observed=%.2f%n",pct,counts[k],hits[k],accuracy);
            assertTrue(counts[k]>500);
            assertEquals(pct,accuracy,5.0);
        }
    }
}
