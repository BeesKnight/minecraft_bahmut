package ru.lastbahmut.platform;

import net.minecraft.core.Direction;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.UseAnim;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.FenceGateBlock;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;

/** The same decision runs on both logical sides before a workstation, vehicle or gun handles use. */
public final class FieldUse {
    private FieldUse() {}

    private static boolean usable(ItemStack stack) {
        return !stack.isEmpty() && (stack.getUseAnimation()!=UseAnim.NONE || stack.is(Items.PAPER));
    }

    public static boolean busy(Player p) {
        return p.isUsingItem() || usable(p.getMainHandItem()) || usable(p.getOffhandItem());
    }

    /** Check the actual picked surface; ownership and valid terrain still belong to FieldWorks. */
    public static boolean supportsStake(Player p,BlockHitResult hit) {
        if(!p.onGround() || p.isPassenger() || p.isSpectator() || !p.isAlive() || busy(p)
                || !p.getMainHandItem().is(Items.IRON_SHOVEL)
                || hit.getType()!=HitResult.Type.BLOCK || hit.getDirection()!=Direction.UP)return false;
        var pos=hit.getBlockPos();
        if(!p.canInteractWithBlock(pos,0) || !p.level().hasChunkAt(pos))return false;
        var state=p.level().getBlockState(pos);
        return !(state.getBlock() instanceof FenceGateBlock || state.getBlock() instanceof DoorBlock)
                && state.isFaceSturdy(p.level(),pos,Direction.UP);
    }

    static boolean vanilla(PlayerInteractEvent.RightClickBlock event) {
        var block=event.getLevel().getBlockState(event.getPos()).getBlock();
        if(block instanceof DoorBlock || block instanceof FenceGateBlock)return true;
        if(busy(event.getEntity())) {
            // PASS skips the furniture container and lets Minecraft try item use, including the other hand.
            event.setCancellationResult(InteractionResult.PASS);
            event.setCanceled(true);
            return true;
        }
        return false;
    }
}
