package ru.lastbahmut.platform;

import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.TagParser;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

/** Sparse block ledger for match-owned terrain. Registry names and state properties survive a server restart. */
public final class Battlefield {
    private static final int FLAGS=Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SUPPRESS_DROPS;
    private static final Map<ServerLevel,Battlefield> ACTIVE=new WeakHashMap<>();
    private record Cell(int original,int current) {}
    private final Map<Long,Cell> cells=new LinkedHashMap<>();
    private final List<String> palette=new ArrayList<>();
    private transient final Map<BlockState,Integer> index=new HashMap<>();
    private transient final List<BlockState> states=new ArrayList<>();
    private transient final Map<Long,List<Long>> pending=new LinkedHashMap<>();
    private transient boolean resetting;

    static void detach(ServerLevel level) { ACTIVE.remove(level); }
    void bind(ServerLevel level) { ACTIVE.put(level,this); }
    private int key(BlockState state) {
        return index.computeIfAbsent(state,s->{
            palette.add(NbtUtils.writeBlockState(s).toString());
            states.add(s);
            return states.size()-1;
        });
    }
    public static boolean write(ServerLevel level,BlockPos pos,BlockState next,int flags) {
        var ledger=ACTIVE.get(level);
        if(ledger==null)return level.setBlock(pos,next,flags);
        var before=level.getBlockState(pos);
        if(before==next)return false;
        if(!level.setBlock(pos,next,flags))return false;
        Cell old=ledger.cells.get(pos.asLong());
        int first=old==null?ledger.key(before):old.original;
        ledger.cells.put(pos.asLong(),new Cell(first,ledger.key(level.getBlockState(pos))));
        return true;
    }

    void rollbackMissing(Battlefield newer) {
        newer.cells.forEach((point,cell)->{
            if(cells.containsKey(point))return;
            int restored=key(newer.states.get(cell.original));
            cells.put(point,new Cell(restored,restored));
        });
    }

    void prepare(int width,int length,boolean undo) {
        pending.clear();
        resetting=undo;
        states.clear();index.clear();
        if(palette.size()>16384 || cells.size()>500000)throw new IllegalArgumentException("Объём изменений карты");
        try {
            for(String raw:palette) {
                var tag=TagParser.parseTag(raw);
                var state=NbtUtils.readBlockState(BuiltInRegistries.BLOCK.asLookup(),tag);
                if(!NbtUtils.writeBlockState(state).equals(tag))throw new IllegalArgumentException("Неизвестный блок "+raw);
                index.put(state,states.size());
                states.add(state);
            }
        } catch(com.mojang.brigadier.exceptions.CommandSyntaxException ex) { throw new IllegalArgumentException(ex); }
        cells.forEach((key,cell)->{
            BlockPos pos=BlockPos.of(key);
            if(pos.getX()<0 || pos.getX()>=width || pos.getY()<54 || pos.getY()>96
                    || pos.getZ()<0 || pos.getZ()>=length || cell.original<0 || cell.current<0
                    || cell.original>=states.size() || cell.current>=states.size())
                throw new IllegalArgumentException("Неверное изменение карты "+pos);
            pending.computeIfAbsent(ChunkPos.asLong(pos),k->new ArrayList<>()).add(key);
        });
    }

    /** Restore before working in loaded chunks. A replay resets only the coordinates owned by this match. */
    boolean reconcile(ServerLevel level) {
        int work=0;
        var it=pending.entrySet().iterator();
        while(it.hasNext()) {
            var entry=it.next();
            ChunkPos chunk=new ChunkPos(entry.getKey());
            if(!resetting && level.getChunkSource().getChunkNow(chunk.x,chunk.z)==null)continue;
            for(long key:entry.getValue()) {
                var p=BlockPos.of(key);
                Cell cell=cells.get(key);
                BlockState wanted=states.get(resetting?cell.original:cell.current);
                if(level.getBlockState(p)!=wanted)level.setBlock(p,wanted,FLAGS);
            }
            it.remove();
            if(resetting && ++work>=2)break;
        }
        return pending.isEmpty();
    }
}
