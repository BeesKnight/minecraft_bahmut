package ru.lastbahmut.simulation;

import static org.junit.jupiter.api.Assertions.*;
import com.google.gson.Gson;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.Set;
import org.junit.jupiter.api.Test;
import ru.lastbahmut.maps.BattleMap;
import ru.lastbahmut.military.Army;
import ru.lastbahmut.military.Army.Fighter;

class CombatBalanceTest {
    private final March field=new March(BattleMap.load("blitz"));
    private final Gson gson=new Gson();

    private Fighter fighter(Army army,String owner,String role,double x,double z) {
        return army.lead(army.form(owner,List.of(role),x+2,z));
    }

    private void pulse(Army army,long time) {
        RemoteCombat.exchange(army,time,false,s->{},field,Set.of());
    }

    @Test void suppressionInterruptsTheDrawAndCoverPreventsASecondAttempt() {
        var army=new Army();
        var bow=fighter(army,"a","archer",250.5,160.5);
        var foe=fighter(army,Army.ENEMY,"infantry",250.5,162.5);
        pulse(army,10);
        assertTrue(bow.engagement.aimingAt(foe.id));
        pulse(army,20);
        assertEquals(23,bow.arrows);
        assertTrue(bow.health<20);
        pulse(army,30);
        assertFalse(bow.engagement.aiming());
        foe.z=170.5;
        pulse(army,50);
        assertTrue(bow.engagement.aiming());
        field.terrain(null,(x,z)->true);
        pulse(army,60);
        assertFalse(bow.engagement.aiming());
        assertEquals(23,bow.arrows);
    }

    @Test void aMobileBowmanTakesDistanceWhileTheDefenderKeepsHisPost() {
        var army=new Army();
        var bow=fighter(army,"a","archer",250.5,160.5);
        var foe=fighter(army,Army.ENEMY,"infantry",250.5,164.5);
        pulse(army,10);
        assertEquals(160.5,bow.engagement.moveZ());
        army.squad(bow.squad).issue("assault",250,200,bow);
        pulse(army,20);
        assertEquals(156.5,bow.engagement.moveZ());
        assertEquals(164.5,foe.z);
        field.tactics.update(army,21);
        field.move(army,true,false);
        assertTrue(bow.z<160.5);
        assertEquals(23,bow.arrows);
    }

    @Test void projectionHandoffPreservesTheTargetAndCannotFireTwice() {
        var army=new Army();
        var bow=fighter(army,"a","archer",250.5,160.5);
        var foe=fighter(army,Army.ENEMY,"infantry",250.5,170.5);
        pulse(army,10);
        var copy=gson.fromJson(gson.toJson(army),Army.class);
        var restored=copy.fighter(bow.id);
        restored.local=true;
        pulse(copy,20);
        assertEquals(24,restored.arrows);
        assertTrue(restored.engagement.aimingAt(foe.id));
        restored.local=false;
        pulse(copy,30);
        pulse(copy,30);
        assertEquals(23,restored.arrows);
        assertEquals(20-RemoteCombat.armor(foe,4),copy.fighter(foe.id).health,.001);
        copy.validate(500,1200);
        field.tactics.validate(copy,30);
    }

    @Test void aMountedOrRetreatingSoldierCannotAttack() {
        var army=new Army();
        var a=fighter(army,"a","infantry",250.5,160.5);
        var b=fighter(army,Army.ENEMY,"infantry",250.5,162.5);
        RemoteCombat.exchange(army,20,false,s->{},field,Set.of(a.id));
        assertEquals(20,b.health);
        assertEquals(20,a.health);
        army.squad(a.squad).issue("retreat",250,130,a);
        pulse(army,40);
        assertEquals(20,b.health);
        assertTrue(a.health<20);
    }

    @Test void anAxeOpensTheShieldAndTheSecondAttackCanFlank() {
        var army=new Army();
        var shield=fighter(army,"a","heavy",250.5,160.5);
        var attackers=army.form(Army.ENEMY,List.of("infantry","vindicator"),251.5,162.5);
        var axe=army.fighter(attackers.members.getLast());
        army.lead(attackers).x=210;
        var wing=fighter(army,Army.ENEMY,"infantry",252.5,160.5);
        pulse(army,30);
        assertEquals(20-RemoteCombat.armor(shield,3),shield.health,.001);
        assertFalse(shield.engagement.canBlock(40));
        assertTrue(shield.engagement.canBlock(80));
        assertTrue(shield.engagement.flank(axe.id,40,0,2));
        assertEquals(1,wing.service);
    }

    @Test void aShieldCanStopAnArrowBeforeMeleeRange() {
        var army=new Army();
        var shield=fighter(army,"a","heavy",250.5,160.5);
        var bow=fighter(army,Army.ENEMY,"pillager",250.5,170.5);
        pulse(army,10);
        pulse(army,20);
        assertEquals(23,bow.arrows);
        assertEquals(20,shield.health);
        assertEquals(0,shield.service);
    }

    @Test void aFriendlyLineStopsArrowsWithoutGivingBackAmmunition() {
        for(var owner:List.of("a",Army.ENEMY))for(boolean friendly:List.of(false,true)) {
            var army=new Army();
            var bow=fighter(army,owner,"archer",250.5,160.5);
            var cover=fighter(army,owner,"infantry",250.5,164.5);
            var foe=fighter(army,bow.human?Army.ENEMY:"a","infantry",250.5,170.5);
            for(int t:List.of(10,20))RemoteCombat.exchange(army,t,false,s->{},field,Set.of(),friendly);
            assertEquals(23,bow.arrows);
            assertEquals(1,bow.service);
            assertEquals(20,foe.health);
            assertEquals(friendly && bow.human?20-RemoteCombat.armor(cover,4):20,cover.health,.001);
        }
    }

    @Test void aClearLineToTheSideOrOnAnotherLevelDoesNotStopTheArrow() {
        for(boolean upper:List.of(false,true)) {
            var army=new Army();
            var bow=fighter(army,"a","archer",250.5,160.5);
            var cover=fighter(army,"a","infantry",upper?250.5:252.5,164.5);
            var foe=fighter(army,Army.ENEMY,"infantry",250.5,170.5);
            army.bind(field.navigation());
            if(upper)cover.y=69;
            pulse(army,10);
            pulse(army,20);
            assertEquals(23,bow.arrows);
            assertTrue(foe.health<20);
            assertEquals(20,cover.health);
        }
    }

    @Test void aWoundPushesTheDefenderBackWithoutTeleportationOrAChangeOfOrders() {
        var army=new Army();
        var defender=fighter(army,"a","infantry",250.5,160.5);
        var foe=fighter(army,Army.ENEMY,"infantry",250.5,162.5);
        var post=army.squad(defender.squad);
        pulse(army,20);
        assertEquals(160.5,defender.z);
        assertTrue(defender.engagement.moveZ()<defender.z);
        assertTrue(foe.engagement.moveZ()>foe.z);
        field.tactics.update(army,21);
        field.move(army,true,false);
        assertTrue(defender.z<160.5);
        assertEquals("hold",post.action);
        assertEquals(160.5,post.z);
    }

    @Test void simultaneousBlowsRespectTheHurtWindowAndTheStrongerBlowAddsItsExcess() {
        var army=new Army();
        var defender=fighter(army,"a","infantry",250.5,160.5);
        fighter(army,Army.ENEMY,"infantry",250.5,162.5);
        fighter(army,Army.ENEMY,"infantry",250.5,162.5);
        fighter(army,Army.ENEMY,"vindicator",250.5,162.5);
        pulse(army,20);
        assertEquals(20-RemoteCombat.armor(defender,3)-RemoteCombat.armor(defender,2),defender.health,.001);
        pulse(army,40);
        assertEquals(20-2*(RemoteCombat.armor(defender,3)+RemoteCombat.armor(defender,2)),defender.health,.001);
    }

    @Test void aGuardClosesToMeleeRangeButDoesNotFollowEnemiesBeyondThePost() {
        var army=new Army();
        var guard=fighter(army,"a","infantry",250.5,160.5);
        var enemy=fighter(army,Army.ENEMY,"infantry",250.5,163.5);
        var post=army.squad(guard.squad);
        post.issue("hold",250.5,160.5,guard);
        RemoteCombat.tick(army,2,false,s->{},field,Set.of(),false,id->4,id->true);
        assertTrue(guard.engagement.standing(2));
        assertEquals(enemy.z,guard.engagement.moveZ());
        enemy.z=165.5;
        RemoteCombat.tick(army,12,false,s->{},field,Set.of(),false,id->4,id->true);
        assertFalse(guard.engagement.standing(13));
    }

    private Army line(long seed) {
        var random=new Random(seed);
        var army=new Army();
        for(boolean human:List.of(true,false)) {
            var roles=new ArrayList<>(Army.formation(6,true));
            java.util.Collections.shuffle(roles,random);
            var group=army.form(human?"a":Army.ENEMY,roles,250,160);
            int slot=0;
            for(long id:group.members) {
                var f=army.fighter(id);
                f.x=247.5+slot++*1.25+random.nextDouble()*.2;
                f.z=160.5+(human?-1:1)*(f.archer()?6:.85+random.nextDouble()*.2);
            }
        }
        return army;
    }

    /** Fixed-position reference for the staggered actor turns, without Minecraft physics. */
    private void actorTurn(Army army,int time) {
        for(var f:new ArrayList<>(army.fighters())) {
            if(f.id%10!=time%10 || f.health<=0)continue;
            boolean shoot=f.archer() && f.arrows>0;
            double limit=shoot?24*24:Engagement.reachSquared(f.role);
            Fighter target=null;
            for(var candidate:army.fighters()) {
                if(candidate.human==f.human)continue;
                double d=f.distance2(candidate.x,candidate.z);
                if(d<limit) {
                    target=candidate;
                    limit=d;
                }
            }
            if(target==null) {
                f.engagement.lower();
                continue;
            }
            if(shoot) {
                if(f.engagement.draw(time,target.id,target.x,target.z)!=Engagement.Draw.FIRE)continue;
                f.arrows--;
            } else if(!f.engagement.strike(time,f.id))continue;
            float damage=RemoteCombat.armor(target,shoot?4:Engagement.melee(f.role));
            double dx=f.x-target.x,dz=f.z-target.z;
            target.health-=target.engagement.damage(damage,f.id,time,dx,dz);
            target.engagement.hit(f.id,time,dx,dz);
            if(target.health<=0)army.kill(target.id,time,s->{});
        }
    }

    @Test void thirtyPairedStartsKeepMeanSurvivalWithinTenPercentagePoints() {
        int near=0,far=0;
        for(int seed=4100;seed<4130;seed++) {
            var local=line(seed);
            var remote=gson.fromJson(gson.toJson(local),Army.class);
            for(int time=1;time<=160;time++) {
                actorTurn(local,time);
                if(time%10==0)pulse(remote,time);
            }
            near+=local.fighters().size();
            far+=remote.fighters().size();
        }
        System.out.printf("LB-COMBAT-MODEL seeds=4100..4129 ticks=160 near=%d/360 far=%d/360%n",near,far);
        assertTrue(Math.abs(near-far)<=36);
    }
}
