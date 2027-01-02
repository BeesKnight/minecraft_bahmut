package ru.lastbahmut.platform.map;

import com.mojang.serialization.Codec;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.function.Supplier;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ImposterProtoChunk;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.levelgen.Heightmap;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.attachment.AttachmentType;
import net.neoforged.neoforge.event.level.ChunkEvent;
import net.neoforged.neoforge.registries.DeferredRegister;
import net.neoforged.neoforge.registries.NeoForgeRegistries;
import ru.lastbahmut.LastBahmut;
import ru.lastbahmut.maps.BattleMap;
import ru.lastbahmut.maps.MapPlan;
import ru.lastbahmut.platform.Battlefield;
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
    private final int stamp;

    CampaignChunks(BattleMap map) {
        this.map=map;
        plan=MapPlan.forMap(map);
        stamp=java.util.Objects.hash(map.id(),map.version(),map.seed(),MapBuilder.STREAMED);
    }

    public static void register(IEventBus mod,IEventBus events) {
        TYPES.register(mod);
        events.addListener(CampaignChunks::load);
    }
    public static void detach(ServerLevel level) { ACTIVE.remove(level); }

    public static void bind(ServerLevel level,BattleMap map) {
        if(map==null || map.sectors()==0 || !level.dimension().equals(MatchServer.FRONT))return;
        var current=ACTIVE.get(level);
        if(current==null || current.map!=map)ACTIVE.put(level,new CampaignChunks(map));
    }

    private static void load(ChunkEvent.Load event) {
        if(event.getLevel() instanceof ServerLevel level && event.getChunk() instanceof LevelChunk chunk
                && level.dimension().equals(MatchServer.FRONT))prepare(level,chunk);
    }

    static void prepare(ServerLevel level,LevelChunk chunk) {
        var field=ACTIVE.get(level);
        if(field!=null)field.paint(level,chunk);
    }

    /** BiomeManager samples a neighbouring quart near chunk edges. A first visit can be
     * the only FULL chunk in the area, surrounded by vanilla plains waiting for lighting.
     * getChunkForLighting is a nonblocking lookup of existing, post-FEATURES terrain.
     * Never request a ticket here, write neighbouring blocks or stamp a protochunk. */
    private static void winterBiomes(ServerLevel level,LevelChunk chunk,boolean fresh) {
        var source=level.getChunkSource();
        var snowy=level.registryAccess().registryOrThrow(Registries.BIOME).getHolderOrThrow(Biomes.SNOWY_PLAINS);
        var sampler=source.randomState().sampler();
        if(fresh)chunk.fillBiomesFromNoise((x,y,z,s)->snowy,sampler);
        if(!level.dimension().equals(MatchServer.FRONT))return;
        var pos=chunk.getPos();
        for(int dx=-1;dx<=1;dx++)for(int dz=-1;dz<=1;dz++) {
            if(dx==0 && dz==0)continue;
            int cx=pos.x+dx,cz=pos.z+dz;
            if(source.getChunkForLighting(cx,cz) instanceof ProtoChunk neighbour
                    && !(neighbour instanceof ImposterProtoChunk)
                    && !neighbour.getNoiseBiome(cx<<2,0,cz<<2).is(Biomes.SNOWY_PLAINS)) {
                neighbour.fillBiomesFromNoise((x,y,z,s)->snowy,sampler);
                neighbour.setUnsaved(true);
            }
        }
    }

    // ChunkEvent.Load precedes FULL. Queue light work after each column's final state is known.
    void paint(ServerLevel level,LevelChunk chunk) {
        var at=chunk.getPos();
        if(at.x<0 || at.z<0 || at.getMinBlockX()>=map.width() || at.getMinBlockZ()>=map.length())return;
        boolean fresh=!chunk.hasData(STAMP) || chunk.getData(STAMP)!=stamp;
        if(map.id().equals("long"))winterBiomes(level,chunk,fresh);
        var edits=Battlefield.projection(level,at);
        if(!fresh && edits.isEmpty())return;
        var fills=fresh?plan.chunk(at.x,at.z):List.<MapPlan.Fill>of();
        // A remote work order may have finished before the first visit. Merge its edits last,
        // before any block entities are created, even when the initial terrain is already stamped.
        var overlay=edits.isEmpty()?List.<ChunkRaster.Edit<BlockState>>of():edits.entrySet().stream().map(e->new ChunkRaster.Edit<>(e.getKey().getX(),
                e.getKey().getY(),e.getKey().getZ(),e.getValue())).toList();
        var raster=ChunkRaster.compose(at.x,at.z,chunk.getMinBuildHeight(),chunk.getMaxBuildHeight(),
                fills,overlay,f->MapBuilder.material(map,f),BlockState[]::new);
        var states=raster.states();
        int low=raster.low();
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
            if(next.is(net.minecraft.world.level.block.Blocks.SNOW_BLOCK)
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
        chunk.setData(STAMP,stamp);
        chunk.setUnsaved(true);
        if(!edits.isEmpty())Battlefield.projected(level,at);
    }
}
