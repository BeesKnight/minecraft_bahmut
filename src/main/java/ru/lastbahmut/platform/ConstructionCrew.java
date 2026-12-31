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
import ru.lastbahmut.engineering.Blueprint.Cell;
import ru.lastbahmut.engineering.WorkOrder;
import ru.lastbahmut.simulation.Navigation;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.particles.BlockParticleOption;
import net.minecraft.world.level.block.Blocks;

/** Keep only positions and assignments in the save. Villagers are views in loaded chunks. */
final class ConstructionCrew {
    private static final class Builder {
        double x,z;
        int job;
        double y=64;
        float yaw;
        transient String phase;
        transient long started;
        transient int stalled;
        void face(double dx,double dz) {
            if(dx*dx+dz*dz>.0001)yaw=(float)Math.toDegrees(Math.atan2(-dx,dz));
        }
        void phase(ServerLevel level,String name) {
            if(name.equals(phase))return;
            phase=name;
            started=level.getGameTime();
        }
        Builder(double x,double z) {this.x=x;this.z=z;}
    }
    private final List<Builder> crew=new ArrayList<>();
    private final transient Map<Integer,Villager> actors=new HashMap<>();
    private final transient Set<Integer> assigned=new HashSet<>();
    private final transient Map<Integer,WorkOrder> carrying=new HashMap<>();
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
    void begin(List<WorkOrder> jobs){
        assigned.clear();
        carrying.clear();
        for(var job:jobs) if(job.delivery!=null && job.delivery.carrier()>=0)
            carrying.put(job.delivery.carrier(),job);
    }

    void release(int job) {
        for(int i=0;i<crew.size();i++) if(crew.get(i).job==job) {
            crew.get(i).job=0;
            crew.get(i).phase=null;
            carrying.remove(i);
            var actor=actors.remove(i);
            if(actor!=null)actor.discard();
        }
    }
    boolean danger(Match m,int x,int z) {
        if(crew.isEmpty())return false;
        for(var unit:m.campaign.units())if(!unit.human() && Math.hypot(unit.x()-x,unit.z()-z)<18)return true;
        return false;
    }
    /** Work from solid ground behind a trench, or from the nearest reachable side of a building. */
    private double[] stand(Navigation nav,Blueprint plan,Cell active,Builder b,int approach) {
        double best=Double.POSITIVE_INFINITY;
        double[] target=null;
        int l=plan.minX()-1,r=plan.maxX()+1,t=plan.minZ()-1,d=plan.maxZ()+1;
        for(int x=l;x<=r;x++)for(int z=t;z<=d;z++){
            if(x!=l && x!=r && z!=t && z!=d)continue;
            double u=x+.5,v=z+.5;
            double cost=Math.hypot(active.x()-x,active.z()-z)+Math.min(3,Math.hypot(b.x-u,b.z-v)*.28);
            if(approach>0 && approach!=(x==l?1:x==r?2:z==t?3:4))cost+=64;
            if(plan.kind().line()) {
                int side=(x-plan.x())*plan.forwardX()+(z-plan.z())*plan.forwardZ();
                if(side!=-1)cost+=4;
            }
            if(cost>=best || !nav.free(u,v) || nav.floor(u,v)!=64)continue;
            boolean shared=false;
            for(int i:assigned) {
                var other=crew.get(i);
                if(other!=b && Math.hypot(other.x-u,other.z-v)<.72){shared=true;break;}
            }
            if(!shared){best=cost;target=new double[]{u,v};}
        }
        return target;
    }

    private boolean move(Builder b,int index,Navigation nav,double x,double z,double speed) {
        var next=nav.step(-1L-index,b.x,b.z,x,z,speed);
        double dx=next.x()-b.x,dz=next.z()-b.z;
        if(Math.hypot(dx,dz)<.001 && !next.arrived()) {
            b.stalled++;
            return false;
        }
        b.stalled=0;
        b.face(dx,dz);
        b.x=next.x();b.y=next.y();b.z=next.z();
        return true;
    }

    private int candidate(int job,double x,double z) {
        int candidate=-1;
        double best=Double.POSITIVE_INFINITY;
        for(int i=0;i<crew.size();i++) {
            if(assigned.contains(i) || carrying.containsKey(i))continue;
            var b=crew.get(i);
            double distance=Math.hypot(b.x-x,b.z-z);
            if(b.job==job){candidate=i;break;}
            if(distance<best){candidate=i;best=distance;}
        }
        return candidate;
    }

    /** A paid shipment does not mutate Logistics again. The assigned worker carries it to
     * the same reachable edge used for the first stroke, never to the centre of a wall. */
    void deliver(ServerLevel level,WorkOrder job,Blueprint plan,Cell cell,Match m) {
        var load=job.delivery;
        if(load.delayed(m.time())) {job.status="Путь перекрыт · ищем обход";return;}
        var stores=m.campaign.logistics();
        if (!load.picked() && !stores.supplied(load.depot())) {
            job.status="Нет доступа к складу №"+load.depot();
            return;
        }
        int i=load.carrier()>=0?load.carrier():candidate(job.id,load.x(),load.z());
        if(i<0 || assigned.contains(i)) {job.status="Ждём бригадира";return;}
        var b=crew.get(i);
        var nav=m.campaign.navigation();
        double[] target=stand(nav,plan,cell,b,load.approach());
        if(target==null) {job.status="Нет подхода к стройке";return;}
        var step=load.step(nav,i,b.x,b.z,target[0],target[1],true);
        b.face(step.x()-b.x,step.z()-b.z);
        b.x=step.x(); b.y=step.y(); b.z=step.z();
        if(step.moving() || load.handling() || b.job!=job.id) b.stalled=0;
        else b.stalled++;
        assigned.add(i);
        b.job=job.id;
        b.phase(level,step.loaded()?(step.moving()?"carry":"hold"):(step.moving()?"fetch":"idle"));
        job.status=step.status();
        if(step.delivered()) {
            job.delivery=null;
            carrying.remove(i);
            b.phase(level,"idle");
        } else if(b.stalled>=24) {
            job.status="Путь перекрыт · "+load.status();
            load.blocked(m.time());
            carrying.remove(i);
            assigned.remove(i);
            b.stalled=0;
            b.phase(level,"idle");
        }
    }

    boolean assign(ServerLevel level,int job,Blueprint plan,Cell cell,boolean digging,List<String> workers,Match m) {
        if(crew.isEmpty() || assigned.size()==crew.size() || workers.size()>=3)return false;
        int candidate=candidate(job,cell.x(),cell.z());
        if(candidate<0)return false;
        Builder b=crew.get(candidate);
        var nav=m.campaign.navigation();
        double[] target=stand(nav,plan,cell,b,0);
        if(target==null)return false;
        assigned.add(candidate);
        b.job=job;
        double distance=Math.hypot(target[0]-b.x,target[1]-b.z);
        boolean close=distance<=.24 || distance<=1.55 && Math.hypot(cell.x()+.5-b.x,cell.z()+.5-b.z)<=2.65
                && !plan.covers((int)b.x,(int)b.z) && b.y==64;
        if(!close) {
            boolean moving=move(b,candidate,nav,target[0],target[1],.18);
            b.phase(level,moving?"walk":"idle");
            if(b.stalled>=24){assigned.remove(candidate);return false;}
            return true;
        }
        b.face(cell.x()+.5-b.x,cell.z()+.5-b.z);
        b.phase(level,digging?"dig":"build");
        workers.add("crew-"+candidate);
        return true;
    }

    void strike(ServerLevel level,int job,Cell cell,boolean digging) {
        for(var b:crew)if(b.job==job && Math.floorMod(level.getGameTime()-b.started,20)==12) {
            var pos=new BlockPos(cell.x(),cell.y(),cell.z());
            var dust=digging?Blocks.DIRT.defaultBlockState():FieldBlocks.state(cell);
            level.sendParticles(new BlockParticleOption(ParticleTypes.BLOCK,dust),
                    pos.getX()+.5,pos.getY()+.9,pos.getZ()+.5,9,.21,.17,.21,.065);
            level.playSound(null,pos,digging?net.minecraft.sounds.SoundEvents.GRAVEL_HIT:
                    net.minecraft.sounds.SoundEvents.WOOD_HIT,net.minecraft.sounds.SoundSource.BLOCKS,.58f,1.05f);
        }
    }

    void project(ServerLevel level,Match m) {
        for(var entry:carrying.entrySet()) {
            var load=entry.getValue().delivery;
            if(!assigned.contains(entry.getKey()) && load!=null)load.release();
        }
        if(m.time()%2!=0 || crew.isEmpty())return;
        var home=m.map.spawn(true);
        var nav=m.campaign.navigation();
        for(int i=0;i<crew.size();i++){
            var b=crew.get(i);
            if(!assigned.contains(i)){
                b.job=0;
                boolean flee=danger(m,(int)b.x,(int)b.z);
                boolean moving=flee && move(b,i,nav,home.x()+.5,home.z()+.5,.4);
                b.phase(level,moving?"run":"idle");
            }
            var actor=actors.get(i);
            if(!nav.free(b.x,b.z)){
                var free=nav.nearestFree(b.x,b.z);
                if(actor!=null)actors.remove(i).discard();
                if(free!=null){b.x=free.x();b.y=free.y();b.z=free.z();}
                continue;
            }
            b.y=nav.floor(b.x,b.z);
            if(level.getChunkSource().getChunkNow((int)b.x>>4,(int)b.z>>4)==null
                    ||level.players().stream().noneMatch(p->p.distanceToSqr(b.x,b.y,b.z)<80*80)){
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
                actor.setNoGravity(true);
                actor.setCustomNameVisible(true);
                actor.moveTo(b.x,b.y,b.z,b.yaw,0);
                if(!level.addFreshEntity(actor))continue;
                actors.put(i,actor);
            }
            actor.teleportTo(b.x,b.y,b.z);
            actor.setYRot(b.yaw);actor.setYBodyRot(b.yaw);actor.setYHeadRot(b.yaw);
            String data="lastbahmut:builder:"+i+":"+b.phase+":"+b.started;
            if(actor.getCustomName()==null || !data.equals(actor.getCustomName().getStyle().getInsertion())
                    || !label(b).equals(actor.getCustomName().getString())) {
                actor.setCustomName(Component.literal(label(b)).withStyle(s->s.withInsertion(data)));
                var tool="dig".equals(b.phase)?Items.IRON_SHOVEL:"build".equals(b.phase)?Items.IRON_AXE:null;
                actor.setItemSlot(EquipmentSlot.MAINHAND,tool==null?ItemStack.EMPTY:new ItemStack(tool));
            }
        }
    }

    private static String label(Builder b){
        if(b.job==0)return "Строитель";
        String what=switch(b.phase) {
            case "fetch" -> "Бригадир · за материалом";
            case "carry","hold" -> "Бригадир · несёт груз";
            default -> "Строитель";
        };
        return what+" · №"+b.job;
    }
}
