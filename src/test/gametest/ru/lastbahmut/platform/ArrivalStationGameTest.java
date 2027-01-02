package ru.lastbahmut.platform;

import com.mojang.authlib.GameProfile;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import ru.lastbahmut.api.Board;
import ru.lastbahmut.arrival.scene.ConvoyRoute;
import ru.lastbahmut.arrival.contract.Contract;
import ru.lastbahmut.arrival.station.StationPlan;
import ru.lastbahmut.arrival.station.StationPlan.Cell;
import ru.lastbahmut.arrival.station.StationYard;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/** Run only on a NeoForge test server with the test class on the mod path. */
@GameTestHolder("lastbahmut")
@PrefixGameTestTemplate(false)
public final class ArrivalStationGameTest {
    private static final class Yard implements BlockGetter {
        final Map<Cell, BlockState> blocks = new HashMap<>();

        Yard() {
            StationYard.build().forEach((at, tile) -> {
                var id = ResourceLocation.withDefaultNamespace(tile.name().toLowerCase(Locale.ROOT));
                blocks.put(at, BuiltInRegistries.BLOCK.getOptional(id).orElseThrow().defaultBlockState());
            });
        }

        public int getHeight() { return 384; }
        public int getMinBuildHeight() { return -64; }
        public BlockEntity getBlockEntity(BlockPos pos) { return null; }
        public FluidState getFluidState(BlockPos pos) { return getBlockState(pos).getFluidState(); }

        public BlockState getBlockState(BlockPos pos) {
            var cell = new Cell(pos.getX(), pos.getY(), pos.getZ());
            return blocks.getOrDefault(cell, (pos.getY() < 64 ? Blocks.SNOW_BLOCK : Blocks.AIR).defaultBlockState());
        }

        boolean reachable(StationPlan.Point point) {
            var target = Vec3.atCenterOf(new BlockPos(point.x(), point.y(), point.z()));
            for (int x = point.x()-4; x <= point.x()+4; x++) {
                for (int z = point.z()-4; z <= point.z()+4; z++) {
                    var feet = new BlockPos(x, 64, z);
                    if (!getBlockState(feet).getCollisionShape(this, feet).isEmpty()
                            || !getBlockState(feet.above()).isAir()) continue;
                    var eye = new Vec3(x+.5, 65.62, z+.5);
                    if (eye.distanceTo(target) > 4.5) continue;
                    var hit = clip(new ClipContext(eye, target, ClipContext.Block.OUTLINE,
                            ClipContext.Fluid.NONE, CollisionContext.empty()));
                    var pos = hit.getBlockPos();
                    if (hit.getType() == HitResult.Type.BLOCK && point.contains(
                            new Cell(pos.getX(), pos.getY(), pos.getZ()))) return true;
                }
            }
            return false;
        }
    }

    @GameTest(template = "stand")
    public static void verify(GameTestHelper helper) {
        var yard = new Yard();
        for (var point : StationPlan.POINTS)
            helper.assertTrue(yard.reachable(point), "Inaccessible station prop " + point);
        System.out.println("LB-STATION-RAY PASS " + StationPlan.POINTS.size());
        verifyInventory(helper);
        helper.succeed();
    }

    @GameTest(template = "stand", timeoutTicks = 2400)
    public static void holdApproach(GameTestHelper helper) {
        var level = helper.getLevel();
        var origin = helper.absolutePos(BlockPos.ZERO);
        // Keep this section away from the test template's own forced chunks.
        var point = new ConvoyRoute.Point(origin.getX() + 1024.5, 64, origin.getZ() + .5);
        var source = level.getChunkSource();
        int cx = ((int)Math.floor(point.x())) >> 4;
        int cz = ((int)Math.floor(point.z())) >> 4;
        helper.onEachTick(new Runnable() {
            private int readyTicks;

            @Override public void run() {
                if (readyTicks < Contract.COUNTDOWN) {
                    if (ArrivalScene.ready(level, point, 1)) readyTicks++;
                    else helper.assertTrue(readyTicks == 0, "A loaded approach expired during the bell");
                } else if (source.getChunkNow(cx, cz) == null) {
                    System.out.println("LB-STATION-TICKETS PASS " + readyTicks);
                    helper.succeed();
                }
            }
        });
    }

    private static void verifyInventory(GameTestHelper helper) {
        var player = new FakePlayer(helper.getLevel(), new GameProfile(UUID.randomUUID(), "StationProbe"));
        player.setPos(2.5, 65, 2.5);
        player.getInventory().selected = 7;
        player.getInventory().setItem(7, new ItemStack(Items.EMERALD, 27));
        player.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.CLOCK));
        player.inventoryMenu.setCarried(new ItemStack(Items.DIAMOND, 3));
        player.inventoryMenu.getSlot(1).set(new ItemStack(Items.STICK, 5));
        player.setExperienceLevels(6);
        Participants.preserve(player);
        helper.assertTrue(Participants.enrolled(player), "No HOME snapshot");
        for (String kit : Board.KITS) {
            Participants.equip(player, kit);
            helper.assertTrue(player.getInventory().countItem(Items.EMERALD) == 0, "Home items leaked");
            helper.assertTrue(player.getInventory().countItem(Items.BREAD) == 8, "Accumulated provisions");
            helper.assertTrue(player.inventoryMenu.getCarried().isEmpty(), "Cursor leaked");
            helper.assertTrue(player.inventoryMenu.getSlot(1).getItem().isEmpty(), "Crafting grid leaked");
        }
        player.inventoryMenu.setCarried(new ItemStack(Items.IRON_AXE));
        Participants.leave(player);
        helper.assertTrue(!Participants.enrolled(player), "HOME retained after exit");
        helper.assertTrue(player.getInventory().selected == 7 && player.getInventory().countItem(Items.EMERALD) == 27,
                "Slot or stacks lost");
        helper.assertTrue(player.getOffhandItem().is(Items.CLOCK), "Offhand lost");
        var cursor = player.inventoryMenu.getCarried();
        helper.assertTrue(cursor.is(Items.DIAMOND) && cursor.getCount() == 3, "Cursor lost");
        var grid = player.inventoryMenu.getSlot(1).getItem();
        helper.assertTrue(grid.is(Items.STICK) && grid.getCount() == 5, "Crafting grid lost");
        helper.assertTrue(player.experienceLevel == 6, "Experience lost");
        helper.assertTrue(player.getInventory().countItem(Items.IRON_AXE) == 0, "Enlistment item kept");
        Participants.leave(player);
        helper.assertTrue(player.getInventory().countItem(Items.EMERALD) == 27, "Duplicate exit");
        System.out.println("LB-STATION-HOME PASS 9 kits, cursor, crafting grid, offhand, selected slot, XP, repeated leave");
    }
}
