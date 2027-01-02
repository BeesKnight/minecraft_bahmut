package ru.lastbahmut.platform;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import ru.lastbahmut.engineering.Blueprint;
import ru.lastbahmut.engineering.Shell;
import ru.lastbahmut.platform.map.MapBuilder;
import ru.lastbahmut.siege.BattleDamage;
import ru.lastbahmut.siege.BattleDamage.Cell;
import ru.lastbahmut.siege.BattleDamage.Damage;
import ru.lastbahmut.siege.BattleDamage.Surface;
import ru.lastbahmut.siege.FireControl.Round;
import ru.lastbahmut.maps.MapPlan;
import ru.lastbahmut.maps.relief.Relief;
import ru.lastbahmut.maps.TerrainText;
import static ru.lastbahmut.maps.TerrainText.ru;

/** Project registered structures, road damage and natural terrain cuts. A shell never starts a vanilla explosion. */
final class SiegeTerrain {
    private static final int WRITE = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SUPPRESS_DROPS;
    private static final TicketType<ChunkPos> FLIGHT = TicketType.create("lastbahmut_shell",
            Comparator.comparingLong(ChunkPos::toLong),60);
    private SiegeTerrain() {}

    /** Poll first. Never synchronously generate a chunk in the projectile loop. */
    static boolean ready(ServerLevel level, double x, double z, int radius) {
        var source=level.getChunkSource();
        boolean ready=true;
        for (int cx=((int)x-radius)>>4; cx<=((int)x+radius)>>4; cx++)
            for (int cz=((int)z-radius)>>4; cz<=((int)z+radius)>>4; cz++) {
                if (source.getChunkNow(cx,cz)!=null) continue;
                ChunkPos chunk = new ChunkPos(cx,cz);
                source.addRegionTicket(FLIGHT,chunk,0,chunk);
                ready=false;
            }
        return ready;
    }

    static boolean deploy(ServerLevel level, Blueprint gun, boolean intact) {
        if (!ready(level,gun.x(),gun.z(),2)) return false;
        for (var c : gun.cells(intact ? gun.kind().maxHealth : 0)) {
            var pos = new BlockPos(c.x(),c.y(),c.z());
            var previous=level.getBlockState(pos);
            if (intact && FieldBlocks.part(previous)==null && !previous.isAir() && !previous.canBeReplaced()
                    && !previous.is(Blocks.SPRUCE_PLANKS) && !previous.is(Blocks.IRON_BLOCK)
                    && !previous.is(Blocks.POLISHED_DEEPSLATE)) return false;
        }
        for (var c : gun.cells(intact ? gun.kind().maxHealth : 0)) {
            Battlefield.write(level,new BlockPos(c.x(),c.y(),c.z()),FieldBlocks.state(c),WRITE);
        }
        return true;
    }

    private static Block original(Surface type) {
        return switch (type) {
            case ROAD -> Blocks.PACKED_MUD;
            case RUT -> Blocks.COARSE_DIRT;
            case COBBLESTONE -> Blocks.COBBLESTONE;
            case STONE_BRICKS -> Blocks.STONE_BRICKS;
            case DEEPSLATE -> Blocks.DEEPSLATE_BRICKS;
            case COBBLED_DEEPSLATE -> Blocks.COBBLED_DEEPSLATE;
            case BARS -> Blocks.IRON_BARS;
        };
    }

    private static Cell capture(ServerLevel level,int x,int y,int z,boolean road) {
        var block = level.getBlockState(new BlockPos(x,y,z));
        for (Surface type : Surface.values()) {
            if ((type==Surface.ROAD || type==Surface.RUT)!=road) continue;
            if (block.is(original(type))) return new Cell(x,y,z,type);
        }
        return null;
    }

    private static BlockState ground(Match m,MapPlan.Change c) {
        if(c.tile()==MapPlan.Tile.DIRT && c.y()==Relief.DATUM-1 && !m.map.id().equals("long"))
            return Blocks.GRASS_BLOCK.defaultBlockState();
        return MapBuilder.state(c.tile());
    }

    static void strike(ServerLevel level,Match m,BattleDamage ledger,Shell.Position at,Round round) {
        if (round==Round.SMOKE || !(at.x()>=0 && at.z()>=0 && at.x()<m.map.width() && at.z()<m.map.length()))return;
        if (BattleDamage.bridge(m.map,at.x(),at.y(),at.z())) {
            if (!m.s.broken) {
                MapBuilder.setBridge(level,m.map,false);
                m.s.broken=true;
                m.campaign.bridge(false);
                m.note(ru("lastbahmut.01.siege.bridge"));
            }
            return;
        }
        int x=(int)at.x(), z=(int)at.z();
        var gate=BattleDamage.gate(m.map,at.x(),at.y(),at.z());
        var cells = new ArrayList<Cell>();
        if (gate!=null) {
            // The central arch already admits convoys. Open a second passage through the struck tower.
            x=gate.x()+gate.side()*7;
            z=gate.z();
            int floor=m.map.feet(gate.x(),z);
            for (int dx=6; dx<=9; dx++) for (int dz=-3; dz<=3; dz++) {
                if (dx!=6 && Math.abs(dz)!=3) continue;
                for (int y=floor; y<=floor+2; y++) {
                    Cell cell=capture(level,gate.x()+gate.side()*dx,y,z+dz,false);
                    if (cell!=null) cells.add(cell);
                }
            }
            for (int dx=1; dx<=5; dx++) {
                Cell cell=capture(level,gate.x()+gate.side()*dx,floor+5,z,false);
                if (cell!=null && cell.original()==Surface.BARS) cells.add(cell);
            }
        } else {
            if (Math.abs(at.y()-m.map.feet(x,z))>2)return;
            int radius=round==Round.SIEGE ? 3 : 2;
            if(TerrainWorks.damage(level,m,x,z,radius))return;
            // BattleDamage owns the original level carriageways. New grades and open fields
            // use the excavation ledger so all layers of a stepped crater can be restored.
            if(m.map.feet(x,z)!=Relief.DATUM || !BattleDamage.road(m.map,x,z)) {
                var hole=m.s.terrain.impacts.excavate(m.map,x,z,radius,c->Battlefield.matches(level,
                        new BlockPos(c.x(),c.y(),c.z()),ground(m,c)));
                if(hole==null)return;
                for(var c:hole.removed())
                    Battlefield.write(level,new BlockPos(c.x(),c.y(),c.z()),Blocks.AIR.defaultBlockState(),WRITE);
                update(m,ledger);
                m.note(ru("lastbahmut.01.siege.hole",x,z));
                return;
            }
            for (int dx=-radius; dx<=radius; dx++) for (int dz=-radius; dz<=radius; dz++) {
                if (dx*dx+dz*dz>radius*radius || !BattleDamage.road(m.map,x+dx,z+dz)
                        || m.map.feet(x+dx,z+dz)!=Relief.DATUM) continue;
                BlockPos pos=new BlockPos(x+dx,Relief.DATUM-1,z+dz);
                if (!level.getBlockState(pos.above()).isAir() || !level.getBlockState(pos.below()).isSolidRender(level,pos.below()))
                    continue;
                Cell cell=capture(level,x+dx,pos.getY(),z+dz,true);
                if (cell!=null) cells.add(cell);
            }
        }
        if (!ledger.mark(x,z,gate!=null,cells)) return;
        for (var c : cells)
            Battlefield.write(level,new BlockPos(c.x(),c.y(),c.z()),Blocks.AIR.defaultBlockState(),WRITE);
        update(m,ledger);
        m.note(ru(gate!=null ? "lastbahmut.01.siege.breach":"lastbahmut.01.siege.road",x,z));
    }

    private static void update(Match m,BattleDamage ledger) {
        m.s.terrain.impacts.changed(ledger);
        m.campaign.navigation().changes("craters",m.s.terrain.craters());
    }

    static String reply(ServerPlayer player,String key) {
        return TerrainText.format(player.clientInformation().language(),key);
    }

    static String assign(ServerPlayer p,Match m,BattleDamage damage) {
        String id=Match.id(p);
        boolean duty=!m.s.team.get(id).role().equals("engineer");
        Damage nearest=damage.damage().stream().filter(d -> nearby(p,m,d.x(),d.z()))
                .min(Comparator.comparingDouble(d -> d.distance2(p.getX(),p.getZ()))).orElse(null);
        var impacts=m.s.terrain.impacts;
        var hole=impacts.holes().stream().filter(h->nearby(p,m,h.x(),h.z()))
                .min(Comparator.comparingDouble(h->h.distance2(p.getX(),p.getZ()))).orElse(null);
        if (nearest==null && hole==null) return reply(p,"lastbahmut.01.siege.near");
        boolean digging=hole!=null && (nearest==null
                || hole.distance2(p.getX(),p.getZ())<nearest.distance2(p.getX(),p.getZ()));
        if (m.campaign.materials()<1 && (digging || !prepaidGate(m,nearest)))
            return reply(p,"lastbahmut.01.siege.material");
        if (impacts.busy(id) || damage.repairs().stream().anyMatch(r->r.worker().equals(id)))
            return reply(p,"lastbahmut.01.siege.busy");
        if (digging) {
            if(duty)return reply(p,"lastbahmut.01.siege.engineer");
            if(!impacts.assign(hole,id,m.time()))return reply(p,"lastbahmut.01.siege.assigned");
            return reply(p,"lastbahmut.01.siege.restore");
        }
        var task=damage.assign(nearest.id(),id,m.time(),duty);
        if(duty) {
            if(!m.campaign.hireWorkers(1)) {
                damage.interrupt(task);
                return reply(p,"lastbahmut.01.siege.reserve");
            }
            return reply(p,"lastbahmut.01.siege.duty");
        }
        return reply(p,"lastbahmut.01.siege.restore");
    }

    private static boolean humanGate(Match m,Damage d) {
        return d.gate() && Math.abs(d.z()-m.map.spawn(true).z())<=38;
    }

    private static boolean prepaidGate(Match m,Damage d) {
        return humanGate(m,d) && m.campaign.settlement().prepaidGate(d.id());
    }

    private static boolean nearby(ServerPlayer p,Match m,int x,int z) {
        return p.distanceToSqr(x+.5,m.map.feet(x,z),z+.5)<=64 && p.isAlive() && !p.isSpectator();
    }

    private static void fill(ServerLevel level,Match m,BattleDamage damage) {
        var impacts=m.s.terrain.impacts;
        if(!impacts.attached()) {
            impacts.restore(m.map,m.time(),damage);
            m.campaign.navigation().changes("craters",impacts.overlay());
        }
        for(var hole:impacts.holes()) {
            if(hole.engineer().isEmpty())continue;
            var worker=level.getServer().getPlayerList().getPlayer(UUID.fromString(hole.engineer()));
            var member=m.s.team.get(hole.engineer());
            if(worker==null || worker.serverLevel()!=level || member==null || !member.role().equals("engineer")
                    || member.down>0 || member.respawn>0 || !nearby(worker,m,hole.x(),hole.z())) {
                impacts.interrupt(hole);
                if(worker!=null)worker.displayClientMessage(Component.translatable("lastbahmut.01.siege.interrupt"),true);
                continue;
            }
            if(m.time()<hole.due()) {
                if(m.time()%10==0)worker.displayClientMessage(Component.translatable("lastbahmut.01.siege.progress",
                        Math.ceilDiv(hole.due()-m.time(),20)),true);
                continue;
            }
            if(!ready(level,hole.x(),hole.z(),4))continue;
            if(occupied(level,m,hole.removed().stream().map(c->new BlockPos(c.x(),c.y(),c.z())).toList(),true)) {
                if(m.time()%20==0)worker.displayClientMessage(Component.translatable("lastbahmut.01.siege.occupied"),true);
                continue;
            }
            if(!m.campaign.spendMaterial(1)) {
                impacts.interrupt(hole);
                worker.displayClientMessage(Component.translatable("lastbahmut.01.siege.material"),true);
                continue;
            }
            if(!impacts.finish(hole,m.time()))throw new IllegalStateException("Duplicate crater repair");
            for(var c:hole.removed())
                Battlefield.write(level,new BlockPos(c.x(),c.y(),c.z()),ground(m,c),WRITE);
            update(m,damage);
            m.note(ru("lastbahmut.01.siege.filled",hole.x(),hole.z()));
            m.s.revision++;
        }
    }

    static void repair(ServerLevel level,Match m,BattleDamage damage) {
        m.campaign.navigation().clouds(damage.clouds());
        fill(level,m,damage);
        for (var task : damage.repairs()) {
            var d=damage.damage(task.damage());
            var worker=level.getServer().getPlayerList().getPlayer(UUID.fromString(task.worker()));
            var member=m.s.team.get(task.worker());
            if (worker==null || worker.serverLevel()!=level || member==null || !task.duty() && !member.role().equals("engineer")
                    || member.down>0 || member.respawn>0 || !nearby(worker,m,d.x(),d.z())) {
                damage.interrupt(task);
                if(task.duty())m.campaign.releaseWorkers(1);
                if (worker!=null) worker.displayClientMessage(Component.translatable("lastbahmut.01.siege.interrupt"),true);
                continue;
            }
            if (m.time()%10==0) {
                level.sendParticles(ParticleTypes.CRIT,d.x()+.5,m.map.feet(d.x(),d.z()),d.z()+.5,4,.7,.25,.7,.01);
                worker.displayClientMessage(Component.translatable("lastbahmut.01.siege.progress",
                        Math.max(0,Math.ceilDiv(task.due()-m.time(),20))),true);
            }
            if (m.time()<task.due() || !ready(level,d.x(),d.z(),8)) continue;
            if (occupied(level,m,d)) {
                if (m.time()%20==0) worker.displayClientMessage(Component.translatable("lastbahmut.01.siege.occupied"),true);
                continue;
            }
            if (!finishManual(level,m,damage,task)) {
                damage.interrupt(task);
                if(task.duty())m.campaign.releaseWorkers(1);
                worker.displayClientMessage(Component.translatable("lastbahmut.01.siege.material"),true);
                continue;
            }
        }
        if(m.time()%20!=0 || !m.s.profile.equals("long") || m.campaign.paused())return;
        for(var d:damage.damage()) {
            if(!d.gate())continue;
            boolean human=humanGate(m,d);
            if(!human && Math.abs(d.z()-m.map.spawn(false).z())>38)continue;
            boolean clear=ready(level,d.x(),d.z(),8) && !occupied(level,m,d);
            if(!human && clear)clear=level.players().stream().noneMatch(p->p.isAlive() && !p.isSpectator()
                    && p.distanceToSqr(d.x()+.5,m.map.feet(d.x(),d.z()),d.z()+.5)<=144);
            boolean repaired=human ? m.campaign.settlement().restoreGate(damage,d.id(),clear)
                    : m.campaign.mendGate(damage,d.id(),clear);
            if(repaired) {
                restore(level,d);
                update(m,damage);
                m.s.revision++;
            }
        }
    }

    /** The caller has checked the worker, the deadline and the physical clearance. */
    static boolean finishManual(ServerLevel level,Match m,BattleDamage damage,BattleDamage.Repair task) {
        var d=damage.damage(task.damage());
        if(d==null || !damage.repairs().contains(task) || m.time()<task.due())return false;
        if(!prepaidGate(m,d) && !m.campaign.spendMaterial(1))return false;
        if(!damage.finish(task,m.time()))throw new IllegalStateException("Двойное завершение расчистки.");
        if(task.duty())m.campaign.releaseWorkers(1);
        restore(level,d);
        update(m,damage);
        m.note(ru(d.gate()?"lastbahmut.01.siege.gate_fixed":"lastbahmut.01.siege.road_fixed",d.x(),d.z()));
        m.s.revision++;
        return true;
    }

    private static void restore(ServerLevel level,Damage d) {
        for(var c:d.cells())
            Battlefield.write(level,new BlockPos(c.x(),c.y(),c.z()),original(c.original()).defaultBlockState(),WRITE);
    }

    private static boolean occupied(ServerLevel level,Match m,Damage d) {
        return occupied(level,m,d.cells().stream().map(c->new BlockPos(c.x(),c.y(),c.z())).toList(),true);
    }

    /** Snapshot each actor list once per repair, even for an entire bunker roof. */
    static boolean occupied(ServerLevel level,Match m,List<BlockPos> cells,boolean requireAir) {
        if(cells.isEmpty())return false;
        AABB area=new AABB(cells.getFirst());
        for(var pos:cells) {
            if(requireAir && !level.getBlockState(pos).isAir())return true;
            area=area.minmax(new AABB(pos));
        }
        var bodies=new ArrayList<AABB>();
        for(var e:level.getEntitiesOfClass(LivingEntity.class,area,e->!e.isSpectator() && e.isAlive()))
            bodies.add(e.getBoundingBox());
        for(var u:m.campaign.units()) {
            double x=u.x(),z=u.z();
            if(u.health()<=0 || x<area.minX-1 || x>area.maxX+1 || z<area.minZ-1 || z>area.maxZ+1)continue;
            double y=m.campaign.navigation().floor(x,z);
            double radius=switch(u.role()) { case "ravager" -> .975; case "spider" -> .7; default -> .3; };
            bodies.add(new AABB(x-radius,y==0?area.minY:y,z-radius,
                    x+radius,y==0?area.maxY:y+(radius>.8?3:2),z+radius));
        }
        for(var c:m.campaign.convoys()) {
            if(c.x()<area.minX-2 || c.x()>area.maxX+2 || c.z()<area.minZ-2 || c.z()>area.maxZ+2)continue;
            bodies.add(new AABB(c.x()-1.5,area.minY,c.z()-1.5,c.x()+1.5,area.maxY,c.z()+1.5));
        }
        for(var pos:cells) {
            var block=new AABB(pos);
            for(var body:bodies)if(body.intersects(block))return true;
        }
        return false;
    }
}
