package ru.lastbahmut.simulation;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.LongPredicate;
import java.util.function.LongToDoubleFunction;
import ru.lastbahmut.military.Army;
import ru.lastbahmut.military.Army.Fighter;

/** A half-second pulse. Resolve everyone's intent before applying wounds and changing the roster. */
public final class RemoteCombat {
    private static final int RANGE=24, CELL=32;

    private record Blow(Fighter source,Fighter target,float damage,boolean axe) {}

    private RemoteCombat() {}

    private static long cell(int x,int z) {
        return ((long)x<<32) | (z&0xffffffffL);
    }

    /** In ten ticks infantry cannot cross the eight-block margin around a search cell. */
    static final class Index {
        final Army army;
        final Map<Long,List<Fighter>> sectors=new HashMap<>();
        final List<List<Fighter>> turns=new ArrayList<>(10);
        Index(Army army) {
            this.army=army;
            for(int i=0;i<10;i++)turns.add(new ArrayList<>());
            for(var f:army.fighters()) {
                long key=cell((int)f.x/CELL,(int)f.z/CELL);
                sectors.computeIfAbsent(key,k->new ArrayList<>()).add(f);
                turns.get((int)(f.id%10)).add(f);
            }
        }
    }

    private static boolean eligible(Army army,Fighter f,Set<Long> passengers) {
        return !f.local && army.fighter(f.id)==f && (passengers==null || !passengers.contains(f.id));
    }

    public static void exchange(Army army,long now,boolean hungry,Consumer<String> message,
                                March field,Set<Long> passengers) {
        exchange(army,now,hungry,message,field,passengers,false);
    }

    public static void exchange(Army army,long now,boolean hungry,Consumer<String> message,
                                March field,Set<Long> passengers,boolean friendlyFire) {
        exchange(army,now,hungry,message,field,passengers,friendlyFire,-1,id->0,id->false);
    }

    /** Match the ten staggered actor turns. Each fighter makes one decision per half second. */
    public static void tick(Army army,long now,boolean hungry,Consumer<String> message,
                            March field,Set<Long> passengers,boolean friendlyFire,
                            LongToDoubleFunction pursuit,LongPredicate anchored) {
        exchange(army,now,hungry,message,field,passengers,friendlyFire,(int)(now%10),pursuit,anchored);
    }

    private static void exchange(Army army,long now,boolean hungry,Consumer<String> message,
                                 March field,Set<Long> passengers,boolean friendlyFire,int phase,
                                 LongToDoubleFunction pursuit,LongPredicate anchored) {
        var index=field.tactics.index;
        if(phase<=0 || index==null || index.army!=army)field.tactics.index=index=new Index(army);
        var turn=phase<0?army.fighters():index.turns.get(phase);
        var attacks=new ArrayList<Blow>();
        for(var f:turn) {
            if(!eligible(army,f,passengers))continue;
            var squad=army.squad(f.squad);
            var state=f.engagement;
            if(f.shelterUntil>now || squad.retreating() || squad.action.equals("shelter") || army.medicTarget(f.id)!=null
                    || f.post!=null && f.distance2(f.post.x()+.5,f.post.z()+.5)>2.25) {
                state.lower();
                continue;
            }
            boolean shoot=f.archer() && f.arrows>0;
            double chase=shoot?0:pursuit.applyAsDouble(f.id);
            boolean bounded=!shoot && anchored.test(f.id);
            var target=target(f,shoot,field,index,passengers,chase,bounded);
            if(target==null) {
                state.lower();
                continue;
            }
            double dx=target.x-f.x,dz=target.z-f.z;
            if(!shoot && !inReach(f,target,field)) {
                if(f.role.equals("heavy") && state.brace(now,f.id))state.face(now,dx,dz);
                if(f.distance2(target.x,target.z)<chase*chase && (!bounded || within(f,target,squad,chase))) {
                    field.tactics.contact(squad,now);
                    state.stand(now,target.x,target.z);
                }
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
                f.service++;
                target=intercept(f,target,army,field,passengers);
                if(target.human==f.human && !(f.human && friendlyFire))continue;
                damage=4;
            } else {
                state.lower();
                if(!state.strike(now,f.id)) {
                    if(f.role.equals("heavy") && state.brace(now,f.id))state.face(now,dx,dz);
                    continue;
                }
                damage=Engagement.melee(f.role);
                axe=f.role.equals("heavy") || f.role.equals("vindicator");
                f.service++;
            }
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
            if(state.blocks(now,dx,dz)) {
                if(attack.axe && attack.damage>=4)state.breakGuard(now);
                continue;
            }
            float previous=state.recentDamage(now);
            if(attack.damage<=previous)continue;
            state.recordDamage(now,attack.damage);
            float amount=armor(defender,attack.damage-previous);
            defender.health-=state.damage(amount,source.id,now,dx,dz);
            state.hit(source.id,now,dx,dz);
            if(previous==0 && defender.health>0)field.tactics.recoil(defender,dx,dz,now);
        }
        for(var attack:attacks)if(attack.target.health<=0)army.kill(attack.target.id,now,message);
    }

    private static boolean inReach(Fighter fighter,Fighter target,March field) {
        double dy=field.navigation().feet(fighter)-field.navigation().feet(target);
        return fighter.distance2(target.x,target.z)+dy*dy<Engagement.reachSquared(fighter.role);
    }

    /** A friendly body can stop an arrow even if its owner cannot be hurt by friendly fire.
     * The entity collision query expands the standing hitbox by 0.3 blocks in all directions. */
    private static Fighter intercept(Fighter source,Fighter target,Army army,March field,Set<Long> passengers) {
        double dx=target.x-source.x,dz=target.z-source.z;
        double length=Math.hypot(dx,dz);
        if(length==0)return target;
        double y=field.navigation().feet(source)+1.5,dy=field.navigation().feet(target)+1.5-y;
        double first=1;
        Fighter struck=target;
        for(var body:army.fighters()) {
            if(body==source || body==target || body.local || body.human!=source.human
                    || passengers!=null && passengers.contains(body.id))continue;
            double ox=body.x-source.x,oz=body.z-source.z;
            double t=(ox*dx+oz*dz)/(length*length);
            if(t<=0 || t>=first)continue;
            double radius=body.role.equals("ravager")?1.275:body.role.equals("spider")?1:.6;
            if(Math.abs(ox-t*dx)>radius || Math.abs(oz-t*dz)>radius)continue;
            double feet=field.navigation().feet(body);
            double arrowY=y+dy*t+.12*length*t*(1-t);
            double height=body.role.equals("ravager")?2.2:body.role.equals("spider")?.9:1.95;
            if(arrowY<feet-.3 || arrowY>feet+height+.3)continue;
            first=t;
            struck=body;
        }
        return struck;
    }

    private static boolean within(Fighter f,Fighter target,Army.Squad squad,double chase) {
        double x=f.post==null?squad.x:f.post.x()+.5;
        double z=f.post==null?squad.z:f.post.z()+.5;
        return target.distance2(x,z)<=chase*chase;
    }

    private static Fighter target(Fighter f,boolean shoot,March field,Index index,Set<Long> passengers,
                                  double chase,boolean bounded) {
        int cx=(int)f.x/CELL,cz=(int)f.z/CELL;
        int sight=field.sight(shoot?RANGE:18);
        double limit=shoot || f.role.equals("heavy")?sight*sight:
                Math.min(sight*sight,Math.max(Engagement.reachSquared(f.role),chase*chase));
        double best=limit;
        double y=field.navigation().feet(f);
        Fighter result=null;
        if(y<=0)return null;
        for(int x=cx-1;x<=cx+1;x++)for(int z=cz-1;z<=cz+1;z++) {
            var group=index.sectors.get(cell(x,z));
            if(group==null)continue;
            for(var other:group) {
                if(other.human==f.human || !eligible(index.army,other,passengers))continue;
                double d=f.distance2(other.x,other.z);
                if(d>=limit)continue;
                double ty=field.navigation().feet(other);
                d+=(ty-y)*(ty-y);
                if(bounded && !f.role.equals("heavy") && d>=Engagement.reachSquared(f.role)
                        && !within(f,other,index.army.squad(f.squad),chase))continue;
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
