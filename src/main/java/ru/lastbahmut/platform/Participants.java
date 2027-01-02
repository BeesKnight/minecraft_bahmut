package ru.lastbahmut.platform;

import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.protocol.game.ClientboundSetCarriedItemPacket;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.food.FoodData;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import ru.lastbahmut.maps.BattleMap;
import java.util.List;

final class Participants {
    static final String HOME = "lastbahmut_return";
    static boolean enrolled(ServerPlayer p) { return p.getPersistentData().contains(HOME, Tag.TAG_COMPOUND); }

    /** Match inventory only. The player's original inventory stays in their personal HOME tag. */
    record FieldState(String items,int selected,float health,int food,double x,double y,double z,float yaw,float pitch) {}

    // A seat in the introductory convoy is not a combat save point.
    private static final String SCENE = "lastbahmut_in_convoy";
    static void scene(ServerPlayer player, boolean active) {
        if (active) player.getPersistentData().putBoolean(SCENE, true);
        else player.getPersistentData().remove(SCENE);
    }

    static void copySessionTags(ServerPlayer original, ServerPlayer replacement) {
        if (!enrolled(original) || !original.getUUID().equals(replacement.getUUID())) return;
        var source = original.getPersistentData();
        replacement.getPersistentData().put(HOME, source.getCompound(HOME).copy());
        scene(replacement, source.getBoolean(SCENE));
    }

    /** Inventory.save omits both the mouse stack and the four personal crafting inputs.
     * Save those separately. The output slot is derived, never a fifth item. */
    private static CompoundTag inventory(ServerPlayer p) {
        var tag = new CompoundTag();
        tag.put("items", p.getInventory().save(new ListTag()));
        tag.putInt("slot", p.getInventory().selected);
        var carried = p.containerMenu.getCarried();
        if (!carried.isEmpty()) tag.put("carried", carried.save(p.registryAccess()));
        for (int i = InventoryMenu.CRAFT_SLOT_START; i < InventoryMenu.CRAFT_SLOT_END; i++) {
            var stack = p.inventoryMenu.getSlot(i).getItem();
            if (!stack.isEmpty()) tag.put("craft" + i, stack.save(p.registryAccess()));
        }
        p.getFoodData().addAdditionalSaveData(tag);
        return tag;
    }

    /** Closing normally merges cursor and grid back into the inventory and drops overflow.
     * Detach first so temporary items cannot spill into a player's home world. */
    private static void detach(ServerPlayer p) {
        p.stopUsingItem();
        p.containerMenu.setCarried(ItemStack.EMPTY);
        p.inventoryMenu.setCarried(ItemStack.EMPTY);
        p.inventoryMenu.clearCraftingContent();
    }

    static void clearLoadout(ServerPlayer p) {
        detach(p);
        if (p.containerMenu != p.inventoryMenu) p.closeContainer();
        p.getInventory().clearContent();
    }

    private static void loadInventory(ServerPlayer p, CompoundTag tag) {
        clearLoadout(p);
        p.getInventory().load(tag.getList("items", Tag.TAG_COMPOUND));
        p.getInventory().selected = Math.clamp(tag.getInt("slot"), 0, 8);
        if (!p.isFakePlayer()) p.connection.send(new ClientboundSetCarriedItemPacket(p.getInventory().selected));
        for (int i = InventoryMenu.CRAFT_SLOT_START; i < InventoryMenu.CRAFT_SLOT_END; i++) {
            if (tag.contains("craft" + i)) p.inventoryMenu.getSlot(i).set(
                    ItemStack.parseOptional(p.registryAccess(), tag.getCompound("craft" + i)));
        }
        if (tag.contains("carried")) p.inventoryMenu.setCarried(
                ItemStack.parseOptional(p.registryAccess(), tag.getCompound("carried")));
        p.getFoodData().readAdditionalSaveData(tag);
    }

    static void capture(ServerPlayer p, Match.Member member) {
        if (p.getPersistentData().getBoolean(SCENE)) return;
        member.field = new FieldState(inventory(p).toString(), p.getInventory().selected, p.getHealth(),
                p.getFoodData().getFoodLevel(), p.getX(), p.getY(), p.getZ(), p.getYRot(), p.getXRot());
        if (p.hasDisconnected()) {
            // Player.remove runs after the logout event. Vanilla would drop both stacks onto the
            // ground, then restore would recreate them from the journal on the next login.
            detach(p);
            member.needsRestore = true; // Match.bytes must not overwrite this snapshot during logout.
        }
    }

    static boolean reconcile(ServerLevel level, ServerPlayer p, Match.Member member) {
        var snapshot = member.field;
        if (!member.needsRestore || snapshot == null || !enrolled(p) || p.serverLevel() != level) return false;
        try {
            var tag = net.minecraft.nbt.TagParser.parseTag(snapshot.items());
            loadInventory(p, tag);
            p.setGameMode(member.down > 0 || member.respawn > 0 ? GameType.SPECTATOR : GameType.ADVENTURE);
            p.teleportTo(level, snapshot.x(), snapshot.y(), snapshot.z(), snapshot.yaw(), snapshot.pitch());
            p.setHealth(Math.max(1, Math.min(p.getMaxHealth(), snapshot.health())));
            p.getFoodData().setFoodLevel(snapshot.food());
            member.needsRestore = false;
            p.inventoryMenu.broadcastChanges();
            return true;
        } catch (com.mojang.brigadier.exceptions.CommandSyntaxException ex) {
            throw new IllegalStateException("Cannot restore match inventory", ex);
        }
    }

    static void stash(ServerPlayer p, Match.Member member) {
        member.pausedKit = inventory(p).toString();
        member.pausedHealth = p.getHealth();
        member.pausedFood = p.getFoodData().getFoodLevel();
    }

    static void unstash(ServerPlayer p, Match.Member member) {
        if (member.pausedKit == null) return;
        try {
            var saved = net.minecraft.nbt.TagParser.parseTag(member.pausedKit);
            loadInventory(p, saved);
            p.setHealth(Math.max(1, member.pausedHealth));
            p.getFoodData().setFoodLevel(member.pausedFood);
            member.pausedKit = null;
            p.inventoryMenu.broadcastChanges();
        } catch (com.mojang.brigadier.exceptions.CommandSyntaxException ex) {
            throw new IllegalStateException("Cannot restore match inventory", ex);
        }
    }

    /** Preserve once, even across station → scene → field → station. */
    static void preserve(ServerPlayer player) {
        if (enrolled(player)) return;
        // A workbench can return its own ingredients on close. Let it do that in the source world.
        if (player.containerMenu != player.inventoryMenu) {
            var mouse = player.containerMenu.getCarried();
            player.containerMenu.setCarried(ItemStack.EMPTY);
            player.closeContainer();
            player.inventoryMenu.setCarried(mouse);
        }
        var tag = inventory(player);
        tag.putString("world", player.level().dimension().location().toString());
        tag.putDouble("x", player.getX());
        tag.putDouble("y", player.getY());
        tag.putDouble("z", player.getZ());
        tag.putFloat("yaw", player.getYRot());
        tag.putFloat("pitch", player.getXRot());
        tag.putInt("mode", player.gameMode.getGameModeForPlayer().getId());
        tag.putFloat("health", player.getHealth());
        tag.putFloat("absorption", player.getAbsorptionAmount());
        tag.putInt("air", player.getAirSupply());
        tag.putInt("fire", player.getRemainingFireTicks());
        tag.putInt("frozen", player.getTicksFrozen());
        tag.putInt("level", player.experienceLevel);
        tag.putInt("xp", player.totalExperience);
        tag.putFloat("progress", player.experienceProgress);
        player.getAbilities().addSaveData(tag);
        var effects = new ListTag();
        player.getActiveEffects().forEach(effect -> effects.add(effect.save()));
        tag.put("effects", effects);
        player.getPersistentData().put(HOME, tag);
        clearLoadout(player);
        player.experienceLevel = player.totalExperience = 0;
        player.experienceProgress = 0;
        resetVitals(player);
    }

    static void resetVitals(ServerPlayer p) {
        p.removeAllEffects();
        p.setAbsorptionAmount(0);
        p.setAirSupply(p.getMaxAirSupply());
        p.clearFire();
        p.setTicksFrozen(0);
        p.fallDistance = 0;
        p.setDeltaMovement(Vec3.ZERO);
        p.setHealth(p.getMaxHealth());
        var food = new CompoundTag();
        new FoodData().addAdditionalSaveData(food);
        p.getFoodData().readAdditionalSaveData(food);
    }

    static void enter(ServerLevel level, ServerPlayer player, Match m, Match.Member member) {
        if (enrolled(player)) return;
        preserve(player);
        var pos = m.map.spawn(true);
        if (member.needsRestore || member.pausedKit != null) {
            player.setGameMode(member.down > 0 || member.respawn > 0 ? GameType.SPECTATOR : GameType.ADVENTURE);
            player.teleportTo(level, pos.x()+0.5, pos.y(), pos.z()+0.5, 0, 0);
        } else spawn(level, player, pos, member);
    }

    static void spawn(ServerLevel level, ServerPlayer p, BattleMap.Point pos, Match.Member member) {
        p.setGameMode(GameType.ADVENTURE);
        p.teleportTo(level, pos.x()+0.5, pos.y(), pos.z()+0.5, 0, 0);
        p.setHealth(p.getMaxHealth());
        p.getFoodData().setFoodLevel(20);
        member.down = 0;
        member.respawn = 0;
        member.fieldRevived = false;
        equip(p, member.kit);
    }

    static void leave(ServerPlayer p) {
        if (!enrolled(p)) return;
        var home = p.getPersistentData().getCompound(HOME);
        var server = p.serverLevel().getServer();
        var level = server.getLevel(ResourceKey.create(Registries.DIMENSION, ResourceLocation.parse(home.getString("world"))));
        // A cancelled transfer must leave both the home snapshot and the temporary loadout
        // intact. Detach first so a vanilla container close cannot drop the cursor or the grid.
        var current = inventory(p);
        clearLoadout(p);
        if (level == null) {
            level = server.overworld();
            var pos = level.getSharedSpawnPos();
            p.teleportTo(level, pos.getX()+0.5, pos.getY(), pos.getZ()+0.5, 0, 0);
        } else p.teleportTo(level, home.getDouble("x"), home.getDouble("y"), home.getDouble("z"),
                home.getFloat("yaw"), home.getFloat("pitch"));
        if (p.serverLevel() != level) {
            loadInventory(p, current);
            p.inventoryMenu.broadcastChanges();
            return;
        }
        p.setGameMode(GameType.byId(home.getInt("mode")));
        p.getAbilities().loadSaveData(home);
        if (!p.isFakePlayer()) p.onUpdateAbilities();
        p.setDeltaMovement(Vec3.ZERO);
        p.fallDistance = 0;
        loadInventory(p, home);
        p.removeAllEffects();
        for (var entry : home.getList("effects", Tag.TAG_COMPOUND)) {
            var effect = MobEffectInstance.load((CompoundTag) entry);
            if (effect != null) p.addEffect(effect);
        }
        p.setHealth(Math.min(home.getFloat("health"), p.getMaxHealth()));
        p.setAbsorptionAmount(home.getFloat("absorption"));
        p.setAirSupply(home.getInt("air"));
        p.setRemainingFireTicks(home.getInt("fire"));
        p.setTicksFrozen(home.getInt("frozen"));
        p.experienceLevel = home.getInt("level");
        p.totalExperience = home.getInt("xp");
        p.experienceProgress = home.getFloat("progress");
        scene(p, false);
        p.getPersistentData().remove(HOME);
        p.inventoryMenu.broadcastChanges();
    }

    static void equip(ServerPlayer p, String kit) {
        clearLoadout(p);
        boolean heavy = kit.equals("knight");
        boolean viking = kit.equals("viking");
        p.setItemSlot(EquipmentSlot.CHEST, new ItemStack(heavy ? Items.IRON_CHESTPLATE : viking ? Items.CHAINMAIL_CHESTPLATE : Items.LEATHER_CHESTPLATE));
        p.setItemSlot(EquipmentSlot.HEAD, new ItemStack(heavy ? Items.IRON_HELMET : Items.LEATHER_HELMET));
        p.setItemSlot(EquipmentSlot.LEGS, new ItemStack(heavy ? Items.IRON_LEGGINGS : Items.LEATHER_LEGGINGS));
        p.setItemSlot(EquipmentSlot.FEET, new ItemStack(Items.LEATHER_BOOTS));
        List<Item> tools = switch (kit) {
            case "viking" -> List.of(Items.IRON_AXE, Items.SHIELD);
            case "sniper" -> List.of(Items.BOW, Items.SPYGLASS);
            case "archer" -> List.of(Items.CROSSBOW);
            case "engineer" -> List.of(Items.IRON_SWORD, Items.IRON_SHOVEL, Items.IRON_AXE);
            case "medic" -> List.of(Items.IRON_SWORD, Items.HONEY_BOTTLE);
            case "scout" -> List.of(Items.STONE_SWORD, Items.SPYGLASS, Items.PAPER);
            case "sapper" -> List.of(Items.IRON_SWORD, Items.IRON_SHOVEL, Items.FIRE_CHARGE);
            case "officer" -> List.of(Items.IRON_SWORD, Items.COMPASS, Items.MAP);
            default -> List.of(Items.IRON_SWORD, Items.SHIELD);
        };
        for (Item item : tools) {
            var stack = new ItemStack(item);
            if (item == Items.CROSSBOW) stack.enchant(p.registryAccess().lookupOrThrow(Registries.ENCHANTMENT)
                    .getOrThrow(net.minecraft.world.item.enchantment.Enchantments.QUICK_CHARGE),2);
            p.getInventory().add(stack);
        }
        if(!tools.contains(Items.IRON_SHOVEL))p.getInventory().add(new ItemStack(Items.IRON_SHOVEL));
        if(!tools.contains(Items.IRON_AXE))p.getInventory().add(new ItemStack(Items.IRON_AXE));
        if (tools.contains(Items.BOW) || tools.contains(Items.CROSSBOW)) p.getInventory().add(new ItemStack(Items.ARROW,64));
        p.getInventory().add(new ItemStack(Items.PAPER, kit.equals("medic") ? 8 : 2));
        if (kit.equals("medic")) p.getInventory().add(new ItemStack(Items.HONEY_BOTTLE,3));
        p.getInventory().add(new ItemStack(Items.BREAD,8));
        p.inventoryMenu.broadcastChanges();
    }
}
