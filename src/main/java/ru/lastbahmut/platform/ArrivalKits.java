package ru.lastbahmut.platform;

import net.minecraft.core.component.DataComponents;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import ru.lastbahmut.api.Board;
import ru.lastbahmut.arrival.drill.DrillRound.Lane;

/** Temporary equipment lives only between the HOME snapshot and departure from the station. */
final class ArrivalKits {
    private static final String PRACTICE = "lastbahmut_practice";

    private static final String DRILL = "lastbahmut_drill";

    private ArrivalKits() {}

    static boolean ready(ServerPlayer player) {
        return stored(player) && player.isAlive() && !player.isSpectator()
                && player.containerMenu == player.inventoryMenu;
    }

    private static boolean stored(ServerPlayer player) {
        return player.level().dimension().equals(ArrivalStation.STATION) && Participants.enrolled(player);
    }

    static boolean fit(ServerPlayer player, String kit) {
        if (!ready(player) || kit == null || !Board.KITS.contains(kit)) return false;
        Participants.equip(player, kit);
        mark(player, false);
        return true;
    }

    static void issue(ServerPlayer player, Lane lane) {
        // Keep the fitted uniform visible. Exercise tools never reach Classes.recordIssue.
        player.stopUsingItem();
        player.inventoryMenu.setCarried(ItemStack.EMPTY);
        player.inventoryMenu.clearCraftingContent();
        var inventory = player.getInventory();
        inventory.items.clear();
        inventory.offhand.clear();
        inventory.setItem(inventory.selected, new ItemStack(tool(lane)));
        if (lane == Lane.BOW) inventory.setItem(9, new ItemStack(Items.ARROW));
        if (lane == Lane.MELEE) player.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.SHIELD));
        mark(player, true);
    }

    static Item tool(Lane lane) {
        return switch (lane) {
            case BOW -> Items.BOW;
            case MELEE -> Items.IRON_SWORD;
            case GRENADE -> Items.FIRE_CHARGE;
            case CANNON -> Items.FLINT_AND_STEEL;
            case HOLD -> Items.GOAT_HORN;
            case BANDAGE -> Items.PAPER;
            case TRENCH -> Items.IRON_SHOVEL;
        };
    }

    private static void mark(ServerPlayer player, boolean drill) {
        var inventory = player.getInventory();
        for (int i = 0; i < inventory.getContainerSize(); i++) {
            var stack = inventory.getItem(i);
            if (!stack.isEmpty()) CustomData.update(DataComponents.CUSTOM_DATA, stack, tag -> {
                tag.putUUID(PRACTICE, player.getUUID());
                tag.putBoolean(DRILL, drill);
            });
        }
        player.inventoryMenu.broadcastChanges();
    }

    static boolean temporary(ItemStack stack) {
        return stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).contains(PRACTICE);
    }

    static boolean training(ItemStack stack) {
        return temporary(stack) && stack.get(DataComponents.CUSTOM_DATA).copyTag().getBoolean(DRILL);
    }

    static boolean issuedTo(ServerPlayer player, ItemStack stack) {
        if (!training(stack)) return false;
        var tag = stack.get(DataComponents.CUSTOM_DATA).copyTag();
        return tag.hasUUID(PRACTICE) && player.getUUID().equals(tag.getUUID(PRACTICE));
    }

    static void clear(ServerPlayer player) {
        if (!stored(player)) return;
        Participants.clearLoadout(player);
        player.inventoryMenu.broadcastChanges();
    }
}
