package ru.lastbahmut.platform;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Block;
import ru.lastbahmut.api.Board;
import ru.lastbahmut.engineering.Shell;
import ru.lastbahmut.maps.BattleMap;
import ru.lastbahmut.maps.MapPlan;
import ru.lastbahmut.platform.map.MapBuilder;
import ru.lastbahmut.siege.BattleDamage;
import ru.lastbahmut.siege.FixedFort;
import static ru.lastbahmut.maps.TerrainText.ru;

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
            if (marks.size()<180) marks.add(new Board.Mark(at.x(),at.z(),ru("lastbahmut.01.bunker.mark",hp),0xffde9d57,"work"));
        });
    }

    private static void build(ServerLevel level,List<MapPlan.Change> changes) {
        for (var c : changes.stream().sorted(Comparator.comparingInt(MapPlan.Change::y)).toList()) {
            Battlefield.write(level,new BlockPos(c.x(),c.y(),c.z()),MapBuilder.state(c.tile()),
                    Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SUPPRESS_DROPS);
        }
    }

    void hit(ServerLevel level,Match m,Shell.Position at,int amount) {
        String id=SiegeZones.bunker(m.map,at);
        if (id==null || amount<=0) return;
        int old=health.getOrDefault(id,FixedFort.MAX);
        if (old==0) return;
        int rest=Math.max(0,old-amount);
        if(!matches(level,m.map,id,old,rest))return;
        health.put(id,rest);
        m.campaign.navigation().bunkers(health);
        if (rest==0) jobs.removeIf(r -> r.id.equals(id));
        build(level,MapPlan.bunkerChanges(m.map,id,old,rest));
        var p=m.map.point(id);
        m.note(rest==0?ru("lastbahmut.01.bunker.destroyed",p.x(),p.z())
                :ru("lastbahmut.01.bunker.damaged",p.x(),p.z(),rest));
    }

    String assign(ServerPlayer p,Match m,BattleDamage ledger) {
        String worker=Match.id(p);
        if (m.s.terrain.impacts.busy(worker) || jobs.stream().anyMatch(j -> j.worker.equals(worker)) || ledger.repairs().stream().anyMatch(j -> j.worker().equals(worker)))
            return SiegeTerrain.reply(p,"lastbahmut.01.siege.busy");
        String id=FixedFort.nearest(m.map,p.getX(),p.getZ());
        if (id==null || !health.containsKey(id)) return null;
        var pos=m.map.point(id);
        if (p.distanceToSqr(pos.x()+.5,pos.y(),pos.z()+.5)>64) return SiegeTerrain.reply(p,"lastbahmut.01.bunker.near");
        if (!m.campaign.friendlyAt(pos.x(),pos.z())) return SiegeTerrain.reply(p,"lastbahmut.01.bunker.control");
        if (jobs.stream().anyMatch(j -> j.id.equals(id))) return SiegeTerrain.reply(p,"lastbahmut.01.bunker.assigned");
        boolean rebuild=health.get(id)==0;
        if (m.campaign.materials()<(rebuild?60:1) || rebuild && m.campaign.reinforced()<20)
            return rebuild ? SiegeTerrain.reply(p,"lastbahmut.01.bunker.materials") : SiegeTerrain.reply(p,"lastbahmut.01.siege.material");
        jobs.add(new Repair(id,worker,m.time()+(rebuild?1800:200),rebuild));
        return rebuild ? SiegeTerrain.reply(p,"lastbahmut.01.bunker.rebuild") : SiegeTerrain.reply(p,"lastbahmut.01.bunker.repair");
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
                    || worker.distanceToSqr(p.x()+.5,p.y(),p.z()+.5)>64 || member==null || !member.role().equals("engineer")
                    || member.down>0 || member.respawn>0 || !m.campaign.friendlyAt(p.x(),p.z())) {
                it.remove();
                if (worker!=null) worker.displayClientMessage(Component.translatable("lastbahmut.01.bunker.interrupt"),true);
                continue;
            }
            if (m.time()<job.until) {
                if (m.time()%20==0) worker.displayClientMessage(Component.translatable("lastbahmut.01.bunker.progress",
                        Math.ceilDiv(job.until-m.time(),20)),true);
                continue;
            }
            if (!SiegeTerrain.ready(level,p.x(),p.z(),8)) continue;
            int old=health.get(job.id), restored=job.rebuild ? FixedFort.MAX : Math.min(old+100,FixedFort.MAX);
            var cells=MapPlan.bunkerChanges(arena,job.id,old,restored);
            if (!canRepair(level,m,job.id,old,restored,cells)) {
                if (m.time()%20==0) worker.displayClientMessage(Component.translatable("lastbahmut.01.bunker.occupied"),true);
                continue;
            }
            it.remove();
            if (!m.campaign.fundWork(job.rebuild?60:1,job.rebuild?20:0)) {
                worker.displayClientMessage(Component.translatable("lastbahmut.01.siege.material"),true);
                continue;
            }
            build(level,cells);
            if (restored==FixedFort.MAX) health.remove(job.id);
            else health.put(job.id,restored);
            m.campaign.navigation().bunkers(health);
            m.note(ru("lastbahmut.01.bunker.repaired",restored));
            m.s.revision++;
        }
    }

    /** Reversing the template diff yields exactly the states that this operation owns. */
    private static boolean matches(ServerLevel level,BattleMap map,String id,int old,int next) {
        for(var c:MapPlan.bunkerChanges(map,id,next,old))
            if(!Battlefield.matches(level,new BlockPos(c.x(),c.y(),c.z()),MapBuilder.state(c.tile())))return false;
        return true;
    }

    private static boolean canRepair(ServerLevel level,Match m,String id,int old,int next,List<MapPlan.Change> cells) {
        if(!matches(level,m.map,id,old,next))return false;
        var positions=cells.stream().filter(c->c.tile()!=MapPlan.Tile.AIR)
                .map(c->new BlockPos(c.x(),c.y(),c.z())).toList();
        var fill=new HashSet<>(positions);
        int floor=m.map.point(id).y();
        // A roof may span the courtyard. The foundation and wall bases must bear on
        // solid ground or on a foundation being reinstated by this very operation.
        for(var pos:positions)if(pos.getY()<=floor && !fill.contains(pos.below())
                && !SiegeTerrain.support(level,pos.below(),Direction.UP))return false;
        return !SiegeTerrain.occupied(level,m,positions,false);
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
            if(!canRepair(level,m,id,old,restored,cells))continue;
            if(!c.fundWork(1,0))continue;
            build(level,cells);
            if(restored==FixedFort.MAX)health.remove(id);
            else health.put(id,restored);
            c.navigation().bunkers(health);
            m.note(ru("lastbahmut.01.bunker.squad",restored));
            m.s.revision++;
        }
    }
}
