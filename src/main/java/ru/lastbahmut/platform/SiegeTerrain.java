package ru.lastbahmut.platform;

import java.util.ArrayList;
import java.util.Comparator;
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
import net.minecraft.world.phys.AABB;
import ru.lastbahmut.engineering.Blueprint;
import ru.lastbahmut.engineering.Shell;
import ru.lastbahmut.platform.map.MapBuilder;
import ru.lastbahmut.siege.BattleDamage;
import ru.lastbahmut.siege.BattleDamage.Cell;
import ru.lastbahmut.siege.BattleDamage.Damage;
import ru.lastbahmut.siege.BattleDamage.Surface;
import ru.lastbahmut.siege.FireControl.Round;

/** Project only declared gun, span, road and gate cells. A shell never starts a vanilla explosion. */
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

    static void strike(ServerLevel level,Match m,BattleDamage ledger,Shell.Position at,Round round) {
        if (BattleDamage.bridge(m.map,at.x(),at.y(),at.z())) {
            if (!m.s.broken) {
                MapBuilder.setBridge(level,m.map,false);
                m.s.broken=true;
                m.campaign.bridge(false);
                m.note("Пролёт моста разрушен. Открыт западный объезд.");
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
            for (int dx=6; dx<=9; dx++) for (int dz=-3; dz<=3; dz++) {
                if (dx!=6 && Math.abs(dz)!=3) continue;
                for (int y=64; y<=66; y++) {
                    Cell cell=capture(level,gate.x()+gate.side()*dx,y,z+dz,false);
                    if (cell!=null) cells.add(cell);
                }
            }
            for (int dx=1; dx<=5; dx++) {
                Cell cell=capture(level,gate.x()+gate.side()*dx,69,z,false);
                if (cell!=null && cell.original()==Surface.BARS) cells.add(cell);
            }
        } else if (at.y()<=66 && BattleDamage.road(m.map,x,z)) {
            int radius=round==Round.SIEGE ? 3 : 2;
            for (int dx=-radius; dx<=radius; dx++) for (int dz=-radius; dz<=radius; dz++) {
                if (dx*dx+dz*dz>radius*radius || !BattleDamage.road(m.map,x+dx,z+dz)) continue;
                BlockPos pos=new BlockPos(x+dx,63,z+dz);
                if (!level.getBlockState(pos.above()).isAir() || !level.getBlockState(pos.below()).isSolidRender(level,pos.below()))
                    continue;
                Cell cell=capture(level,x+dx,63,z+dz,true);
                if (cell!=null) cells.add(cell);
            }
        }
        if (!ledger.mark(x,z,gate!=null,cells)) return;
        for (var c : cells)
            Battlefield.write(level,new BlockPos(c.x(),c.y(),c.z()),Blocks.AIR.defaultBlockState(),WRITE);
        m.note((gate!=null ? "Пробиты ворота " : "Воронка на дороге ")+x+" "+z+" • /lb fire clear");
    }

    static String assign(ServerPlayer p,Match m,BattleDamage damage) {
        String id=Match.id(p);
        boolean duty=!m.s.team.get(id).role().equals("engineer");
        Damage nearest=damage.damage().stream().filter(d -> nearby(p,d))
                .min(Comparator.comparingDouble(d -> d.distance2(p.getX(),p.getZ()))).orElse(null);
        if (nearest==null) return "Подойдите к пролому или воронке на 8 блоков.";
        if (m.campaign.materials()<1) return "Не хватает материала для ремонта.";
        var task=damage.assign(nearest.id(),id,m.time(),duty);
        if(duty) {
            if(!m.campaign.hireWorkers(1)) {
                damage.interrupt(task);
                return "Для расчистки нужен один человек из резерва.";
            }
            return "Дежурная бригада · оставайтесь рядом 30 с. Понадобится один материал.";
        }
        return nearest.title()+" • оставайтесь рядом 10 с. Понадобится один материал.";
    }

    private static boolean nearby(ServerPlayer p,Damage d) {
        return p.distanceToSqr(d.x()+.5,64,d.z()+.5)<=64 && p.isAlive() && !p.isSpectator();
    }

    static void repair(ServerLevel level,Match m,BattleDamage damage) {
        for (var task : damage.repairs()) {
            var d=damage.damage(task.damage());
            var worker=level.getServer().getPlayerList().getPlayer(UUID.fromString(task.worker()));
            var member=m.s.team.get(task.worker());
            if (worker==null || worker.serverLevel()!=level || member==null || !task.duty() && !member.role().equals("engineer")
                    || member.down>0 || member.respawn>0 || !nearby(worker,d)) {
                damage.interrupt(task);
                if(task.duty())m.campaign.releaseWorkers(1);
                if (worker!=null) worker.displayClientMessage(Component.literal("Расчистка прервана."),true);
                continue;
            }
            if (m.time()%10==0) {
                level.sendParticles(ParticleTypes.CRIT,d.x()+.5,64,d.z()+.5,4,.7,.25,.7,.01);
                worker.displayClientMessage(Component.literal(d.title()+" · "
                        +Math.max(0,Math.ceilDiv(task.due()-m.time(),20))+" с"),true);
            }
            if (m.time()<task.due() || !ready(level,d.x(),d.z(),8)) continue;
            if (occupied(level,d)) {
                if (m.time()%20==0) worker.displayClientMessage(Component.literal("Освободите место ремонта."),true);
                continue;
            }
            if (!m.campaign.spendMaterial(1)) {
                damage.interrupt(task);
                if(task.duty())m.campaign.releaseWorkers(1);
                worker.displayClientMessage(Component.literal("Нет материалов для ремонта."),true);
                continue;
            }
            if (!damage.finish(task,m.time())) throw new IllegalStateException("Двойное завершение расчистки.");
            if(task.duty())m.campaign.releaseWorkers(1);
            restore(level,d);
            m.note((d.gate()?"Ворота восстановлены ":"Дорога расчищена ")+d.x()+" "+d.z());
            m.s.revision++;
        }
        if(m.time()%20!=0 || !m.s.profile.equals("long") || m.campaign.paused())return;
        for(var d:damage.damage()) {
            if(!d.gate() || Math.abs(d.z()-m.map.spawn(false).z())>38)continue;
            boolean clear=level.players().stream().noneMatch(p->p.isAlive() && !p.isSpectator()
                    && p.distanceToSqr(d.x()+.5,64,d.z()+.5)<=144)
                    && ready(level,d.x(),d.z(),8) && !occupied(level,d);
            if(m.campaign.mendGate(damage,d.id(),clear)) {
                restore(level,d);
                m.s.revision++;
            }
        }
    }

    private static void restore(ServerLevel level,Damage d) {
        for(var c:d.cells())
            Battlefield.write(level,new BlockPos(c.x(),c.y(),c.z()),original(c.original()).defaultBlockState(),WRITE);
    }

    private static boolean occupied(ServerLevel level, Damage d) {
        for (var cell : d.cells()) {
            var pos = new BlockPos(cell.x(),cell.y(),cell.z());
            if (!level.getBlockState(pos).isAir() || !level.getEntitiesOfClass(LivingEntity.class,
                    new AABB(pos),e -> !e.isSpectator() && e.isAlive()).isEmpty()) return true;
        }
        return false;
    }
}
