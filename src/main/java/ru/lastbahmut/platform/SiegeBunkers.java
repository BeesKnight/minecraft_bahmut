package ru.lastbahmut.platform;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.phys.AABB;
import ru.lastbahmut.api.Board;
import ru.lastbahmut.engineering.Shell;
import ru.lastbahmut.maps.BattleMap;
import ru.lastbahmut.maps.MapPlan;
import ru.lastbahmut.platform.map.MapBuilder;
import ru.lastbahmut.siege.BattleDamage;
import ru.lastbahmut.siege.FixedFort;

/** Prebuilt map bunkers have no FieldWorks job index. Store damage against the stable map ID. */
final class SiegeBunkers {
    private record Repair(String id,String worker,long until,boolean rebuild) {}
    private final Map<String,Integer> health=new LinkedHashMap<>();
    private final List<Repair> jobs=new ArrayList<>();
    private transient BattleMap arena;

    void validate(Match m,long now) {
        arena=m.map;
        for (var entry : health.entrySet())
            if (!FixedFort.IDS.contains(entry.getKey()) || !arena.points().containsKey(entry.getKey())
                    || entry.getValue()<0 || entry.getValue()>=FixedFort.MAX)
                throw new IllegalArgumentException("Повреждён реестр фортов.");
        var ids=new HashSet<String>();
        var workers=new HashSet<String>();
        for (var job : jobs) {
            UUID.fromString(job.worker);
            if (!ids.add(job.id) || !workers.add(job.worker) || !health.containsKey(job.id)
                    || job.rebuild!=(health.get(job.id)==0) || job.until<0 || job.until>now+1800)
                throw new IllegalArgumentException("Повреждён реестр ремонта фортов.");
        }
        if (m.campaign!=null) m.campaign.navigation().bunkers(health);
    }

    boolean near(Match m,int x,int z) {
        String id=FixedFort.nearest(m.map,x,z);
        return id!=null && health.getOrDefault(id,FixedFort.MAX)>0;
    }

    void marks(List<Board.Mark> marks) {
        if (arena==null) return;
        health.forEach((id,hp) -> {
            var at=arena.point(id);
            if (marks.size()<180) marks.add(new Board.Mark(at.x(),at.z(),"Бункер "+hp+"/1000",0xffde9d57,"work"));
        });
    }

    private static void build(ServerLevel level,List<MapPlan.Change> changes) {
        for (var c : changes) {
            Battlefield.write(level,new BlockPos(c.x(),c.y(),c.z()),MapBuilder.state(c.tile()),
                    Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SUPPRESS_DROPS);
        }
    }

    void hit(ServerLevel level,Match m,Shell.Position at,int amount) {
        String id=FixedFort.nearest(m.map,at.x(),at.z());
        if (id==null || at.y()>70) return;
        int old=health.getOrDefault(id,FixedFort.MAX);
        if (old==0) return;
        int rest=Math.max(0,old-amount);
        health.put(id,rest);
        m.campaign.navigation().bunkers(health);
        if (rest==0) jobs.removeIf(r -> r.id.equals(id));
        build(level,MapPlan.bunkerChanges(m.map,id,old,rest));
        var p=m.map.point(id);
        m.note("Бункер "+p.x()+" "+p.z()+" • "+(rest==0?"уничтожен":rest+"/1000"));
    }

    String assign(ServerPlayer p,Match m,BattleDamage ledger) {
        String worker=Match.id(p);
        if (jobs.stream().anyMatch(j -> j.worker.equals(worker)) || ledger.repairs().stream().anyMatch(j -> j.worker().equals(worker)))
            return "Вы уже занимаетесь ремонтом.";
        String id=FixedFort.nearest(m.map,p.getX(),p.getZ());
        if (id==null || !health.containsKey(id)) return null;
        var pos=m.map.point(id);
        if (p.distanceToSqr(pos.x()+.5,64,pos.z()+.5)>64) return "Подойдите к центру бункера на 8 блоков.";
        if (!m.campaign.friendlyAt(pos.x(),pos.z())) return "Сначала верните контроль и снабжение бункера.";
        if (jobs.stream().anyMatch(j -> j.id.equals(id))) return "Инженер уже восстанавливает бункер.";
        boolean rebuild=health.get(id)==0;
        if (m.campaign.materials()<(rebuild?60:1) || rebuild && m.campaign.reinforced()<20)
            return rebuild ? "Для отстройки нужны 60 обычных и 20 усиленных материалов." : "Не хватает материала.";
        jobs.add(new Repair(id,worker,m.time()+(rebuild?1800:200),rebuild));
        return rebuild ? "Отстройка бункера займёт 90 с." : "Ремонт бункера • 100 прочности за 10 с.";
    }

    void tick(ServerLevel level,Match m) {
        arena=m.map;
        if(m.time()>0 && m.time()%200==0 && m.campaign!=null && !health.isEmpty()) engineers(level,m);
        if (jobs.isEmpty()) return;
        for (var it=jobs.iterator();it.hasNext();) {
            var job=it.next();
            var p=arena.point(job.id);
            var worker=level.getServer().getPlayerList().getPlayer(UUID.fromString(job.worker));
            var member=m.s.team.get(job.worker);
            if (worker==null || worker.serverLevel()!=level || !worker.isAlive() || worker.isSpectator()
                    || worker.distanceToSqr(p.x()+.5,64,p.z()+.5)>64 || member==null || !member.role().equals("engineer")
                    || member.down>0 || member.respawn>0 || !m.campaign.friendlyAt(p.x(),p.z())) {
                it.remove();
                if (worker!=null) worker.displayClientMessage(Component.literal("Ремонт бункера прерван."),true);
                continue;
            }
            if (m.time()<job.until) {
                if (m.time()%20==0) worker.displayClientMessage(Component.literal("Бункер · "
                        +Math.ceilDiv(job.until-m.time(),20)+" с"),true);
                continue;
            }
            if (!SiegeTerrain.ready(level,p.x(),p.z(),8)) continue;
            int old=health.get(job.id), restored=job.rebuild ? FixedFort.MAX : Math.min(old+100,FixedFort.MAX);
            var cells=MapPlan.bunkerChanges(arena,job.id,old,restored);
            var box=new AABB(p.x()-7,64,p.z()-6,p.x()+8,74,p.z()+7);
            var occupants=level.getEntitiesOfClass(LivingEntity.class,box,e -> e.isAlive() && !e.isSpectator());
            if (occupants.stream().anyMatch(e -> cells.stream().anyMatch(c ->
                    e.getBoundingBox().intersects(new AABB(new BlockPos(c.x(),c.y(),c.z())))))) {
                if (m.time()%20==0) worker.displayClientMessage(Component.literal("Освободите пролом и крышу."),true);
                continue;
            }
            it.remove();
            if (!m.campaign.fundWork(job.rebuild?60:1,job.rebuild?20:0)) {
                worker.displayClientMessage(Component.literal("Недостаточно материалов для бункера."),true);
                continue;
            }
            build(level,cells);
            if (restored==FixedFort.MAX) health.remove(job.id);
            else health.put(job.id,restored);
            m.campaign.navigation().bunkers(health);
            m.note("Бункер восстановлен до "+restored+"/1000.");
            m.s.revision++;
        }
    }

    /** A player repair reserves its objective. Never close a breach on a unit, including a virtual one. */
    private void engineers(ServerLevel level,Match m) {
        for(String id:List.copyOf(health.keySet())) {
            int old=health.get(id);
            if(old==0 || jobs.stream().anyMatch(j->j.id.equals(id)))continue;
            var p=arena.point(id);
            var c=m.campaign;
            if(c.withdrawal().closed(p.x(),p.z()) || !c.friendlyAt(p.x(),p.z()) || !c.engineeringAt(p.x(),p.z())
                    || !SiegeTerrain.ready(level,p.x(),p.z(),8)) continue;
            int restored=Math.min(old+100,FixedFort.MAX);
            var cells=MapPlan.bunkerChanges(arena,id,old,restored);
            var area=new AABB(p.x()-7,64,p.z()-6,p.x()+8,74,p.z()+7);
            var occupants=level.getEntitiesOfClass(LivingEntity.class,area,e->e.isAlive() && !e.isSpectator());
            if(occupants.stream().anyMatch(e->cells.stream().anyMatch(b->
                    e.getBoundingBox().intersects(new AABB(new BlockPos(b.x(),b.y(),b.z())))))) continue;
            if(c.units().stream().anyMatch(u->cells.stream().anyMatch(b->b.y()<66
                    && Math.abs(u.x()-b.x()-.5)<.81 && Math.abs(u.z()-b.z()-.5)<.81))) continue;
            if(!c.fundWork(1,0))continue;
            build(level,cells);
            if(restored==FixedFort.MAX)health.remove(id);
            else health.put(id,restored);
            c.navigation().bunkers(health);
            m.note("Инженер отряда восстановил бункер до "+restored+"/1000.");
            m.s.revision++;
        }
    }
}
