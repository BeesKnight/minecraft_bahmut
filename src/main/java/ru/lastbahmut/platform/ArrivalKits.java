package ru.lastbahmut.platform;

import java.util.UUID;

import net.minecraft.core.component.DataComponents;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import ru.lastbahmut.api.Board;
import ru.lastbahmut.arrival.drill.DrillRound.Lane;
import ru.lastbahmut.arrival.drill.DrillYard.Lease;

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
        mark(player, null);
        return true;
    }

    static void issue(ServerPlayer player, Lease lease) {
        // Keep the fitted uniform visible. Exercise tools never reach Classes.recordIssue.
        Lane lane = lease.round().lane();
        player.stopUsingItem();
        player.inventoryMenu.setCarried(ItemStack.EMPTY);
        player.inventoryMenu.clearCraftingContent();
        var inventory = player.getInventory();
        inventory.items.clear();
        inventory.offhand.clear();
        inventory.setItem(inventory.selected, new ItemStack(tool(lane)));
        if (lane == Lane.BOW) inventory.setItem(9, new ItemStack(Items.ARROW));
        if (lane == Lane.MELEE) player.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.SHIELD));
        mark(player, lease.ticket());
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

    private static void mark(ServerPlayer player, UUID ticket) {
        var inventory = player.getInventory();
        for (int i = 0; i < inventory.getContainerSize(); i++) {
            var stack = inventory.getItem(i);
            if (!stack.isEmpty()) CustomData.update(DataComponents.CUSTOM_DATA, stack, tag -> {
                tag.putUUID(PRACTICE, player.getUUID());
                if (ticket != null) tag.putUUID(DRILL, ticket);
                else tag.remove(DRILL);
            });
        }
        // A round can end while the inventory is open, including a cursor stack and a partial craft.
        player.inventoryMenu.broadcastFullState();
    }

    static boolean temporary(ItemStack stack) {
        return stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).contains(PRACTICE);
    }

    static boolean training(ItemStack stack) {
        return temporary(stack) && stack.get(DataComponents.CUSTOM_DATA).copyTag().hasUUID(DRILL);
    }

    static boolean owned(ServerPlayer player, ItemStack stack) {
        if (!temporary(stack)) return false;
        var tag = stack.get(DataComponents.CUSTOM_DATA).copyTag();
        return tag.hasUUID(PRACTICE) && player.getUUID().equals(tag.getUUID(PRACTICE));
    }

    static boolean issuedTo(ServerPlayer player, ItemStack stack, Lease lease) {
        if (!owned(player, stack)) return false;
        var tag = stack.get(DataComponents.CUSTOM_DATA).copyTag();
        return tag.hasUUID(DRILL) && lease.accepts(player.getUUID(), tag.getUUID(DRILL));
    }

    /** Fallback for an unexpected dimension change or interrupted logout. Never clear a destination kit. */
    static void removePractice(ServerPlayer player) {
        if (temporary(player.getUseItem())) player.stopUsingItem();
        if (temporary(player.containerMenu.getCarried())) player.containerMenu.setCarried(ItemStack.EMPTY);
        if (temporary(player.inventoryMenu.getCarried())) player.inventoryMenu.setCarried(ItemStack.EMPTY);
        for (int i = InventoryMenu.CRAFT_SLOT_START; i < InventoryMenu.CRAFT_SLOT_END; i++) {
            var input = player.inventoryMenu.getSlot(i);
            if (temporary(input.getItem())) input.set(ItemStack.EMPTY);
        }
        var inventory = player.getInventory();
        for (int i = 0; i < inventory.getContainerSize(); i++) {
            if (temporary(inventory.getItem(i))) inventory.setItem(i, ItemStack.EMPTY);
        }
        player.inventoryMenu.broadcastChanges();
    }

    static void clear(ServerPlayer player) {
        if (!stored(player)) return;
        Participants.clearLoadout(player);
        player.inventoryMenu.broadcastChanges();
    }
}
