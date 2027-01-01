package ru.lastbahmut.platform;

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

    static boolean vanilla(PlayerInteractEvent.RightClickBlock event) {
        if(busy(event.getEntity())) {
            // PASS skips the furniture container and lets Minecraft try item use, including the other hand.
            event.setCancellationResult(InteractionResult.PASS);
            event.setCanceled(true);
            return true;
        }
        var block=event.getLevel().getBlockState(event.getPos()).getBlock();
        return block instanceof DoorBlock || block instanceof FenceGateBlock;
    }
}
