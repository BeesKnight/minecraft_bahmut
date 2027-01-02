package ru.lastbahmut.simulation;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import ru.lastbahmut.military.Army;
import ru.lastbahmut.military.Army.Fighter;

/** A half-second pulse. Resolve everyone's intent before applying wounds and changing the roster. */
public final class RemoteCombat {
    private static final int RANGE=24;

    private record Blow(Fighter source,Fighter target,float damage,boolean axe) {}
    private record Guard(double x,double z) {
        boolean blocks(double dx,double dz) { return x*dx+z*dz>0; }
    }

    private RemoteCombat() {}

    private static long cell(int x,int z) {
        return ((long)x<<32) | (z&0xffffffffL);
    }

    public static void exchange(Army army,long now,boolean hungry,Consumer<String> message,
                                March field,Set<Long> passengers) {
        Map<Long,List<Fighter>> sectors=new HashMap<>();
        for(var f:army.fighters()) {
            if(f.local || passengers!=null && passengers.contains(f.id))continue;
            long key=cell((int)f.x/RANGE,(int)f.z/RANGE);
            sectors.computeIfAbsent(key,k->new ArrayList<>()).add(f);
        }
        var attacks=new ArrayList<Blow>();
        var shields=new HashMap<Long,Guard>();
        for(var group:sectors.values())for(var f:group) {
            var squad=army.squad(f.squad);
            var state=f.engagement;
            if(f.shelterUntil>now || squad.retreating() || squad.action.equals("shelter") || army.medicTarget(f.id)!=null
                    || f.post!=null && f.distance2(f.post.x()+.5,f.post.z()+.5)>2.25) {
                state.lower();
                continue;
            }
            boolean shoot=f.archer() && f.arrows>0;
            var target=target(f,shoot,field,sectors);
            if(target==null) {
                state.lower();
                continue;
            }
            double dx=target.x-f.x,dz=target.z-f.z;
            if(!shoot && f.role.equals("heavy") && !inReach(f,target,field)) {
                if(state.brace(now,f.id))shields.put(f.id,new Guard(dx,dz));
                continue;
            }
            field.tactics.contact(squad,now);
            state.stand(now,f.x,f.z);
            float damage;
            boolean axe=false;
            if(shoot) {
                if(!squad.pinned() && squad.leader!=0 && f.post==null)
                    field.tactics.withdraw(f,dx,dz,now);
                if(state.draw(now,target.id,target.x,target.z)!=Engagement.Draw.FIRE)continue;
                f.arrows--;
                damage=4;
            } else {
                state.lower();
                if(!state.strike(now,f.id)) {
                    if(f.role.equals("heavy") && state.brace(now,f.id))shields.put(f.id,new Guard(dx,dz));
                    continue;
                }
                damage=Engagement.melee(f.role);
                axe=f.role.equals("heavy") || f.role.equals("vindicator");
            }
            f.service++;
            if(f.human && hungry)damage*=.8f;
            attacks.add(new Blow(f,target,damage,axe));
        }
        // The order of spatial buckets must not change which hit sets up a flank.
        attacks.sort(java.util.Comparator.comparingLong(b->b.source.id));
        for(var attack:attacks) {
            var source=attack.source;
            var defender=attack.target;
            var state=defender.engagement;
            double dx=source.x-defender.x,dz=source.z-defender.z;
            var shield=shields.get(defender.id);
            if(shield!=null && state.canBlock(now) && shield.blocks(dx,dz)) {
                if(attack.axe && attack.damage>=4)state.breakGuard(now);
                continue;
            }
            float amount=armor(defender,attack.damage);
            defender.health-=state.damage(amount,source.id,now,dx,dz);
            state.hit(source.id,now,dx,dz);
            if(defender.health>0)field.tactics.recoil(defender,dx,dz,now);
        }
        for(var group:sectors.values())for(var f:group)if(f.health<=0)army.kill(f.id,now,message);
    }

    private static boolean inReach(Fighter fighter,Fighter target,March field) {
        double dy=field.navigation().feet(fighter)-field.navigation().feet(target);
        return fighter.distance2(target.x,target.z)+dy*dy<Engagement.reachSquared(fighter.role);
    }

    private static Fighter target(Fighter f,boolean shoot,March field,Map<Long,List<Fighter>> sectors) {
        int cx=(int)f.x/RANGE,cz=(int)f.z/RANGE;
        int sight=field.sight(shoot?RANGE:18);
        double limit=shoot || f.role.equals("heavy")?sight*sight:Engagement.reachSquared(f.role);
        double best=limit;
        double y=field.navigation().feet(f);
        Fighter result=null;
        if(y<=0)return null;
        for(int x=cx-1;x<=cx+1;x++)for(int z=cz-1;z<=cz+1;z++) {
            var group=sectors.get(cell(x,z));
            if(group==null)continue;
            for(var other:group) {
                if(other.human==f.human)continue;
                double d=f.distance2(other.x,other.z);
                if(d>=limit)continue;
                double ty=field.navigation().feet(other);
                d+=(ty-y)*(ty-y);
                double score=f.engagement.aimingAt(other.id)?d*.24:d;
                if(ty<=0 || d>=limit || score>best || (score==best && result!=null && result.id<other.id) ||
                        !field.visible(f.x,y+1.5,f.z,other.x,ty+1.5,other.z))continue;
                best=score;
                result=other;
            }
        }
        return result;
    }

    /** Iron/chain helmet and, for the shield bearer, an iron chestplate. */
    static float armor(Fighter defender,float damage) {
        float points=defender.role.equals("heavy")?8:2;
        return damage*(1-Math.max(points*.2f,points-damage*.5f)/25);
    }
}
