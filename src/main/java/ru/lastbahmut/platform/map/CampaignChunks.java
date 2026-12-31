package ru.lastbahmut.platform.map;

import com.mojang.serialization.Codec;
import java.util.EnumSet;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.function.Supplier;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.Heightmap;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.attachment.AttachmentType;
import net.neoforged.neoforge.event.level.ChunkEvent;
import net.neoforged.neoforge.registries.DeferredRegister;
import net.neoforged.neoforge.registries.NeoForgeRegistries;
import ru.lastbahmut.LastBahmut;
import ru.lastbahmut.maps.BattleMap;
import ru.lastbahmut.maps.MapPlan;
import ru.lastbahmut.platform.MatchServer;

/** Builds the original terrain once per visited chunk. Its stamp is saved together with its blocks. */
public final class CampaignChunks {
    private static final DeferredRegister<AttachmentType<?>> TYPES=
            DeferredRegister.create(NeoForgeRegistries.Keys.ATTACHMENT_TYPES,LastBahmut.ID);
    // Keep the original NBT key when extending the winter loader to temperate campaigns.
    private static final Supplier<AttachmentType<Integer>> STAMP=TYPES.register("winter_ground",
            ()->AttachmentType.builder(()->0).serialize(Codec.INT).build());
    private static final Map<ServerLevel,CampaignChunks> ACTIVE=new WeakHashMap<>();
    private static final EnumSet<Heightmap.Types> SURFACE=EnumSet.of(Heightmap.Types.MOTION_BLOCKING,
            Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,Heightmap.Types.OCEAN_FLOOR,Heightmap.Types.WORLD_SURFACE);

    private final BattleMap map;
    private final MapPlan plan;

    private CampaignChunks(BattleMap map) {
        this.map=map;
        plan=MapPlan.forMap(map);
    }

    public static void register(IEventBus mod,IEventBus events) {
        TYPES.register(mod);
        events.addListener(CampaignChunks::load);
    }
    public static void detach(ServerLevel level) { ACTIVE.remove(level); }

    public static void bind(ServerLevel level,BattleMap map) {
        if(map==null || map.sectors()==0 || !level.dimension().equals(MatchServer.FRONT))return;
        if(!ACTIVE.containsKey(level))ACTIVE.put(level,new CampaignChunks(map));
    }

    private static void load(ChunkEvent.Load event) {
        if(event.getLevel() instanceof ServerLevel level && event.getChunk() instanceof LevelChunk chunk
                && level.dimension().equals(MatchServer.FRONT))prepare(level,chunk);
    }

    static void prepare(ServerLevel level,LevelChunk chunk) {
        var field=ACTIVE.get(level);
        if(field!=null)field.paint(level,chunk);
    }

    // ChunkEvent.Load precedes FULL. Write only to this chunk's sections, never ask the level
    // for blocks or neighbours. Queue light work after the final state of every column is known.
    private void paint(ServerLevel level,LevelChunk chunk) {
        var at=chunk.getPos();
        if(at.x<0 || at.z<0 || at.getMinBlockX()>=map.width() || at.getMinBlockZ()>=map.length()
                || chunk.hasData(STAMP) && chunk.getData(STAMP)==map.version())return;
        var fills=plan.chunk(at.x,at.z);
        if(fills.isEmpty())return;
        if(map.id().equals("long")) {
            var snowy=level.registryAccess().registryOrThrow(Registries.BIOME).getHolderOrThrow(Biomes.SNOWY_PLAINS);
            chunk.fillBiomesFromNoise((x,y,z,sampler)->snowy,level.getChunkSource().randomState().sampler());
        }
        int low=Integer.MAX_VALUE,high=Integer.MIN_VALUE;
        for(var f:fills) {
            low=Math.min(low,f.y());
            high=Math.max(high,f.y()+f.dy());
        }
        // Overlapping writes are common inside buildings. Never create a temporary block entity.
        var states=new net.minecraft.world.level.block.state.BlockState[(high-low)*256];
        for(var f:fills) {
            var material=MapBuilder.material(map,f);
            for(int y=f.y();y<f.y()+f.dy();y++)for(int z=f.z();z<f.z()+f.dz();z++) {
                int index=(y-low)*256+(z&15)*16+(f.x()&15);
                java.util.Arrays.fill(states,index,index+f.dx(),material);
            }
        }
        var light=level.getChunkSource().getLightEngine();
        var pos=new BlockPos.MutableBlockPos();
        boolean relief=false;
        for(int i=0;i<states.length;i++) {
            var next=states[i];
            if(next==null)continue;
            int x=i&15,z=(i>>4)&15,y=low+(i>>8);
            var section=chunk.getSection(chunk.getSectionIndex(y));
            boolean empty=section.hasOnlyAir();
            var old=section.setBlockState(x,y&15,z,next);
            if(old==next)continue;
            if(empty!=section.hasOnlyAir())light.updateSectionStatus(SectionPos.of(at,y>>4),!empty);
            // Replacing grass with the same opaque snow surface needs no height or light work.
            if(y==63 && next.is(net.minecraft.world.level.block.Blocks.SNOW_BLOCK)
                    && old.is(net.minecraft.world.level.block.Blocks.GRASS_BLOCK))continue;
            relief=true;
            pos.set(at.getMinBlockX()+x,y,at.getMinBlockZ()+z);
            if(old.hasBlockEntity())chunk.removeBlockEntity(pos);
            if(next.hasBlockEntity()) {
                var entity=((EntityBlock)next.getBlock()).newBlockEntity(pos.immutable(),next);
                if(entity!=null)chunk.addAndRegisterBlockEntity(entity);
            }
            light.checkBlock(pos.immutable());
        }
        if(relief) {
            Heightmap.primeHeightmaps(chunk,SURFACE);
            chunk.initializeLightSources();
        }
        chunk.setData(STAMP,map.version());
        chunk.setUnsaved(true);
    }
}
