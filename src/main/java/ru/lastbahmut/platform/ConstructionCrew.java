package ru.lastbahmut.platform;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import ru.lastbahmut.engineering.Blueprint;

/** Keep only positions and assignments in the save. Villagers are views in loaded chunks. */
final class ConstructionCrew {
    private static final class Builder {
        double x,z;
        int job;
        boolean digging;
        Builder(double x,double z) {this.x=x;this.z=z;}
    }
    private final List<Builder> crew=new ArrayList<>();
    private final transient Map<Integer,Villager> actors=new HashMap<>();
    private final transient Set<Integer> assigned=new HashSet<>();
    private final transient Map<String,Long> holding=new HashMap<>();

    int size(){return crew.size();}
    void hold(String id,long tick,boolean active) {
        if(active)holding.put(id,tick);
        else holding.remove(id);
    }
    boolean working(String id,long tick){return holding.getOrDefault(id,-100L)>=tick-8;}
    void clear(){
        actors.values().forEach(Entity::discard);
        actors.clear();
        holding.clear();
    }
    String resize(int count,Match m) {
        if(count<0 || count>6)return "В бригаде от 0 до 6 рабочих.";
        int diff=count-crew.size();
        if(diff>0 && !m.campaign.hireWorkers(diff))return "Недостаточно свободного резерва.";
        if(diff<0) {
            clear();
            m.campaign.releaseWorkers(-diff);
            while(crew.size()>count)crew.removeLast();
        }
        var home=m.map.spawn(true);
        while(crew.size()<count)crew.add(new Builder(home.x()+crew.size()-3,home.z()+1));
        return "Строители в бригаде · "+crew.size();
    }
    void begin(){assigned.clear();}
    boolean danger(Match m,int x,int z) {
        if(crew.isEmpty())return false;
        for(var unit:m.campaign.units())if(!unit.human() && Math.hypot(unit.x()-x,unit.z()-z)<18)return true;
        return false;
    }
    boolean assign(int job,Blueprint plan,int x,int z,List<String> workers,Match m) {
        if(crew.isEmpty() || assigned.size()==crew.size() || workers.size()>=3)return false;
        int candidate=-1;
        double best=Double.POSITIVE_INFINITY;
        for(int i=0;i<crew.size();i++) {
            if(assigned.contains(i))continue;
            var b=crew.get(i);
            double distance=Math.hypot(b.x-x,b.z-z);
            if(b.job==job){candidate=i;break;}
            if(distance<best){candidate=i;best=distance;}
        }
        if(candidate<0)return false;
        assigned.add(candidate);
        Builder b=crew.get(candidate);
        b.job=job;
        b.digging=plan!=null && plan.kind().cut();
        double tx=plan==null?x+6:plan.minX()-1.5,tz=z+.5;
        double river=m.map.point("bridge").z();
        if((b.z-river)*(tz-river)<0) {
            var crossing=m.map.point(m.campaign.bridgeOpen()?"bridge":"westA");
            if(Math.abs(b.x-crossing.x())>1 || Math.abs(b.z-river)>10) {
                tx=crossing.x();tz=river+Math.copySign(9,b.z-river);
            } else {tx=crossing.x();tz=river-Math.copySign(9,b.z-river);}
        }
        double d=Math.hypot(tx-b.x,tz-b.z);
        double speed=Math.min(.18,d);
        if(d>0){b.x+=(tx-b.x)/d*speed;b.z+=(tz-b.z)/d*speed;}
        if(d<=.2 && Math.hypot(b.x-x,b.z-z)<=9)workers.add("crew-"+candidate);
        return true;
    }
    void project(ServerLevel level,Match m) {
        if(m.time()%4!=0 || crew.isEmpty())return;
        var home=m.map.spawn(true);
        for(int i=0;i<crew.size();i++){
            var b=crew.get(i);
            if(!assigned.contains(i)){
                b.job=0;
                if(danger(m,(int)b.x,(int)b.z)){
                    double d=Math.max(1,Math.hypot(home.x()-b.x,home.z()-b.z));
                    b.x+=(home.x()-b.x)*.8/d;
                    b.z+=(home.z()-b.z)*.8/d;
                }
            }
            var actor=actors.get(i);
            if(level.getChunkSource().getChunkNow((int)b.x>>4,(int)b.z>>4)==null
                    ||level.players().stream().noneMatch(p->p.distanceToSqr(b.x,64,b.z)<80*80)){
                if(actor!=null)actors.remove(i).discard();
                continue;
            }
            if(actor==null || !actor.isAlive()) {
                actor=EntityType.VILLAGER.create(level);
                if(actor==null)continue;
                actor.addTag(Actors.ACTOR);
                actor.addTag(Actors.ALLY);
                actor.addTag("lb.builder");
                actor.setNoAi(true);actor.setInvulnerable(true);actor.setSilent(true);
                actor.setNoGravity(true);actor.noPhysics=true;
                actor.setCustomNameVisible(true);
                actor.moveTo(b.x,64,b.z,0,0);
                if(!level.addFreshEntity(actor))continue;
                actors.put(i,actor);
            }
            actor.teleportTo(b.x,64,b.z);
            actor.setCustomName(Component.literal(b.job==0?"Строитель":"Строитель · №"+b.job));
            actor.setItemSlot(EquipmentSlot.MAINHAND,new ItemStack(b.digging?Items.IRON_SHOVEL:Items.IRON_AXE));
        }
    }
}
