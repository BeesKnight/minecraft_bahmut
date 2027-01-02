package ru.lastbahmut.platform;

import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.TagParser;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import ru.lastbahmut.maps.MapPlan;
import ru.lastbahmut.maps.relief.Relief;
import static ru.lastbahmut.maps.TerrainText.ru;

/** Sparse block ledger for match-owned terrain. Registry names and state properties survive a server restart. */
public final class Battlefield {
    private static final int FLAGS=Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SUPPRESS_DROPS;
    private static final TicketType<ChunkPos> REPLAY=TicketType.create("lastbahmut_replay",
            Comparator.comparingLong(ChunkPos::toLong),60);
    private static final Map<ServerLevel,Battlefield> ACTIVE=new WeakHashMap<>();
    private record Cell(int original,int current) {}
    private final Map<Long,Cell> cells=new LinkedHashMap<>();
    private final List<String> palette=new ArrayList<>();
    private transient final Map<BlockState,Integer> index=new HashMap<>();
    private transient final List<BlockState> states=new ArrayList<>();
    private transient final Map<Long,Set<Long>> pending=new LinkedHashMap<>();
    private transient boolean resetting;
    final TerrainCraters impacts=new TerrainCraters();

    public List<MapPlan.Change> craters() { return impacts.overlay(); }
    public long craterRevision() { return impacts.revision(); }

    static void detach(ServerLevel level) { ACTIVE.remove(level); }
    void bind(ServerLevel level) { ACTIVE.put(level,this); }
    private int key(BlockState state) {
        return index.computeIfAbsent(state,s->{
            palette.add(NbtUtils.writeBlockState(s).toString());
            states.add(s);
            return states.size()-1;
        });
    }

    private void record(BlockPos pos,BlockState before,BlockState after) {
        Cell old=cells.get(pos.asLong());
        int first=old==null?key(before):old.original;
        cells.put(pos.asLong(),new Cell(first,key(after)));
    }

    public static boolean write(ServerLevel level,BlockPos pos,BlockState next,int flags) {
        var ledger=ACTIVE.get(level);
        if(ledger==null)return level.setBlock(pos,next,flags);
        var before=level.getBlockState(pos);
        if(before==next || !level.setBlock(pos,next,flags))return false;
        ledger.record(pos,before,level.getBlockState(pos));
        return true;
    }

    /** In unvisited chunks expected comes from MapPlan. Never acquire a chunk for an order. */
    public static boolean matches(ServerLevel level,BlockPos pos,BlockState expected) {
        if(level.isOutsideBuildHeight(pos))return false;
        var ledger=ACTIVE.get(level);
        if(ledger!=null && ledger.resetting)return false;
        var chunk=level.getChunkSource().getChunkNow(pos.getX()>>4,pos.getZ()>>4);
        if(chunk!=null)return chunk.getBlockState(pos)==expected;
        if(ledger==null)return false;
        Cell cell=ledger.cells.get(pos.asLong());
        return cell==null || ledger.states.get(cell.current)==expected;
    }

    /** Compare-and-set on the server thread. A remote edit keeps the first pre-campaign block. */
    public static boolean replace(ServerLevel level,BlockPos pos,BlockState expected,BlockState next) {
        if(!matches(level,pos,expected))return false;
        if(expected==next)return true;
        if(level.getChunkSource().getChunkNow(pos.getX()>>4,pos.getZ()>>4)!=null)
            return write(level,pos,next,FLAGS);
        var ledger=ACTIVE.get(level);
        ledger.record(pos,expected,next);
        ledger.pending.computeIfAbsent(ChunkPos.asLong(pos),k->new LinkedHashSet<>()).add(pos.asLong());
        return true;
    }

    /** ChunkEvent.Load fires before FULL. Read only the sparse journal, never the level. */
    public static Map<BlockPos,BlockState> projection(ServerLevel level,ChunkPos chunk) {
        var ledger=ACTIVE.get(level);
        if(ledger==null || ledger.resetting)return Map.of();
        var keys=ledger.pending.get(chunk.toLong());
        if(keys==null)return Map.of();
        var result=new LinkedHashMap<BlockPos,BlockState>();
        for(long point:keys)result.put(BlockPos.of(point),ledger.states.get(ledger.cells.get(point).current));
        return result;
    }

    public static void projected(ServerLevel level,ChunkPos chunk) {
        var ledger=ACTIVE.get(level);
        if(ledger!=null && !ledger.resetting)ledger.pending.remove(chunk.toLong());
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
        if(palette.size()>16384 || cells.size()>500000)
            throw new IllegalArgumentException(ru("lastbahmut.01.terrain.limit"));
        try {
            for(String raw:palette) {
                var tag=TagParser.parseTag(raw);
                var state=NbtUtils.readBlockState(BuiltInRegistries.BLOCK.asLookup(),tag);
                if(!NbtUtils.writeBlockState(state).equals(tag))
                    throw new IllegalArgumentException(ru("lastbahmut.01.terrain.block",raw));
                index.put(state,states.size());
                states.add(state);
            }
        } catch(com.mojang.brigadier.exceptions.CommandSyntaxException ex) { throw new IllegalArgumentException(ex); }
        cells.forEach((key,cell)->{
            BlockPos pos=BlockPos.of(key);
            // The front dimension spans 24 sections, [-64,320). Do not truncate mountain tops.
            if(pos.getX()<0 || pos.getX()>=width || pos.getY()<Relief.MIN_Y || pos.getY()>=Relief.MAX_Y_EXCLUSIVE
                    || pos.getZ()<0 || pos.getZ()>=length || cell.original<0 || cell.current<0
                    || cell.original>=states.size() || cell.current>=states.size())
                throw new IllegalArgumentException(ru("lastbahmut.01.terrain.invalid",pos));
            pending.computeIfAbsent(ChunkPos.asLong(pos),k->new LinkedHashSet<>()).add(key);
        });
    }

    /** Restore before working in loaded chunks. A replay resets only the coordinates owned by this match. */
    boolean reconcile(ServerLevel level) {
        int work=0;
        var source=level.getChunkSource();
        var it=pending.entrySet().iterator();
        while(it.hasNext()) {
            var entry=it.next();
            ChunkPos chunk=new ChunkPos(entry.getKey());
            if(resetting && ++work>2)break;
            if(source.getChunkNow(chunk.x,chunk.z)==null) {
                if(resetting)source.addRegionTicket(REPLAY,chunk,0,chunk);
                continue;
            }
            for(long key:entry.getValue()) {
                var p=BlockPos.of(key);
                Cell cell=cells.get(key);
                BlockState wanted=states.get(resetting?cell.original:cell.current);
                if(level.getBlockState(p)!=wanted)level.setBlock(p,wanted,FLAGS);
            }
            it.remove();
            if(resetting)source.removeRegionTicket(REPLAY,chunk,0,chunk);
        }
        return pending.isEmpty();
    }
}
