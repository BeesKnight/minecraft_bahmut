package ru.lastbahmut.platform;

import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EquipmentSlot;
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

    static void capture(ServerPlayer p,Match.Member member) {
        var tag=new CompoundTag();
        tag.put("items",p.getInventory().save(new ListTag()));
        // The carried stack is not part of Inventory.save.
        var carried=p.containerMenu.getCarried();
        if(!carried.isEmpty())tag.put("carried",carried.save(p.registryAccess()));
        member.field=new FieldState(tag.toString(),p.getInventory().selected,p.getHealth(),p.getFoodData().getFoodLevel(),
                p.getX(),p.getY(),p.getZ(),p.getYRot(),p.getXRot());
    }

    static boolean reconcile(ServerLevel level,ServerPlayer p,Match.Member member) {
        var snapshot=member.field;
        if(!member.needsRestore || snapshot==null || !enrolled(p) || p.serverLevel()!=level)return false;
        try {
            var tag=net.minecraft.nbt.TagParser.parseTag(snapshot.items());
            p.containerMenu.setCarried(ItemStack.EMPTY);
            p.closeContainer();
            p.getInventory().load(tag.getList("items",Tag.TAG_COMPOUND));
            if(tag.contains("carried")) {
                var item=ItemStack.parseOptional(p.registryAccess(),tag.getCompound("carried"));
                if(!item.isEmpty())p.getInventory().add(item);
            }
            p.getInventory().selected=Math.clamp(snapshot.selected(),0,8);
            p.setGameMode(member.down>0 || member.respawn>0 ? GameType.SPECTATOR : GameType.ADVENTURE);
            p.teleportTo(level,snapshot.x(),snapshot.y(),snapshot.z(),snapshot.yaw(),snapshot.pitch());
            p.setHealth(Math.max(1,Math.min(p.getMaxHealth(),snapshot.health())));
            p.getFoodData().setFoodLevel(snapshot.food());
            member.needsRestore=false;
            p.inventoryMenu.broadcastChanges();
            return true;
        } catch(com.mojang.brigadier.exceptions.CommandSyntaxException ex) {
            throw new IllegalStateException("Cannot restore match inventory",ex);
        }
    }

    static void stash(ServerPlayer p, Match.Member member) {
        p.closeContainer();
        CompoundTag contents = new CompoundTag();
        contents.put("items",p.getInventory().save(new ListTag()));
        member.pausedKit = contents.toString();
        member.pausedHealth = p.getHealth();
        member.pausedFood = p.getFoodData().getFoodLevel();
    }

    static void unstash(ServerPlayer p, Match.Member member) {
        if (member.pausedKit == null) return;
        try {
            var saved = net.minecraft.nbt.TagParser.parseTag(member.pausedKit);
            p.getInventory().load(saved.getList("items",Tag.TAG_COMPOUND));
            p.setHealth(Math.max(1,member.pausedHealth));
            p.getFoodData().setFoodLevel(member.pausedFood);
            member.pausedKit=null;
            p.inventoryMenu.broadcastChanges();
        } catch (com.mojang.brigadier.exceptions.CommandSyntaxException ex) {
            throw new IllegalStateException("Cannot restore match inventory",ex);
        }
    }

    static void enter(ServerLevel level, ServerPlayer player, Match m, Match.Member member) {
        if (enrolled(player)) return;
        player.closeContainer();
        CompoundTag tag = new CompoundTag();
        tag.putString("world", player.level().dimension().location().toString());
        tag.putDouble("x", player.getX());
        tag.putDouble("y", player.getY());
        tag.putDouble("z", player.getZ());
        tag.putFloat("yaw", player.getYRot());
        tag.putFloat("pitch", player.getXRot());
        tag.putInt("mode", player.gameMode.getGameModeForPlayer().getId());
        tag.put("items", player.getInventory().save(new ListTag()));
        tag.putFloat("health", player.getHealth());
        tag.putInt("food", player.getFoodData().getFoodLevel());
        player.getPersistentData().put(HOME, tag);
        spawn(level, player, m.map.spawn(true), member);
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
        p.closeContainer();
        CompoundTag home = p.getPersistentData().getCompound(HOME);
        var server = p.serverLevel().getServer();
        var level = server.getLevel(ResourceKey.create(Registries.DIMENSION, ResourceLocation.parse(home.getString("world"))));
        if (level == null) {
            var pos = server.overworld().getSharedSpawnPos();
            p.teleportTo(server.overworld(), pos.getX()+0.5, pos.getY(), pos.getZ()+0.5, 0, 0);
        } else p.teleportTo(level, home.getDouble("x"), home.getDouble("y"), home.getDouble("z"),
                home.getFloat("yaw"), home.getFloat("pitch"));
        p.setGameMode(GameType.byId(home.getInt("mode")));
        p.getInventory().clearContent();
        p.getInventory().load(home.getList("items", Tag.TAG_COMPOUND));
        p.setHealth(Math.min(home.getFloat("health"), p.getMaxHealth()));
        p.getFoodData().setFoodLevel(home.getInt("food"));
        p.getPersistentData().remove(HOME);
        p.inventoryMenu.broadcastChanges();
    }

    static void equip(ServerPlayer p, String kit) {
        p.getInventory().clearContent();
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
