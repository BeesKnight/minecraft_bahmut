package ru.lastbahmut.platform.map;

import java.util.ArrayDeque;
import java.util.Comparator;
import java.util.List;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BedPart;
import ru.lastbahmut.maps.BattleMap;
import ru.lastbahmut.maps.MapPlan;
import ru.lastbahmut.maps.MapPlan.Fill;
import ru.lastbahmut.maps.MapPlan.Tile;

/** Server-thread adapter for the dedicated flat arena. Never invoke against a player's overworld. */
public final class MapBuilder {
    private static final int UPDATE = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SUPPRESS_DROPS;
    private static final int CHUNKS_PER_TICK = 4;
    private static final TicketType<ChunkPos> BUILD_TICKET = TicketType.create(
            "lastbahmut_arena", Comparator.comparingLong(ChunkPos::toLong), 80);
    private final List<Fill> fills;
    private final ArrayDeque<ChunkPos> window = new ArrayDeque<>();
    private final int total;
    private int nextChunk;
    private int index;
    private int inFill;
    private int cursor;

    public MapBuilder(BattleMap map, int cursor) {
        MapPlan plan = new MapPlan(map);
        this.fills = plan.fills();
        this.total = plan.total();
        if (cursor<0 || cursor>total) throw new IllegalArgumentException("Invalid construction cursor " + cursor);
        this.cursor = cursor;
        inFill = cursor;
        while (index < fills.size() && inFill >= fills.get(index).volume())
            inFill -= fills.get(index++).volume();
        nextChunk = index;
    }

    public int cursor() { return cursor; }
    public int total() { return total; }

    private static ChunkPos chunk(Fill f) { return new ChunkPos(f.x()>>4,f.z()>>4); }

    // getChunkFuture calls managedBlock on the game thread in 1.21.1. Queue short-lived tickets
    // instead and poll completed chunks on subsequent ticks. No persistent world force-loads.
    private void prefetch(ServerLevel level) {
        while (nextChunk<fills.size() && window.size()<CHUNKS_PER_TICK*2) {
            var pos=chunk(fills.get(nextChunk));
            window.addLast(pos);
            do { nextChunk++; }
            while (nextChunk<fills.size() && pos.equals(chunk(fills.get(nextChunk))));
        }
        for (ChunkPos pos:window)
            level.getChunkSource().addRegionTicket(BUILD_TICKET,pos,0,pos);
    }

    /** Respect both a hard write limit and a soft 8 ms budget. */
    public boolean tick(ServerLevel level, int budget) {
        if (budget <= 0) throw new IllegalArgumentException("Non-positive build budget");
        int chunks=0;
        long start = System.nanoTime();
        prefetch(level);
        ChunkPos current=null;
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        while (budget>0 && index<fills.size()) {
            Fill fill = fills.get(index);
            if (current==null) {
                if (++chunks > CHUNKS_PER_TICK) break;
                current=window.getFirst();
                if (level.getChunkSource().getChunkNow(current.x,current.z)==null) break;
            }
            int amount = Math.min(256, Math.min(budget, fill.volume()-inFill));
            place(level,fill,inFill,amount,pos);
            budget -= amount;
            cursor += amount;
            inFill += amount;
            if (inFill == fill.volume()) {
                index++;
                inFill=0;
                if (index==fills.size() || !current.equals(chunk(fills.get(index)))) {
                    level.getChunkSource().removeRegionTicket(BUILD_TICKET,current,0,current);
                    window.removeFirst();
                    current=null;
                }
            }
            if (System.nanoTime()-start > 8_000_000L) break;
        }
        return cursor == total;
    }

    private static void place(ServerLevel level, Fill f, int first, int count, BlockPos.MutableBlockPos pos) {
        BlockState material = state(f.tile());
        for (int i=first;i<first+count;i++) {
            pos.set(f.x()+i%f.dx(),f.y()+i/(f.dx()*f.dz()),f.z()+i/f.dx()%f.dz());
            level.setBlock(pos,material,UPDATE);
        }
    }

    public static void setBridge(ServerLevel level, BattleMap map, boolean intact) {
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (Fill f : MapPlan.bridge(map,intact)) place(level,f,0,f.volume(),pos);
    }

    public static void setFlag(ServerLevel level, BattleMap.Point pos, int side) {
        Tile flag=switch (side) {
            case 0 -> Tile.WHITE_BANNER;
            case 1 -> Tile.BLUE_BANNER;
            case 2 -> Tile.RED_BANNER;
            default -> throw new IllegalArgumentException("Unknown side " + side);
        };
        level.setBlock(new BlockPos(pos.x(),pos.y(),pos.z()),state(flag),UPDATE);
    }

    private static BlockState state(Tile tile) {
        return switch(tile) {
            case AIR -> Blocks.AIR.defaultBlockState();
            case BARRIER -> Blocks.BARRIER.defaultBlockState();
            case STONE_BRICKS -> Blocks.STONE_BRICKS.defaultBlockState();
            case CRACKED_STONE_BRICKS -> Blocks.CRACKED_STONE_BRICKS.defaultBlockState();
            case MOSSY_STONE_BRICKS -> Blocks.MOSSY_STONE_BRICKS.defaultBlockState();
            case ANDESITE -> Blocks.ANDESITE.defaultBlockState();
            case COBBLESTONE -> Blocks.COBBLESTONE.defaultBlockState();
            case COBBLED_DEEPSLATE -> Blocks.COBBLED_DEEPSLATE.defaultBlockState();
            case POLISHED_DEEPSLATE -> Blocks.POLISHED_DEEPSLATE.defaultBlockState();
            case DEEPSLATE_BRICKS -> Blocks.DEEPSLATE_BRICKS.defaultBlockState();
            case TUFF_BRICKS -> Blocks.TUFF_BRICKS.defaultBlockState();
            case POLISHED_TUFF -> Blocks.POLISHED_TUFF.defaultBlockState();
            case BASALT -> Blocks.BASALT.defaultBlockState();
            case BRICKS -> Blocks.BRICKS.defaultBlockState();
            case MUD_BRICKS -> Blocks.MUD_BRICKS.defaultBlockState();
            case RED_TERRACOTTA -> Blocks.RED_TERRACOTTA.defaultBlockState();
            case TERRACOTTA -> Blocks.TERRACOTTA.defaultBlockState();
            case WHITE_TERRACOTTA -> Blocks.WHITE_TERRACOTTA.defaultBlockState();
            case WHITE_CONCRETE -> Blocks.WHITE_CONCRETE.defaultBlockState();
            case RED_CONCRETE -> Blocks.RED_CONCRETE.defaultBlockState();
            case BLUE_CONCRETE -> Blocks.BLUE_CONCRETE.defaultBlockState();
            case LIGHT_GRAY_CONCRETE -> Blocks.LIGHT_GRAY_CONCRETE.defaultBlockState();
            case YELLOW_CONCRETE -> Blocks.YELLOW_CONCRETE.defaultBlockState();
            case RED_WOOL -> Blocks.RED_WOOL.defaultBlockState();
            case WHITE_WOOL -> Blocks.WHITE_WOOL.defaultBlockState();
            case BLUE_WOOL -> Blocks.BLUE_WOOL.defaultBlockState();
            case STRIPPED_SPRUCE_LOG -> Blocks.STRIPPED_SPRUCE_LOG.defaultBlockState();
            case SPRUCE_LOG -> Blocks.SPRUCE_LOG.defaultBlockState();
            case OAK_LOG -> Blocks.OAK_LOG.defaultBlockState();
            case DARK_OAK_LOG -> Blocks.DARK_OAK_LOG.defaultBlockState();
            case OAK_PLANKS -> Blocks.OAK_PLANKS.defaultBlockState();
            case SPRUCE_PLANKS -> Blocks.SPRUCE_PLANKS.defaultBlockState();
            case DARK_OAK_PLANKS -> Blocks.DARK_OAK_PLANKS.defaultBlockState();
            case SPRUCE_LEAVES -> Blocks.SPRUCE_LEAVES.defaultBlockState().setValue(LeavesBlock.PERSISTENT, true);
            case OAK_LEAVES -> Blocks.OAK_LEAVES.defaultBlockState().setValue(LeavesBlock.PERSISTENT, true);
            case SPRUCE_FENCE -> Blocks.SPRUCE_FENCE.defaultBlockState();
            case OAK_FENCE -> Blocks.OAK_FENCE.defaultBlockState();
            case IRON_BARS -> Blocks.IRON_BARS.defaultBlockState();
            case IRON_BLOCK -> Blocks.IRON_BLOCK.defaultBlockState();
            case HAY_BLOCK -> Blocks.HAY_BLOCK.defaultBlockState();
            case GLASS -> Blocks.GLASS.defaultBlockState();
            case GRAVEL -> Blocks.GRAVEL.defaultBlockState();
            case DIRT -> Blocks.DIRT.defaultBlockState();
            case COARSE_DIRT -> Blocks.COARSE_DIRT.defaultBlockState();
            case PODZOL -> Blocks.PODZOL.defaultBlockState();
            case MUD -> Blocks.MUD.defaultBlockState();
            case PACKED_MUD -> Blocks.PACKED_MUD.defaultBlockState();
            case CLAY -> Blocks.CLAY.defaultBlockState();
            case SAND -> Blocks.SAND.defaultBlockState();
            case SNOW_BLOCK -> Blocks.SNOW_BLOCK.defaultBlockState();
            case PACKED_ICE -> Blocks.PACKED_ICE.defaultBlockState();
            case WATER -> Blocks.WATER.defaultBlockState();
            case LANTERN -> Blocks.LANTERN.defaultBlockState();
            case SEA_LANTERN -> Blocks.SEA_LANTERN.defaultBlockState();
            case REDSTONE_LAMP -> Blocks.REDSTONE_LAMP.defaultBlockState();
            case SOUL_LANTERN -> Blocks.SOUL_LANTERN.defaultBlockState();
            case SHROOMLIGHT -> Blocks.SHROOMLIGHT.defaultBlockState();
            case CHISELED_STONE_BRICKS -> Blocks.CHISELED_STONE_BRICKS.defaultBlockState();
            case CRAFTING_TABLE -> Blocks.CRAFTING_TABLE.defaultBlockState();
            case SMITHING_TABLE -> Blocks.SMITHING_TABLE.defaultBlockState();
            case ANVIL -> Blocks.ANVIL.defaultBlockState();
            case FURNACE -> Blocks.FURNACE.defaultBlockState();
            case COLD_CAULDRON -> Blocks.CAULDRON.defaultBlockState();
            case BOOKSHELF -> Blocks.BOOKSHELF.defaultBlockState();
            case BELL -> Blocks.BELL.defaultBlockState();
            case CARTOGRAPHY_TABLE -> Blocks.CARTOGRAPHY_TABLE.defaultBlockState();
            case LODESTONE -> Blocks.LODESTONE.defaultBlockState();
            case COAL_ORE -> Blocks.COAL_ORE.defaultBlockState();
            case IRON_ORE -> Blocks.IRON_ORE.defaultBlockState();
            case COAL_BLOCK -> Blocks.COAL_BLOCK.defaultBlockState();
            case TARGET -> Blocks.TARGET.defaultBlockState();
            case BARREL -> Blocks.BARREL.defaultBlockState();
            case GREEN_WOOL -> Blocks.GREEN_WOOL.defaultBlockState();
            case MOSS_BLOCK -> Blocks.MOSS_BLOCK.defaultBlockState();
            case RED_BANNER -> Blocks.RED_BANNER.defaultBlockState();
            case WHITE_BANNER -> Blocks.WHITE_BANNER.defaultBlockState();
            case BLUE_BANNER -> Blocks.BLUE_BANNER.defaultBlockState();
            case BED_HEAD_EAST -> Blocks.WHITE_BED.defaultBlockState().setValue(BedBlock.FACING, Direction.EAST).setValue(BedBlock.PART, BedPart.HEAD);
            case BED_FOOT_EAST -> Blocks.WHITE_BED.defaultBlockState().setValue(BedBlock.FACING, Direction.EAST).setValue(BedBlock.PART, BedPart.FOOT);
            case BED_HEAD_WEST -> Blocks.WHITE_BED.defaultBlockState().setValue(BedBlock.FACING, Direction.WEST).setValue(BedBlock.PART, BedPart.HEAD);
            case BED_FOOT_WEST -> Blocks.WHITE_BED.defaultBlockState().setValue(BedBlock.FACING, Direction.WEST).setValue(BedBlock.PART, BedPart.FOOT);
            case BED_HEAD_SOUTH -> Blocks.WHITE_BED.defaultBlockState().setValue(BedBlock.FACING, Direction.SOUTH).setValue(BedBlock.PART, BedPart.HEAD);
            case BED_FOOT_SOUTH -> Blocks.WHITE_BED.defaultBlockState().setValue(BedBlock.FACING, Direction.SOUTH).setValue(BedBlock.PART, BedPart.FOOT);
            case BED_HEAD_NORTH -> Blocks.WHITE_BED.defaultBlockState().setValue(BedBlock.FACING, Direction.NORTH).setValue(BedBlock.PART, BedPart.HEAD);
            case BED_FOOT_NORTH -> Blocks.WHITE_BED.defaultBlockState().setValue(BedBlock.FACING, Direction.NORTH).setValue(BedBlock.PART, BedPart.FOOT);
        };
    }
}
