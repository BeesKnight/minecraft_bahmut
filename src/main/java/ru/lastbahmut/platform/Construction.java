package ru.lastbahmut.platform;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.Direction;
import net.minecraft.core.particles.BlockParticleOption;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import ru.lastbahmut.engineering.Blueprint;
import ru.lastbahmut.engineering.Blueprint.Cell;
import ru.lastbahmut.engineering.Blueprint.Material;
import ru.lastbahmut.engineering.BuildSequence;
import ru.lastbahmut.engineering.WorkOrder;
import ru.lastbahmut.platform.FieldWorks.Site;

/** The undo log exists only until completion. Never retain a server, level or registry ID in the save. */
final class Construction {
    private static final int WRITE=Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SUPPRESS_DROPS;
    private static final class Change {
        String block;
        int facing;
        Change(BlockState state) {
            block=BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString();
            facing=state.hasProperty(BlockStateProperties.HORIZONTAL_FACING)
                    ?state.getValue(BlockStateProperties.HORIZONTAL_FACING).get2DDataValue():-1;
        }
        BlockState original() {
            var state=BuiltInRegistries.BLOCK.get(ResourceLocation.parse(block)).defaultBlockState();
            return facing<0?state:state.setValue(BlockStateProperties.HORIZONTAL_FACING,Direction.from2DDataValue(facing));
        }
    }

    private int applied;
    private final Map<Long,Change> undo=new LinkedHashMap<>();
    private transient BuildSequence sequence;
    private BuildSequence sequence(Blueprint b) {
        if(sequence==null)sequence=BuildSequence.forPlan(b);
        return sequence;
    }

    Cell next(Blueprint b) {
        var list=sequence(b).steps();
        return list.get(Math.min(applied,list.size()-1));
    }

    boolean started(){return applied>0;}
    List<Cell> placed(Blueprint plan) { return sequence(plan).steps().subList(0,applied); }

    boolean valid(Blueprint b) {
        if(applied<0 || applied>sequence(b).steps().size() || undo.size()>2*applied)return false;
        for(var key:undo.keySet()) {
            var p=BlockPos.of(key);
            int y=b.feet(p.getX(),p.getZ());
            if(!b.covers(p.getX(),p.getZ()) || p.getY()<y-3 || p.getY()>Math.max(y,b.feet())+4)return false;
        }
        return true;
    }

    void rollback(ServerLevel level) {
        undo.forEach((key,entry)->Battlefield.write(level,BlockPos.of(key),entry.original(),WRITE));
    }

    static boolean overlaps(Site site,List<Site> all) {
        if(!site.plan.kind().cut())return false;
        for(var other:all)if(other!=site && !other.complete && other.progress!=null && other.progress.started()
                && other.plan.intersects(site.plan))return true;
        return false;
    }

    /** At a junction the passage has priority over both parapets and timber lining. */
    private static void write(ServerLevel level,Site site,List<Site> all,Cell cell,Construction partial) {
        var pos=new BlockPos(cell.x(),cell.y(),cell.z());
        var state=FieldBlocks.state(cell);
        if(site.plan.kind().cut()) {
            for(var other:all)if(other!=site && other.complete && other.health>0 && other.plan.kind().cut()
                    && other.plan.covers(cell.x(),cell.z())) {
                int y=site.plan.feet(cell.x(),cell.z());
                if(site.complete && site.health==0 || cell.y()<y-2)return;
                if(cell.y()==y-1) {
                    var lip=pos.above();
                    var old=level.getBlockState(lip);
                    var part=FieldBlocks.part(old);
                    if(part==Material.BAG || part==Material.BAGS_LOW || old.is(Blocks.PACKED_MUD))
                        change(level,lip,Blocks.AIR.defaultBlockState(),partial);
                }
                if(cell.y()>=y)return;
                state=Blocks.AIR.defaultBlockState();
                break;
            }
        }
        change(level,pos,state,partial);
    }

    private static void change(ServerLevel level,BlockPos pos,BlockState next,Construction partial) {
        BlockState old=level.getBlockState(pos);
        if(old==next)return;
        if(partial!=null)partial.undo.computeIfAbsent(pos.asLong(),k->new Change(old));
        Battlefield.write(level,pos,next,WRITE);
        if(partial!=null) {
            var material=next.isAir()?old:next;
            var sound=material.getSoundType(level,pos,null);
            level.playSound(null,pos,next.isAir()?sound.getBreakSound():sound.getPlaceSound(),
                    net.minecraft.sounds.SoundSource.BLOCKS,.38f,1.08f);
            level.sendParticles(new BlockParticleOption(ParticleTypes.BLOCK,material),
                    pos.getX()+.5,pos.getY()+.8,pos.getZ()+.5,6,.22,.11,.22,.04);
        }
    }

    boolean advance(ServerLevel level,Site site,List<Site> all,WorkOrder job) {
        var s=sequence(site.plan);
        int target=s.target(job.total,job.remaining);
        // Cap work per tick even after migrating a legacy in-progress save.
        int limit=Math.min(target,applied+3);
        while(applied<limit)write(level,site,all,s.steps().get(applied++),this);
        return applied==s.steps().size();
    }

    static void project(ServerLevel level,Site site,List<Site> sites) {
        for(var cell:site.plan.cells(site.health))write(level,site,sites,cell,null);
    }
}
