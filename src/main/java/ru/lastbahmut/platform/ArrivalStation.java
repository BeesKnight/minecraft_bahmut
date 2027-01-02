package ru.lastbahmut.platform;

import java.util.EnumMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.WeakHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import ru.lastbahmut.arrival.station.StationPlan;
import ru.lastbahmut.arrival.station.StationPlan.Cell;
import ru.lastbahmut.arrival.station.StationPlan.Kind;
import ru.lastbahmut.arrival.station.StationPlan.Point;
import ru.lastbahmut.arrival.station.StationYard;
import ru.lastbahmut.arrival.station.StationYard.Tile;

/** Server-thread adapter for the opt-in station. It never writes to the front or the overworld. */
public final class ArrivalStation {
    public static final ResourceKey<Level> STATION = ResourceKey.create(Registries.DIMENSION,
            ResourceLocation.fromNamespaceAndPath("lastbahmut","station"));
    public static final String TAG = "lb.station";
    public static final float YAW = 180f;
    private static final Map<ServerLevel,Integer> gates = new WeakHashMap<>();
    private static final Map<ServerLevel,Boolean> departureSignal = new WeakHashMap<>();
    private static final BlockPos SEMAPHORE = new BlockPos(23,69,18);
    private static final AABB EXIT = new AABB(-32,63,-42,30,78,-30);
    // Merely comparing dimension keys in a vanilla game must not build the railhead.
    private static final class Layout {
        static final Map<Cell,Tile> PLAN = StationYard.build();
    }
    private static final Map<Tile,BlockState> palette = new EnumMap<>(Tile.class);
    private static final int FLAGS = Block.UPDATE_CLIENTS | Block.UPDATE_SUPPRESS_DROPS;

    private ArrivalStation() {}

    public static BlockPos spawn(int index) {
        Cell p = StationPlan.spawn(index);
        return new BlockPos(p.x(),p.y(),p.z());
    }

    private static BlockState material(Tile tile) {
        return palette.computeIfAbsent(tile, key -> {
            var id = ResourceLocation.withDefaultNamespace(key.name().toLowerCase(Locale.ROOT));
            var state = BuiltInRegistries.BLOCK.getOptional(id).orElseThrow().defaultBlockState();
            return key==Tile.SPRUCE_LEAVES ? state.setValue(LeavesBlock.PERSISTENT,true) : state;
        });
    }

    /** Reconcile the authored cells once per level load, including an interrupted first build.
     * Cells outside the plan (e.g. active targets on the range) are never erased. */
    public static void ensure(ServerLevel station) {
        if (!STATION.equals(station.dimension())) throw new IllegalArgumentException("Expected "+STATION);
        if (gates.containsKey(station)) return;
        for (var entry : Layout.PLAN.entrySet()) {
            var at = entry.getKey();
            var pos = new BlockPos(at.x(),at.y(),at.z());
            var target = material(entry.getValue());
            if (!station.getBlockState(pos).is(target.getBlock())) station.setBlock(pos,target,FLAGS);
        }
        // Reconcile an interrupted opening without suffocating a reconnecting traveller.
        boolean occupied = atExit(station);
        for (int step=0; step<=4; step++) gatePair(station,step,occupied);
        gates.put(station,occupied ? 5 : 0);
    }

    public static void tick(ServerLevel station, boolean departureGateOpen) {
        if (!STATION.equals(station.dimension()) || station.players().isEmpty()) return;
        ensure(station);
        long now = station.getGameTime();
        // Keep the locomotive alive at the platform. Steam first escapes from
        // the cylinders, then rises from the stack as the departure signal comes in.
        boolean previous = Boolean.TRUE.equals(departureSignal.put(station, departureGateOpen));
        if (departureGateOpen != previous) {
            Block signal = departureGateOpen ? Blocks.GREEN_WOOL : Blocks.RED_WOOL;
            station.setBlock(SEMAPHORE, signal.defaultBlockState(), FLAGS);
        }
        if (departureGateOpen && !previous) {
            for (double x : new double[]{16.9,22.1})
                station.sendParticles(ParticleTypes.CLOUD,x,64.75,6.1,14,.32,.12,.4,.046);
        }
        // The small releases line up with the two valves on the station sound clock.
        long steam = now % 96;
        if (!departureGateOpen && (steam == 0 || steam == 11))
            station.sendParticles(ParticleTypes.CLOUD, steam == 0 ? 16.9 : 22.1,64.75,6.1,
                    8,.24,.08,.28,.035);
        if (departureGateOpen && now%5==0)
            station.sendParticles(ParticleTypes.CAMPFIRE_COSY_SMOKE,19.5,73.6,5.5,4,.2,.3,.2,.041);
        if (now%4==0) {
            ArrivalStationProps.animate(station, now, departureGateOpen);
            int open = gates.get(station);
            if (departureGateOpen && open<5) {
                gatePair(station,open,true);
                gates.put(station,open+1);
            } else if (!departureGateOpen && open>0 && !atExit(station)) {
                gatePair(station,open-1,false);
                gates.put(station,open-1);
            }
            if (now%12 == 0)
                station.sendParticles(ParticleTypes.CAMPFIRE_COSY_SMOKE,19.5,73.6,5.5,3,.24,.14,.2,.025);
            station.sendParticles(ParticleTypes.SMOKE,9.5,73.1,-1.5,1,.08,.08,.08,.012);
        }
        if (now%20==0) {
            ArrivalStationProps.refresh(station);
            for (var player : station.players()) {
                // A light local flurry. Never call setWeatherParameters: weather is shared by worlds.
                var pos = player.blockPosition();
                if (station.canSeeSky(pos.above(2))) station.sendParticles(player,ParticleTypes.SNOWFLAKE,false,
                        pos.getX(),pos.getY()+5,pos.getZ(),16,3.8,1.3,3.8,.008);
            }
        }
    }

    private static boolean atExit(ServerLevel station) {
        return station.players().stream().anyMatch(p -> p.getBoundingBox().intersects(EXIT));
    }

    private static void gatePair(ServerLevel station, int step, boolean opening) {
        for (int x : step==0 ? new int[]{0} : new int[]{-step,step}) {
            for (int y=64; y<=68; y++) {
                Block block = opening ? Blocks.AIR : y==65 || y==68 ? Blocks.DARK_OAK_PLANKS : Blocks.SPRUCE_LOG;
                station.setBlock(new BlockPos(x,y,-32),block.defaultBlockState(),FLAGS);
            }
        }
    }

    /** Called for an actual use, before opening any document or changing any kit. */
    public static Optional<Point> interact(ServerPlayer player, BlockPos at) {
        var hit = new Cell(at.getX(),at.getY(),at.getZ());
        return StationPlan.at(hit).filter(point -> accessible(player,at,hit,point));
    }

    /** Revalidate at confirmation too. A large table or the two sides of a board share one action. */
    public static boolean near(ServerPlayer player, Kind kind, String id) {
        for (var point : StationPlan.POINTS) {
            if (point.kind()!=kind || !point.id().equals(id)) continue;
            for (int x=-1; x<=1; x++) for (int z=-1; z<=1; z++) for (int y=-1; y<=2; y++) {
                Cell cell = new Cell(point.x()+x,point.y()+y,point.z()+z);
                if (point.contains(cell) && accessible(player,new BlockPos(cell.x(),cell.y(),cell.z()),cell,point))
                    return true;
            }
        }
        return false;
    }

    private static boolean accessible(ServerPlayer player, BlockPos at, Cell cell, Point point) {
        var level = player.serverLevel();
        if (!STATION.equals(level.dimension()) || !player.isAlive() || player.isSpectator()
                || !player.canInteractWithBlock(at,0) || level.getChunkSource().getChunkNow(at.getX()>>4,at.getZ()>>4)==null) return false;
        Tile tile = Layout.PLAN.get(cell);
        if (tile==null || !level.getBlockState(at).is(material(tile).getBlock())) return false;
        var hit = level.clip(new ClipContext(player.getEyePosition(),at.getCenter(),
                ClipContext.Block.OUTLINE,ClipContext.Fluid.NONE,player));
        // The centre of a lectern can be empty, so a clear ray ending inside its cell is valid.
        if (hit.getType()==HitResult.Type.MISS) return tile==Tile.LECTERN;
        var pos = hit.getBlockPos();
        return point.contains(new Cell(pos.getX(),pos.getY(),pos.getZ()));
    }
}
