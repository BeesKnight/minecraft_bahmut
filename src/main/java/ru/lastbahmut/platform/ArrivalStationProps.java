package ru.lastbahmut.platform;

import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.function.Consumer;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.FloatTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.npc.VillagerProfession;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import ru.lastbahmut.arrival.station.StationPlan;
import ru.lastbahmut.arrival.contract.Contract;

/** Static props are saved in their own dimension. Stable identities let a loaded chunk keep its
 * clerk, sign and mounts, or replace a missing prop without cloning it on each visit. */
final class ArrivalStationProps {
    private static final String PREFIX = "lastbahmut.02.station.";
    private final ServerLevel level;

    private ArrivalStationProps(ServerLevel level) { this.level = level; }

    static void refresh(ServerLevel level) {
        var scene = new ArrivalStationProps(level);
        scene.signs();
        scene.office();
        scene.stable();
        scene.staff();
    }

    private static UUID identity(String key) {
        return UUID.nameUUIDFromBytes(("lastbahmut:station/"+key).getBytes(StandardCharsets.UTF_8));
    }

    /** Animate existing actors only. A missing chunk is never loaded to play a gesture. */
    static void animate(ServerLevel level, long tick, boolean departure) {
        var scene = new ArrivalStationProps(level);
        scene.patrol("porter", 15.5, -9.5, 5.5, tick, departure);
        scene.patrol("quartermaster", -17.5, -8.5, 3.5, tick + 53, false);
        var signalman = scene.worker("signalman");
        if (signalman != null) {
            signalman.setYHeadRot(departure ? -90 : -40);
            if (departure && tick%40 == 0) signalman.swing(InteractionHand.MAIN_HAND);
        }
        var clerk = scene.worker("clerk");
        if (clerk != null && level.getNearestPlayer(clerk, 5) == null) {
            clerk.setXRot(16);
            clerk.setYHeadRot((float)(8 * Math.sin(tick*.04)));
            if (tick%64 == 0) clerk.swing(InteractionHand.MAIN_HAND);
        }
        var quill = level.getEntity(identity("item/quill"));
        if (quill != null) {
            double sway = Math.sin(tick*.14);
            quill.moveTo(10.64 + .065*sway, 65.38 + .02*Math.cos(tick*.14), .55, 10, (float)(sway*12));
        }
        for (String id : new String[]{"draft", "horse/0", "horse/1"}) {
            if (!(level.getEntity(identity(id)) instanceof Mob horse)) continue;
            float look = (float)(Math.sin(tick*.045 + id.hashCode()%12)*14);
            horse.setYHeadRot(horse.getYRot() + look);
            horse.setXRot((float)(Math.sin(tick*.06)*4));
            if (tick%32 == 0 && level.getNearestPlayer(horse, 18) != null)
                level.sendParticles(net.minecraft.core.particles.ParticleTypes.CLOUD,
                        horse.getX(),horse.getY()+1.55,horse.getZ()+(id.equals("draft")?-1:1),
                        1,.06,.05,.06,.009);
        }
    }

    private Mob worker(String id) {
        return level.getEntity(identity(id)) instanceof Mob actor ? actor : null;
    }

    private void patrol(String id, double x, double north, double south, long tick, boolean departure) {
        var worker = worker(id);
        if (worker == null) return;
        // A brief pause at each end lets the porter check the freight and the quartermaster
        // face the uniforms. No pathfinding, interactions or moving hitboxes on the main walk.
        int phase = (int)(tick%400);
        boolean returning = phase >= 200;
        double fraction = Math.clamp((phase%200 - 20)/160., 0, 1);
        double z = north + (south-north)*(returning ? 1-fraction : fraction);
        if (departure) z = north;
        double delta = Math.clamp(z - worker.getZ(), -.42, .42);
        z = worker.getZ() + delta;
        boolean paused = delta == 0;
        float yaw = paused ? (id.equals("porter") ? -90 : 90) : delta < 0 ? 180 : 0;
        worker.moveTo(x, 64, z, yaw, 0);
        worker.setYBodyRot(yaw);
        worker.setYHeadRot(yaw);
        if (paused && phase%40 == 0) worker.swing(InteractionHand.MAIN_HAND);
    }

    private void staff() {
        place("porter",EntityType.VILLAGER,15.5,64,-9.5,0,0,
                v -> v.setVillagerData(v.getVillagerData().setProfession(VillagerProfession.MASON)));
        place("quartermaster",EntityType.VILLAGER,-17.5,64,-8.5,0,0,
                v -> v.setVillagerData(v.getVillagerData().setProfession(VillagerProfession.ARMORER)));
        place("signalman",EntityType.VILLAGER,-8.5,64,-27.5,-40,0,
                v -> v.setVillagerData(v.getVillagerData().setProfession(VillagerProfession.CARTOGRAPHER)));
    }

    private <E extends Entity> E place(String key, EntityType<E> type, double x, double y, double z,
                                       float yaw, float pitch, Consumer<E> dress) {
        if (!level.isPositionEntityTicking(BlockPos.containing(x,y,z))) return null;
        UUID id = identity(key);
        Entity previous = level.getEntity(id);
        if (previous != null) return type.tryCast(previous);
        E entity = type.create(level);
        if (entity==null) return null;
        dress.accept(entity);
        entity.setUUID(id);
        entity.addTag(ArrivalStation.TAG);
        entity.setInvulnerable(true);
        entity.setNoGravity(true);
        entity.setSilent(true);
        entity.noPhysics = true;
        entity.moveTo(x,y,z,yaw,pitch);
        if (entity instanceof Mob mob) {
            mob.setPersistenceRequired();
            mob.setNoAi(true);
            mob.setCanPickUpLoot(false);
            mob.setYBodyRot(yaw);
            mob.setYHeadRot(yaw);
        }
        return level.addFreshEntity(entity) ? entity : null;
    }

    private net.minecraft.world.entity.Display.TextDisplay label(
            String key, double x, double y, double z, Component title, float size) {
        return place("label/"+key, EntityType.TEXT_DISPLAY,x,y,z,0,0, display -> {
            var data = display.saveWithoutId(new CompoundTag());
            data.putString("text", Component.Serializer.toJson(title,level.registryAccess()));
            data.putString("billboard","center");
            data.putInt("line_width",240);
            data.putInt("background",0xBB281B11);
            data.putFloat("view_range",size<1 ? .28f : 1f);
            data.putBoolean("shadow",true);
            data.put("transformation",scale(size,size,size));
            display.load(data);
        });
    }

    /** Both physical boards remain readable while a player walks past, without chat or a screen. */
    static void departures(ServerLevel level, Contract.View view, boolean locked) {
        var scene = new ArrivalStationProps(level);
        var ready = view.ready();
        String key = !locked ? "choose" : !ready.map() ? "map" : !ready.yard() ? "yard" :
                !ready.route() ? "road" : !ready.seats() ? "seats" : "front";
        String prefix = "lastbahmut.02.paper.";
        long count = view.members().stream().filter(Contract.Member::signed).count();
        Component line = view.departed() ? Component.translatable(prefix+"reinforcements")
                : view.remaining() > 0 ? Component.translatable(prefix+"countdown", (view.remaining()+19)/20)
                : Component.translatable(prefix+"count", count, view.members().size())
                        .append(" · ").append(Component.translatable(prefix+key));
        if (!view.departed() && ready.all() && count < view.members().size())
            line = line.copy().append(" · ").append(Component.translatable(prefix+"wait"));
        for (var point : StationPlan.POINTS) {
            if (point.kind() != StationPlan.Kind.BOARD) continue;
            scene.updateLabel("status/"+point.x(), point.x()+.5, 68.25, point.z()+.5, line, .85f);
            // Put the roll on the face of the board. The two columns have a fixed
            // reading order and do not move when an individual signs.
            for (int column = 0; column < 2; column++) {
                var names = Component.empty();
                int start = column * 6;
                for (int i = start; !view.departed() && i < Math.min(start+6, view.members().size()); i++) {
                    var member = view.members().get(i);
                    if (i > start) names.append("\n");
                    names.append(Component.literal(member.signed() ? "✓ " : "· ")
                            .withStyle(member.signed() ? ChatFormatting.GREEN : ChatFormatting.GOLD));
                    names.append(Component.literal(member.name())).append("  ");
                    names.append(Component.translatable(member.kit().isEmpty() ? prefix+"unassigned"
                            : "lastbahmut.02.kit."+member.kit()));
                }
                scene.updateLabel("roll/"+point.x()+"/"+column, point.x()+.5+(column==0?-.92:.92),
                        65.05, point.z()+1.09, names, .32f);
            }
        }
    }

    private void updateLabel(String key, double x, double y, double z, Component title, float size) {
        var display = label(key, x, y, z, title, size);
        if (display == null) return;
        var json = Component.Serializer.toJson(title, level.registryAccess());
        if (json.equals(display.getPersistentData().getString("lbDeparture"))) return;
        var data = display.saveWithoutId(new CompoundTag());
        data.putString("text", json);
        if (key.startsWith("roll/")) {
            data.putString("billboard", "fixed");
            data.putInt("line_width", 212);
            data.putInt("background", 0xD3211B14);
            data.putFloat("view_range", .14f);
        }
        display.load(data);
        display.getPersistentData().putString("lbDeparture", json);
    }

    private static ListTag scale(float width, float height, float depth) {
        var matrix = new ListTag();
        for (float f : new float[]{width,0,0,0, 0,height,0,0, 0,0,depth,0, 0,0,0,1})
            matrix.add(FloatTag.valueOf(f));
        return matrix;
    }

    private static Component name(String id) { return Component.translatable(PREFIX+id); }

    private void signs() {
        label("left",-4.5,67.1,16.5,Component.literal("← ").append(name("barracks")),1.02f);
        label("right",5.5,67.1,16.5,Component.empty().append(name("office")).append(" →"),1.02f);
        label("barracks",-16.5,69.3,9.3,name("barracks"),1.42f);
        label("office",11.5,69.5,9.3,name("office"),1.42f);
        label("gate",.5,70.15,-30.8,name("gate"),1.45f);
        label("desk_door",7.75,67.1,-6.5,name("table"),1.05f);
        label("range",-20.5,66.4,15.1,Component.literal("← ").append(name("range")),1.1f);
        label("range_north",-26.5,66.4,-17.9,Component.literal("← ").append(name("range")),1.1f);
        label("return",-38.5,66.4,15.1,Component.empty().append(name("square")).append(" →"),1.1f);
        label("return_north",-38.5,66.4,-16.9,Component.empty().append(name("square")).append(" →"),1.1f);
        label("uniform_exit",-16.5,67.1,6.6,Component.empty().append(name("office")).append(" ←"),.88f);
        label("office_exit",11.5,67.1,6.6,Component.empty().append(name("square")).append(" →"),.88f);
        for (var p : StationPlan.POINTS) {
            Component text = switch (p.kind()) {
                case KIT -> Component.translatable("lastbahmut.02.kit."+p.id());
                case DRILL -> Component.translatable("lastbahmut.02.drill."+p.id());
                case BOARD -> name("board");
                case TABLE -> name("table");
                case CONTRACT -> name("sign");
                case HOME -> name("home");
            };
            String id = p.kind()+"/"+p.x()+"/"+p.z();
            boolean uniform = p.kind()==StationPlan.Kind.KIT;
            boolean board = p.kind()==StationPlan.Kind.BOARD;
            var caption = Component.translatable(PREFIX+"touch",text).withStyle(ChatFormatting.GOLD);
            double y = uniform ? 67.12 : board ? 67.65 : p.y()+1.65;
            label(id,p.x()+.5,y,p.z()+.5,caption,uniform ? .69f : board ? 1.07f : .85f);
            if (uniform) mannequin(p);
            if (board) {
                for (int side : new int[]{-1,1})
                    item(id+side,Items.PAPER,p.x()+.5+side,64.54,p.z()+1.04,0,0,.53f);
            }
        }
    }

    private void mannequin(StationPlan.Point point) {
        String kit = point.id();
        place("kit/"+kit,EntityType.ARMOR_STAND,point.x()+.5,65,point.z()+.5,-90,0,stand -> {
            var data = stand.saveWithoutId(new CompoundTag());
            data.putBoolean("Marker",true);
            data.putBoolean("ShowArms",true);
            data.putBoolean("NoBasePlate",true);
            data.putInt("DisabledSlots",0x3f3f3f);
            stand.load(data);
            boolean heavy = kit.equals("knight");
            Item top = heavy ? Items.IRON_CHESTPLATE : kit.equals("viking")
                    ? Items.CHAINMAIL_CHESTPLATE : Items.LEATHER_CHESTPLATE;
            stand.setItemSlot(EquipmentSlot.HEAD,new ItemStack(heavy ? Items.IRON_HELMET : Items.LEATHER_HELMET));
            stand.setItemSlot(EquipmentSlot.CHEST,new ItemStack(top));
            stand.setItemSlot(EquipmentSlot.LEGS,new ItemStack(heavy ? Items.IRON_LEGGINGS : Items.LEATHER_LEGGINGS));
            stand.setItemSlot(EquipmentSlot.FEET,new ItemStack(Items.LEATHER_BOOTS));
            Item tool = switch (kit) {
                case "viking" -> Items.IRON_AXE;
                case "sniper" -> Items.BOW;
                case "archer" -> Items.CROSSBOW;
                case "engineer" -> Items.IRON_SHOVEL;
                case "medic" -> Items.HONEY_BOTTLE;
                case "scout" -> Items.SPYGLASS;
                case "sapper" -> Items.FIRE_CHARGE;
                case "officer" -> Items.COMPASS;
                default -> Items.IRON_SWORD;
            };
            stand.setItemSlot(EquipmentSlot.MAINHAND,new ItemStack(tool));
            if (heavy || kit.equals("viking")) stand.setItemSlot(EquipmentSlot.OFFHAND,new ItemStack(Items.SHIELD));
        });
    }

    private void item(String key, Item item, double x, double y, double z, float yaw, float pitch, float size) {
        place("item/"+key,EntityType.ITEM_DISPLAY,x,y,z,yaw,pitch,display -> {
            var data = display.saveWithoutId(new CompoundTag());
            data.put("item",new ItemStack(item).save(level.registryAccess()));
            data.putString("item_display","fixed");
            data.put("transformation",scale(size,size,size));
            display.load(data);
        });
    }

    private void model(String key, Block tile, double x, double y, double z, float w, float h, float d) {
        place("block/"+key,EntityType.BLOCK_DISPLAY,x,y,z,0,0,display -> {
            var data = display.saveWithoutId(new CompoundTag());
            data.put("block_state",NbtUtils.writeBlockState(tile.defaultBlockState()));
            data.put("transformation",scale(w,h,d));
            display.load(data);
        });
    }

    private void office() {
        attendant("clerk",VillagerProfession.LIBRARIAN,11.5,64,-.7,0);
        item("contract",Items.WRITABLE_BOOK,11.5,65.14,.5,0,-66,.86f);
        model("ink",Blocks.BLACK_CONCRETE,10.43,65,.44,.24f,.2f,.24f);
        item("quill",Items.FEATHER,10.64,65.38,.55,10,0,.64f);
        model("wax",Blocks.RED_WOOL,12.3,65,.58,.23f,.04f,.23f);
        model("seal",Blocks.GOLD_BLOCK,12.53,65,.31,.21f,.1f,.21f);
        model("handle",Blocks.DARK_OAK_PLANKS,12.58,65.1,.36,.11f,.22f,.11f);
        // Relief with a blue river, a timber bridge and a four-tower fort.
        model("terrain",Blocks.GREEN_TERRACOTTA,10.1,65,-9.9,2.8f,.08f,2.8f);
        model("river",Blocks.CYAN_WOOL,10.14,65.08,-8.29,2.72f,.02f,.22f);
        model("bridge",Blocks.SPRUCE_PLANKS,11.24,65.1,-8.45,.42f,.07f,.56f);
        model("fort",Blocks.STONE_BRICKS,10.97,65.08,-9.57,.96f,.27f,.78f);
        for (int i=0; i<4; i++)
            model("tower/"+i,Blocks.STONE_BRICKS,10.91+(i%2)*.91,65.08,-9.61+(i/2)*.7,.18f,.48f,.18f);
        model("flag",Blocks.RED_WOOL,11.41,65.35,-9.18,.27f,.22f,.04f);
        item("compass",Items.COMPASS,12.45,65.15,-7.55,0,-90,.47f);
    }

    private void attendant(String id, VillagerProfession job, double x, double y, double z, float yaw) {
        var actor = place(id,EntityType.VILLAGER,x,y,z,yaw,0,v -> {
            v.setVillagerData(v.getVillagerData().setProfession(job));
            v.setCustomName(name(id));
            v.setCustomNameVisible(true);
        });
        if (actor!=null) {
            var visitor = level.getNearestPlayer(actor,5);
            if (visitor!=null) actor.lookAt(visitor,38,18);
            else actor.setYHeadRot(yaw);
        }
    }

    private void stable() {
        attendant("groom",VillagerProfession.LEATHERWORKER,-10.5,64,-23.5,0);
        // A parked freight sledge in the loading bay, free of seats and campaign inventory.
        for (int side : new int[]{-1,1}) {
            double x=12.5+side*.79;
            model("runner"+side,Blocks.DARK_OAK_PLANKS,x,64.04,-20.3,.16f,.14f,3.69f);
            model("bow"+side,Blocks.DARK_OAK_PLANKS,x,64.18,-20.3,.16f,.39f,.21f);
            model("rail"+side,Blocks.SPRUCE_PLANKS,x,64.51,-20,.16f,.57f,3.05f);
            model("shaft"+side,Blocks.SPRUCE_PLANKS,x,64.83,-22.77,.12f,.12f,2.77f);
        }
        model("deck",Blocks.SPRUCE_PLANKS,11.72,64.29,-20,1.68f,.24f,3);
        model("front",Blocks.DARK_OAK_PLANKS,11.72,64.53,-20,1.68f,.67f,.14f);
        model("bales",Blocks.HAY_BLOCK,11.94,64.53,-18.68,1.17f,.8f,1.43f);
        model("cover",Blocks.GREEN_WOOL,11.93,65.34,-18.69,1.19f,.09f,1.45f);
        place("draft",EntityType.HORSE,12.5,64,-22.4,180,0,horse -> {});
        for (int i=0; i<2; i++)
            place("horse/"+i,EntityType.HORSE,-17.5+4*i,64,-25.5,0,0,horse -> {});
    }
}
