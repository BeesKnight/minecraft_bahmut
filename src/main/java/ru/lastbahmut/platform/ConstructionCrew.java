package ru.lastbahmut.platform;

import static ru.lastbahmut.maps.TerrainText.ru;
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
import ru.lastbahmut.engineering.ConstructionWagon;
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
        double y;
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
        Builder(double x,double y,double z) {this.x=x;this.y=y;this.z=z;}
    }
    private final List<Builder> crew=new ArrayList<>();
    final ConstructionWagon wagon=new ConstructionWagon();
    private final transient WagonModels transport=new WagonModels();
    private transient List<FieldWorks.Site> shelters=List.of();
    private transient List<ru.lastbahmut.campaign.Campaign.Unit> enemies=List.of();
    private final transient Map<Integer,Villager> actors=new HashMap<>();
    private final transient Set<Integer> assigned=new HashSet<>();
    private final transient Set<Integer> fleeing=new HashSet<>();
    private final transient Map<Integer,WorkOrder> carrying=new HashMap<>();
    private record Hold(long tick,int job) {}
    private final transient Map<String,Hold> holding=new HashMap<>();

    private boolean recalled;
    private final transient Map<Long,Long> blocked=new HashMap<>();
    private static long key(int x,int z){return ((long)x<<32) | (z&0xffffffffL);}
    boolean blockedApproach(int x,int z,long now){return blocked.getOrDefault(key(x,z),0L)>now;}
    void defer(int index,int x,int z,long now) {
        blocked.put(key(x,z),now+100);
        assigned.remove(index);
        crew.get(index).stalled=0;
    }
    int size(){return crew.size();}
    boolean recalled(){return recalled;}
    void recall(boolean shelter){recalled=shelter;}
    void validate(ru.lastbahmut.maps.BattleMap map) {
        if(crew.size()>6 || crew.stream().anyMatch(b->!(b.x>0 && b.z>0 && b.x<map.width() && b.z<map.length()
                && b.y>0 && b.y<=ru.lastbahmut.maps.relief.Relief.MAX_Y_EXCLUSIVE-2
                && Float.isFinite(b.yaw))))throw new IllegalStateException("Invalid construction crew");
        for(int i=0;i<crew.size();i++)if(wagon.aboard(i)) {
            var b=crew.get(i);
            if(b.x!=wagon.x() || b.y!=wagon.y() || b.z!=wagon.z() || b.job!=0)
                throw new IllegalStateException(ru("lastbahmut.01.crew.invalid_wagon"));
        }
    }
    boolean holds(WorkOrder job) {
        var load=job.delivery;
        int i=load.carrier();
        var b=crew.get(i);
        return !wagon.aboard(i) && b.job==job.id && b.x==load.x() && b.y==load.y() && b.z==load.z();
    }
    void hold(String id,long tick,boolean active,java.util.function.IntSupplier aimed) {
        if(!active) {holding.remove(id);return;}
        var prior=holding.get(id);
        // Keep the first section through projection changes. Completion must not move this
        // gesture to a different order just because the two works share a crew member.
        int job=prior!=null && prior.tick()>=tick-8?prior.job():aimed.getAsInt();
        holding.put(id,new Hold(tick,job));
    }
    boolean working(String id,long tick,int job) {
        var held=holding.get(id);
        return held!=null && held.tick()>=tick-8 && (held.job()==0 || held.job()==job);
    }
    void clear(){
        transport.clear();
        actors.values().forEach(Entity::discard);
        actors.clear();
        holding.clear();
    }
    String resize(int count,Match m) {
        if(count<0 || count>6)return ru("lastbahmut.01.crew.size");
        if(count==0 && wagon.load()>0)return ru("lastbahmut.01.crew.wait_load");
        int diff=count-crew.size();
        if(diff>0 && !m.campaign.hireWorkers(diff))return ru("lastbahmut.01.crew.reserve");
        if(diff<0) {
            clear();
            m.campaign.releaseWorkers(-diff);
            while(crew.size()>count)crew.removeLast();
        }
        var home=m.map.spawn(true);
        while(crew.size()<count) {
            int x=home.x()+crew.size()-3,z=home.z()+1;
            crew.add(new Builder(x+.5,m.map.feet(x,z),z+.5));
        }
        wagon.resize(count);
        if(count==0)wagon.stop();
        return ru("lastbahmut.01.crew.count", crew.size());
    }
    void begin(ServerLevel level,Match m,List<WorkOrder> jobs,List<FieldWorks.Site> sites){
        assigned.clear();
        carrying.clear();
        fleeing.clear();
        if(crew.isEmpty())return;
        blocked.values().removeIf(until->until<=m.time());
        enemies=m.campaign.units().stream().filter(u->!u.human()).toList();
        shelters=sites;
        for(var job:jobs) if(job.delivery!=null && job.delivery.carrier()>=0)
            carrying.put(job.delivery.carrier(),job);
        var nav=m.campaign.navigation();
        int seated=0;
        for(int i=0;i<crew.size();i++)if(wagon.aboard(i))seated|=1<<i;
        boolean ambush=wagon.running() && danger(m,(int)wagon.x(),(int)wagon.z());
        wagon.tick(nav,jobs,j->sites.get(j.site).plan,
                j->m.campaign.logistics().supplied(j.delivery.depot()),j->{
            int x=j.road==null?sites.get(j.site).plan.x():j.road.x();
            int z=j.road==null?sites.get(j.site).plan.z():j.road.z();
            return !ambush && !recalled && (j.road==null || TerrainWorks.authorized(m,j.owner))
                    && !m.campaign.withdrawal().closed(x,z) && m.campaign.friendlyAt(x,z) && !danger(m,x,z);
        },true);
        if(wagon.load()>0)for(var j:jobs)if(wagon.carries(j.id)
                && !ru.lastbahmut.engineering.ConstructionStock.issue(m.campaign.logistics(),j,j.unloaded+wagon.amount(j.id)))
            throw new IllegalStateException(ru("lastbahmut.01.crew.pickup_error"));
        // The load stays on the wagon during a recall. Workers leave at the actual
        // road level even if a different walkable floor exists in this column.
        if(recalled || ambush)wagon.resize(0);
        for(int i=0;i<crew.size();i++) {
            var b=crew.get(i);
            if(!wagon.aboard(i)) {
                if((seated&(1<<i))!=0)disembark(nav,b,i);
                if(recalled || danger(m,(int)b.x,(int)b.z)) {
                    fleeing.add(i);
                    continue;
                }
                if(ambush || carrying.containsKey(i) || !wagon.board(nav,i,b.x,b.y,b.z))continue;
            }
            assigned.add(i);
            b.job=0;
            b.x=wagon.x();b.z=wagon.z();b.y=wagon.y();
            b.yaw=wagon.yaw();
            b.phase(level,"ride");
        }
    }

    private void disembark(Navigation nav,Builder b,int index) {
        // Prefer a distinct adjacent cell for each passenger. A blocked exit never
        // sends a worker through a wall to an arbitrary free cell upstairs.
        int feet=nav.floor(b.x,b.y,b.z);
        if(feet==0 || !nav.fits(b.x,feet,b.z,.30,2))return;
        b.y=feet;
        for(int dx=-1;dx<=1;dx++)for(int dz=-1;dz<=1;dz++) {
            if(dx==0 && dz==0)continue;
            double x=Math.floor(b.x)+dx+.5,z=Math.floor(b.z)+dz+.5;
            int y=nav.floor(x,feet,z);
            if(!nav.clear(b.x,feet,b.z,x,y,z,.30,2))continue;
            boolean shared=false;
            for(int i=0;i<index;i++) {
                var other=crew.get(i);
                if(Math.hypot(x-other.x,z-other.z)<.72 && Math.abs(y-other.y)<2){shared=true;break;}
            }
            if(shared)continue;
            b.x=x;b.y=y;b.z=z;
            return;
        }
    }

    void release(int job) {
        wagon.cancel(job);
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
        for(var unit:enemies)if(Math.hypot(unit.x()-x,unit.z()-z)<18)return true;
        return false;
    }

    private record Spot(double x,int y,double z) {
        boolean reached(Builder b,Navigation nav) {
            return Math.hypot(x-b.x,z-b.z)<=.24 && y==b.y && nav.fits(b.x,b.y,b.z,.30,2);
        }
    }

    /** Wait under nearby protection between drops. Only use finished, intact and passable cover. */
    private Spot shelter(Navigation nav,Builder b,int index,Match m) {
        double best=48;
        Spot target=null;
        for(var site:shelters) {
            if(!site.complete || site.health<=0)continue;
            var plan=site.plan;
            if(!plan.kind().cut() && plan.kind()!=Blueprint.Kind.BUNKER && plan.kind()!=Blueprint.Kind.FORT)continue;
            if(Math.hypot(plan.x()-b.x,plan.z()-b.z)>best+8)continue;
            for(int x=plan.minX();x<=plan.maxX();x++)for(int z=plan.minZ();z<=plan.maxZ();z++) {
                double u=x+.5,v=z+.5;
                double d=Math.hypot(u-b.x,v-b.z);
                if(d>=best)continue;
                int y=plan.kind().cut()?nav.floor(u,plan.feet(x,z)-2,v):plan.feet();
                if(y<=0 || !nav.fits(u,y,v,.30,2) || danger(m,x,z)
                        || m.campaign.withdrawal().closed(x,z))continue;
                boolean taken=false;
                for(int k=0;k<index;k++)if(Math.hypot(crew.get(k).x-u,crew.get(k).z-v)<.8){taken=true;break;}
                if(!taken){best=d;target=new Spot(u,y,v);}
            }
        }
        return target;
    }
    /** Work from solid ground behind a trench, or from the nearest reachable side of a building. */
    private Spot stand(Navigation nav,Blueprint plan,Cell active,Builder b,int approach) {
        double best=Double.POSITIVE_INFINITY;
        Spot target=null;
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
            if(cost>=best)continue;
            int y=nav.floor(u,nav.map().feet(x,z),v);
            if(y<=0 || Math.abs(y-plan.feet())>2 || !nav.fits(u,y,v,.30,2))continue;
            boolean shared=false;
            for(int i:assigned) {
                var other=crew.get(i);
                if(other!=b && Math.hypot(other.x-u,other.z-v)<.72){shared=true;break;}
            }
            if(!shared){best=cost;target=new Spot(u,y,v);}
        }
        return target;
    }

    private boolean move(Builder b,int index,Navigation nav,Spot goal,double speed) {
        var next=nav.step(-1L-index,b.x,b.y,b.z,goal.x,goal.y,goal.z,speed,"worker");
        double dx=next.x()-b.x,dz=next.z()-b.z;
        if(Math.hypot(dx,dz)<.001 && Math.abs(next.y()-b.y)<.001 && !next.arrived()) {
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
            if(assigned.contains(i) || carrying.containsKey(i) || fleeing.contains(i))continue;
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
        if(load.delayed(m.time())) {job.status=ru("lastbahmut.01.crew.detour");return;}
        var stores=m.campaign.logistics();
        if (!load.picked() && !stores.supplied(load.depot())) {
            job.status=ru("lastbahmut.01.crew.access", load.depot());
            return;
        }
        int i=load.carrier()>=0?load.carrier():candidate(job.id,load.x(),load.z());
        if(fleeing.contains(i)) {job.status=ru("lastbahmut.01.crew.alarm");return;}
        if(i<0 || assigned.contains(i)) {job.status=ru("lastbahmut.01.crew.foreman");return;}
        var b=crew.get(i);
        var nav=m.campaign.navigation();
        Spot target=job.road==null?stand(nav,plan,cell,b,load.approach())
                :approach(nav,b,job.road.x(),job.road.z());
        if(target==null) {job.status=ru("lastbahmut.01.crew.approach");return;}
        var step=load.step(nav,i,b.x,b.y,b.z,target.x,target.y,target.z,true);
        if(step.loaded() && !ru.lastbahmut.engineering.ConstructionStock.issue(stores,job,job.cost+job.steel))
            throw new IllegalStateException(ru("lastbahmut.01.crew.porter_error"));
        if(step.loaded())carrying.put(i,job);
        b.face(step.x()-b.x,step.z()-b.z);
        b.x=step.x(); b.y=step.y(); b.z=step.z();
        if(step.moving() || load.handling() || b.job!=job.id) b.stalled=0;
        else b.stalled++;
        assigned.add(i);
        b.job=job.id;
        b.phase(level,step.loaded()?(step.moving()?"carry":"hold"):(step.moving()?"fetch":"idle"));
        job.status=step.status();
        if(step.delivered()) {
            job.unload(job.issued-job.unloaded,b.x,b.y,b.z);
            carrying.remove(i);
            b.phase(level,"idle");
        } else if(b.stalled>=24) {
            job.status=ru("lastbahmut.01.crew.blocked_load", load.status());
            load.blocked(m.time());
            carrying.remove(i);
            assigned.remove(i);
            b.stalled=0;
            b.phase(level,"idle");
        }
    }

    /** Roads are three blocks wide. Keep workers on a free edge, away from the paving. */
    private Spot approach(Navigation nav,Builder worker,int x,int z) {
        Spot target=null;
        double best=Double.POSITIVE_INFINITY;
        int feet=nav.map().feet(x,z);
        for(int dx=-3;dx<=3;dx++)for(int dz=-3;dz<=3;dz++) {
            int radius=Math.max(Math.abs(dx),Math.abs(dz));
            if(radius<3)continue;
            double u=x+dx+.5,v=z+dz+.5;
            double score=Math.hypot(worker.x-u,worker.z-v)+Math.hypot(dx,dz)*.4;
            if(score>=best)continue;
            int y=nav.floor(u,feet,v);
            if(y<=0 || !nav.fits(u,y,v,.30,2))continue;
            best=score;
            target=new Spot(u,y,v);
        }
        return target;
    }

    /** At most one crew member may advance a given section per tick. */
    int reach(ServerLevel level,Match m,TerrainWorks.Task task,int job) {
        var nav=m.campaign.navigation();
        int i=candidate(job,task.x(),task.z());
        if(i<0)return -1;
        Builder b=crew.get(i);
        // ClearanceSite has already selected the exact approach to the next block.
        var target=task.id()>0?approach(nav,b,task.x(),task.z()):new Spot(task.x()+.5,task.y(),task.z()+.5);
        if(b.job!=job)b.stalled=0;
        if(target==null || b.stalled>=60) {
            defer(i,task.x(),task.z(),m.time());
            return -1;
        }
        assigned.add(i);
        b.job=job;
        if(!target.reached(b,nav)) {
            b.phase(level,move(b,i,nav,target,.18)?"walk":"idle");
            return -2;
        }
        var block=task.id()<0?m.s.works.terrain.clearance.target(-task.id()):null;
        int x=block==null?task.x():block.x(),z=block==null?task.z():block.z();
        int y=block==null?task.y()-1:block.y();
        b.face(x+.5-b.x,z+.5-b.z);
        b.phase(level,task.digging()?"dig":"build");
        if(Math.floorMod(level.getGameTime()-b.started,20)==12)
            level.playSound(null,new BlockPos(x,y,z),task.digging()
                    ?net.minecraft.sounds.SoundEvents.GRAVEL_HIT:net.minecraft.sounds.SoundEvents.STONE_HIT,
                    net.minecraft.sounds.SoundSource.BLOCKS,.58f,1.05f);
        return i;
    }

    boolean assign(ServerLevel level,int job,Blueprint plan,Cell cell,boolean digging,List<String> workers,Match m) {
        if(recalled || crew.isEmpty() || assigned.size()==crew.size() || workers.size()>=3)return false;
        int candidate=candidate(job,cell.x(),cell.z());
        if(candidate<0)return false;
        Builder b=crew.get(candidate);
        var nav=m.campaign.navigation();
        Spot target=stand(nav,plan,cell,b,0);
        if(target==null)return false;
        assigned.add(candidate);
        b.job=job;
        double distance=Math.hypot(target.x-b.x,target.z-b.z);
        boolean close=target.reached(b,nav)
                || distance<=1.55 && Math.hypot(cell.x()+.5-b.x,cell.z()+.5-b.z)<=2.65
                && !plan.covers((int)b.x,(int)b.z) && Math.abs(b.y-plan.feet())<1.5
                && nav.clear(b.x,b.y,b.z,target.x,target.y,target.z,.30,2);
        if(!close) {
            boolean moving=move(b,candidate,nav,target,.18);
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
        transport.construction(level,wagon);
        var home=m.map.spawn(true);
        var nav=m.campaign.navigation();
        for(int i=0;i<crew.size();i++){
            var b=crew.get(i);
            if(!assigned.contains(i)){
                b.job=0;
                boolean flee=fleeing.contains(i);
                boolean wait=wagon.running();
                Spot cover=(wait || flee)?shelter(nav,b,i,m):null;
                if(cover!=null) {
                    if(!cover.reached(b,nav))move(b,i,nav,cover,.35);
                    b.phase(level,"shelter");
                } else {
                    boolean moving=flee && move(b,i,nav,new Spot(home.x()+.5,home.y(),home.z()+.5),.4);
                    b.phase(level,moving?"run":wait?"wait":"idle");
                }
            }
            var actor=actors.get(i);
            boolean riding=wagon.aboard(i);
            if(!riding && !nav.canProject("worker",b.x,b.y,b.z)){
                if(actor!=null)actors.remove(i).discard();
                int feet=nav.floor(b.x,b.y,b.z);
                if(feet>0 && nav.fits(b.x,feet,b.z,.30,2)) {
                    var job=carrying.get(i);
                    if(job!=null && job.delivery!=null)job.delivery.release();
                    b.y=feet;
                }
                continue;
            }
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
            double angle=Math.toRadians(b.yaw),side=(i%2==0?-.44:.44),along=(i/2)*.82-1.23;
            if(riding)actor.teleportTo(b.x+side*Math.cos(angle)-along*Math.sin(angle),b.y+1,
                    b.z+side*Math.sin(angle)+along*Math.cos(angle));
            else actor.teleportTo(b.x,b.y,b.z);
            actor.setYRot(b.yaw);actor.setYBodyRot(b.yaw);actor.setYHeadRot(b.yaw);
            String data="lastbahmut:builder:"+i+":"+b.phase+":"+b.started;
            if(actor.getCustomName()==null || !data.equals(actor.getCustomName().getStyle().getInsertion())
                    || !label(b).getContents().equals(actor.getCustomName().getContents())) {
                actor.setCustomName(label(b).withStyle(s->s.withInsertion(data)));
                var tool="dig".equals(b.phase)?Items.IRON_SHOVEL:"build".equals(b.phase)?Items.IRON_AXE:null;
                actor.setItemSlot(EquipmentSlot.MAINHAND,tool==null?ItemStack.EMPTY:new ItemStack(tool));
            }
        }
    }

    private static net.minecraft.network.chat.MutableComponent label(Builder b){
        if("shelter".equals(b.phase))return Component.translatable("lastbahmut.01.crew.sheltered");
        if("wait".equals(b.phase))return Component.translatable("lastbahmut.01.crew.waiting");
        if(b.job==0)return Component.translatable("lastbahmut.01.crew.builder");
        String key=switch(b.phase) {
            case "fetch" -> "lastbahmut.01.crew.fetch";
            case "carry","hold" -> "lastbahmut.01.crew.carry";
            default -> b.job<0?"lastbahmut.01.crew.clearance":"lastbahmut.01.crew.working";
        };
        return Component.translatable(key,Math.abs(b.job));
    }
}
