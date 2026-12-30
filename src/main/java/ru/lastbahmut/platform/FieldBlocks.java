package ru.lastbahmut.platform;

import java.util.EnumMap;
import java.util.Locale;
import java.util.function.Supplier;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredRegister;
import ru.lastbahmut.LastBahmut;
import ru.lastbahmut.engineering.Blueprint.Cell;
import ru.lastbahmut.engineering.Blueprint.Material;

/** Permanent gameplay blocks. Chunk rendering, collision and persistence are handled by Minecraft. */
public final class FieldBlocks {
    private static final DeferredRegister.Blocks REGISTRY=DeferredRegister.createBlocks(LastBahmut.ID);
    private static final EnumMap<Material,Supplier<? extends Block>> MODELS=new EnumMap<>(Material.class);
    private FieldBlocks() {}

    public static void register(IEventBus bus) {
        for(var m:Material.values())if(m.custom()) {
            MODELS.put(m,REGISTRY.register(m.name().toLowerCase(Locale.ROOT),()->new Part(m)));
        }
        REGISTRY.register(bus);
    }

    public static Material part(BlockState state) {
        return state.getBlock() instanceof Part p ? p.material : null;
    }

    public static BlockState state(Cell c) {
        var m=c.tile();
        if(m.custom())return MODELS.get(m).get().defaultBlockState()
                .setValue(BlockStateProperties.HORIZONTAL_FACING,Direction.from2DDataValue(c.turns()));
        if(m==Material.LADDER)return Blocks.LADDER.defaultBlockState()
                .setValue(BlockStateProperties.HORIZONTAL_FACING,Direction.from2DDataValue(c.turns()));
        Block block=switch(m) {
            case EMPTY -> Blocks.AIR;
            case DIRT -> Blocks.DIRT;
            case PATH -> Blocks.COARSE_DIRT;
            case CONCRETE -> Blocks.LIGHT_GRAY_CONCRETE;
            case BRICK -> Blocks.STONE_BRICKS;
            case CRACKED -> Blocks.CRACKED_STONE_BRICKS;
            case STEEL -> Blocks.IRON_BLOCK;
            case TIMBER -> Blocks.SPRUCE_PLANKS;
            case BARREL -> Blocks.POLISHED_DEEPSLATE;
            case LAMP -> Blocks.SEA_LANTERN;
            case DARK -> Blocks.DEEPSLATE_BRICKS;
            case PLANK -> Blocks.DARK_OAK_PLANKS;
            case LOG -> Blocks.STRIPPED_SPRUCE_LOG;
            case SKIN -> Blocks.ANDESITE;
            case COPPER -> Blocks.WEATHERED_COPPER;
            case TILE -> Blocks.POLISHED_ANDESITE;
            case LANTERN -> Blocks.LANTERN;
            default -> throw new IllegalStateException("Unknown field material "+m);
        };
        return block.defaultBlockState();
    }

    static boolean gun(BlockState state) {
        var part=part(state);
        return part!=null && part.ordinal()>=Material.WHEEL.ordinal();
    }

    private static BlockBehaviour.Properties properties(Material m) {
        var props=BlockBehaviour.Properties.of().strength(-1,3600000).noOcclusion().noLootTable();
        return switch(m) {
            case SHORE_LIT -> props.lightLevel(s->12).sound(SoundType.WOOD);
            case SIGN -> props.lightLevel(s->10).sound(SoundType.METAL);
            case BAG, BAGS_LOW -> props.sound(SoundType.GRAVEL);
            case PLATE,VENT,SILL,WHEEL,BED,BREECH,TUBE,MUZZLE,SHIELD,JACK,RADIO,SHELLS -> props.sound(SoundType.METAL);
            default -> props.sound(SoundType.WOOD);
        };
    }

    private static final class Part extends Block {
        final Material material;
        Part(Material material) {
            super(FieldBlocks.properties(material));
            this.material=material;
            registerDefaultState(stateDefinition.any().setValue(BlockStateProperties.HORIZONTAL_FACING,Direction.SOUTH));
        }
        @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block,BlockState> def) {
            def.add(BlockStateProperties.HORIZONTAL_FACING);
        }
        @Override protected VoxelShape getShape(BlockState state,BlockGetter world,BlockPos pos,CollisionContext ctx) {
            var dir=state.getValue(BlockStateProperties.HORIZONTAL_FACING);
            boolean z=dir.getAxis()==Direction.Axis.Z;
            return switch(material) {
                case SHORE,SHORE_POST,SHORE_LIT -> Shapes.empty();
                case BAGS_LOW -> box(0,0,0,16,6,16);
                case BAG -> box(0,0,0,16,15,16);
                case TRAIL -> box(0,0,0,16,8,16);
                case JACK -> Shapes.or(box(1,0,1,15,8,16),box(5,8,5,11,13,11));
                case TUBE,MUZZLE -> z?box(4,4,0,12,12,16):box(0,4,4,16,12,12);
                case BREECH -> z?box(2,1,0,14,14,16):box(0,1,2,16,14,14);
                // The upper arc of the wheel shares this cell with the shield.
                case SHIELD -> Shapes.or(z?box(5,0,0,11,10,16):box(0,0,5,16,10,11),switch(dir) {
                    case SOUTH -> box(0,1,11,16,13,15);
                    case NORTH -> box(0,1,1,16,13,5);
                    case WEST -> box(1,1,0,5,13,16);
                    default -> box(11,1,0,15,13,16);
                });
                case SHELLS, RADIO -> box(2,0,2,14,10,14);
                case SIGN -> box(0,8,0,16,16,16);
                case RIDGE,ROOF_EDGE -> box(0,0,0,16,11,16);
                case SILL -> box(0,0,0,16,14,16);
                default -> Shapes.block();
            };
        }
    }
}
