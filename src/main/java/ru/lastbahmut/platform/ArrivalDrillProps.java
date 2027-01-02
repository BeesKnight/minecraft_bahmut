package ru.lastbahmut.platform;

import java.util.ArrayList;
import java.util.List;

import net.minecraft.core.Rotations;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.FloatTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import ru.lastbahmut.arrival.drill.DrillRound;
import ru.lastbahmut.arrival.drill.DrillRound.Lane;
import ru.lastbahmut.arrival.drill.DrillRound.Point;
import ru.lastbahmut.arrival.station.StationPlan;

/** Each prop belongs to one attempt. Timber, embankments and flags use non-colliding block displays. */
final class ArrivalDrillProps {
    static final String TAG = "lb.drill";
    private final ServerLevel level;
    private final StationPlan.Point stand;
    private final List<Entity> props = new ArrayList<>();
    private final List<ArmorStand> squad = new ArrayList<>();
    private final ArmorStand instructor;
    private final List<Entity> barrel = new ArrayList<>();
    private final List<Entity> dressing = new ArrayList<>();
    private Display.BlockDisplay grenade;
    private Vec3 trail;
    private boolean recoiled;
    private boolean failed;

    ArrivalDrillProps(ServerLevel level, Lane lane) {
        this.level = level;
        stand = StationPlan.drill(lane.id());
        instructor = instructor(lane);
        switch (lane) {
            case MELEE -> dummy(4, 0, false);
            case BANDAGE -> dummy(4, 0, true);
            case HOLD -> {
                for (int i = -1; i <= 1; i++) dummy(3, i * 1.6, false);
                for (int side : new int[]{-3, 3}) {
                    for (int at : new int[]{8, 11}) {
                        box(Blocks.SPRUCE_PLANKS, at, .95, side, .10, 1.9, .10);
                        box(Blocks.RED_WOOL, at + .35, 1.65, side, .7, .45, .08);
                    }
                }
            }
            case CANNON -> {
                box(Blocks.DARK_OAK_PLANKS, 3.2, .58, 0, 3.2, .32, .8);
                box(Blocks.IRON_BLOCK, 4, .72, 0, .24, .24, 2.2);
                for (int side : new int[]{-1, 1}) {
                    // Chamfered wooden wheels, dark tyre and two intersecting spokes.
                    box(Blocks.DARK_OAK_PLANKS, 4, .72, side * .82, .87, 1.44, .18);
                    box(Blocks.DARK_OAK_PLANKS, 4, .72, side * .82, 1.44, .87, .18);
                    box(Blocks.SPRUCE_PLANKS, 4, .72, side * .82, 1.2, 1.2, .20);
                    box(Blocks.STRIPPED_OAK_WOOD, 4, .72, side * .93, .12, 1.33, .05);
                    box(Blocks.STRIPPED_OAK_WOOD, 4, .72, side * .93, 1.33, .12, .05);
                    box(Blocks.IRON_BLOCK, 4, .72, side, .46, .46, .12);
                }
                int start = props.size();
                box(Blocks.POLISHED_DEEPSLATE, 4.15, 1.31, 0, 2.7, .54, .54);
                box(Blocks.NETHERITE_BLOCK, 5.38, 1.31, 0, .26, .65, .65);
                box(Blocks.BLACK_CONCRETE, 5.52, 1.31, 0, .04, .41, .41);
                barrel.addAll(props.subList(start, props.size()));
            }
            default -> { }
        }
    }

    private void add(Entity prop) {
        prop.addTag(TAG);
        prop.setInvulnerable(true);
        prop.setNoGravity(true);
        prop.setSilent(true);
        if (level.addFreshEntity(prop)) props.add(prop);
        else failed = true;
    }

    private ArmorStand instructor(Lane lane) {
        var soldier = new ArmorStand(level, x(.65), stand.y(), z(-2.65));
        soldier.setYRot(-35);
        soldier.setYBodyRot(-35);
        soldier.setNoBasePlate(true);
        soldier.setShowArms(true);
        soldier.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.LEATHER_HELMET));
        soldier.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.CHAINMAIL_CHESTPLATE));
        soldier.setItemSlot(EquipmentSlot.LEGS, new ItemStack(Items.LEATHER_LEGGINGS));
        soldier.setItemSlot(EquipmentSlot.FEET, new ItemStack(Items.LEATHER_BOOTS));
        soldier.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(lane == Lane.BANDAGE ? Items.PAPER : Items.STICK));
        soldier.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.WRITABLE_BOOK));
        soldier.setLeftArmPose(new Rotations(-58, -16, 0));
        soldier.setRightArmPose(new Rotations(-98, 36, 0));
        add(soldier);
        return soldier;
    }

    boolean intact() {
        if (failed) return false;
        for (var prop : props) if (prop.isRemoved()) return false;
        return true;
    }

    boolean visibleTo(ServerPlayer player) {
        return !squad.isEmpty() && player.hasLineOfSight(squad.getFirst());
    }

    private void dummy(double distance, double across, boolean wounded) {
        var man = new ArmorStand(level, x(distance), stand.y() - (wounded ? .58 : 0), z(across));
        man.setYRot(stand.id().equals(Lane.HOLD.id()) ? 90 : -90);
        man.setShowArms(true);
        man.setNoBasePlate(true);
        man.setItemSlot(EquipmentSlot.HEAD, new ItemStack(wounded ? Items.LEATHER_HELMET : Items.IRON_HELMET));
        man.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.LEATHER_CHESTPLATE));
        man.setItemSlot(EquipmentSlot.LEGS, new ItemStack(Items.LEATHER_LEGGINGS));
        man.setItemSlot(EquipmentSlot.FEET, new ItemStack(Items.LEATHER_BOOTS));
        if (wounded) {
            man.setHeadPose(new Rotations(33, 10, -14));
            man.setRightArmPose(new Rotations(-60, 25, -12));
            man.setBodyPose(new Rotations(17, 0, -10));
        } else {
            man.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.WOODEN_SWORD));
            man.setRightArmPose(new Rotations(-40, 0, 0));
        }
        squad.add(man);
        add(man);
    }

    private Display.BlockDisplay box(Block block, double forward, double height, double side, double a, double b, double c) {
        var part = EntityType.BLOCK_DISPLAY.create(level);
        if (part == null) {
            failed = true;
            return null;
        }
        CompoundTag tag = part.saveWithoutId(new CompoundTag());
        tag.put("block_state", NbtUtils.writeBlockState(block.defaultBlockState()));
        ListTag scale = new ListTag();
        for (double v : new double[]{a,0,0,0, 0,b,0,0, 0,0,c,0, 0,0,0,1}) scale.add(FloatTag.valueOf((float)v));
        tag.put("transformation", scale);
        tag.putInt("teleport_duration", 1);
        part.load(tag);
        part.setPos(x(forward) - a/2, stand.y() + height - b/2, z(side) - c/2);
        add(part);
        return part;
    }

    private double x(double forward) { return stand.x() + .5 - forward; }
    private double z(double side) { return stand.z() + .5 + side; }

    boolean target(Entity entity) { return !squad.isEmpty() && entity == squad.getFirst(); }

    void dig(int side) {
        // Raise the parapet outside the revetted walkway; a neighbour can still walk right through.
        box(Blocks.COARSE_DIRT, 4, .22, side, .94, .44, .99);
        box(Blocks.PACKED_MUD, 4, .64, side, .86, .4, .97);
        box(Blocks.SPRUCE_PLANKS, 3.48, .38, side, .12, .76, .97);
        box(Blocks.DARK_OAK_PLANKS, 3.36, .44, side + .4, .14, .88, .14);
        dust(ParticleTypes.SNOWFLAKE, 3, .18, side, 12);
    }

    private void dust(ParticleOptions type, double forward, double height, double side, int n) {
        level.sendParticles(type, x(forward), stand.y() + height, z(side), n, .12, .14, .12, .02);
    }

    void tick(DrillRound round, Point projectile) {
        int age = round.age();
        if (age == 14) instructor.setRightArmPose(new Rotations(-28, 12, 0));
        if (age % 12 == 0) {
            float glance = (float) Math.sin(age * .063);
            instructor.setHeadPose(new Rotations(5 + 6 * glance, 22 * glance, 0));
        }
        if (age % 56 == 15) dust(ParticleTypes.CLOUD, .6, 1.63, -2.38, 2);
        switch (round.lane()) {
            case HOLD -> {
                if (round.betweenFlags()) instructor.setRightArmPose(new Rotations(-147, 0, 0));
                for (var man : squad) {
                    man.setPos(x(round.formation()), man.getY(), man.getZ());
                    if (age % 3 == 0) {
                        float stride = (float) Math.sin(age * .47) * 29;
                        man.setLeftLegPose(new Rotations(stride, 0, 0));
                        man.setRightLegPose(new Rotations(-stride, 0, 0));
                        man.setLeftArmPose(new Rotations(-stride * .7f, 0, 0));
                        man.setRightArmPose(new Rotations(-36 + stride * .5f, 0, 0));
                        if (age % 12 == 0) level.sendParticles(ParticleTypes.SNOWFLAKE,
                                man.getX(), man.getY() + .09, man.getZ(), 2, .13, .04, .13, .01);
                    }
                }
            }
            case MELEE -> {
                if (age % 40 == 27 && !round.counter()) squad.getFirst().setRightArmPose(new Rotations(-152, 0, 0));
                if (age % 40 == 0) {
                    squad.getFirst().setRightArmPose(new Rotations(-55, 0, 0));
                    if (round.counter()) dust(ParticleTypes.CRIT, 3.4, 1.3, 0, 9);
                }
            }
            case BANDAGE -> {
                dress(round.wraps());
                if (age % 16 == 0 && round.wraps() == 0) dust(ParticleTypes.DAMAGE_INDICATOR, 4, 1.6, 0, 1);
            }
            case TRENCH -> {
                if (age % 5 == 0) for (int i = -1; i <= 1; i++) {
                    if (!round.dug(i)) dust(ParticleTypes.WAX_ON, 3, .08, i, 3);
                }
            }
            default -> { }
        }
        if (projectile == null) return;
        var end = new Vec3(x(projectile.forward()), stand.y() + projectile.height(), z(projectile.side()));
        if (round.lane() == Lane.GRENADE) {
            if (grenade == null) grenade = box(Blocks.POLISHED_BLACKSTONE, projectile.forward(),
                    projectile.height(), projectile.side(), .22, .22, .22);
            if (grenade != null) grenade.setPos(end.x - .11, end.y - .11, end.z - .11);
            dust(ParticleTypes.FLAME, projectile.forward(), projectile.height() + .13, projectile.side(), 1);
        }
        if (trail == null && round.lane() == Lane.CANNON) {
            trail = new Vec3(x(5.5), stand.y() + 1.45, z(0));
            dust(ParticleTypes.FLASH, 5.55, 1.45, 0, 1);
            dust(ParticleTypes.CAMPFIRE_COSY_SMOKE, 5.62, 1.45, 0, 6);
            // The barrel slides back on the carriage; wheels and trail stay planted.
            recoil(.28);
            recoiled = true;
        }
        if (trail == null) trail = end;
        for (int i = 1; i <= 4; i++) {
            var at = trail.lerp(end, i * .25);
            level.sendParticles(round.lane() == Lane.BOW ? ParticleTypes.CRIT : ParticleTypes.SMOKE,
                    at.x, at.y, at.z, 1, .01, .01, .01, 0);
        }
        trail = end;
        if (round.result() == DrillRound.Result.ACTIVE) return;
        if (round.lane() == Lane.BOW) {
            if (round.result() == DrillRound.Result.HIT) {
                // The target face is half a block nearer than its centre.
                box(Blocks.SPRUCE_PLANKS, 14.19, projectile.height(), projectile.side(), .68, .06, .06);
                box(Blocks.WHITE_WOOL, 13.93, projectile.height(), projectile.side(), .18, .13, .08);
            }
            dust(ParticleTypes.CRIT, projectile.forward() - .05, projectile.height(), projectile.side(), 7);
        } else {
            if (grenade != null) {
                props.remove(grenade);
                grenade.discard();
            }
            level.sendParticles(ParticleTypes.EXPLOSION, end.x, end.y, end.z, 1, 0, 0, 0, 0);
            level.sendParticles(ParticleTypes.SNOWFLAKE, end.x, end.y, end.z, 27, .47, .34, .47, .06);
        }
    }

    private void dress(int wraps) {
        // Interrupted dressing removes only this attempt's visible strips.
        while (dressing.size() > wraps) {
            Entity strip = dressing.removeLast();
            props.remove(strip);
            strip.discard();
        }
        if (dressing.size() < wraps) {
            var strip = box(Blocks.WHITE_WOOL, 4, .56 + dressing.size() * .075, .35, .29, .08, .29);
            if (strip != null) dressing.add(strip);
        }
    }

    private void recoil(double delta) {
        for (var tube : barrel) tube.setPos(tube.getX() + delta, tube.getY(), tube.getZ());
    }

    void settle(Lane lane, int tick) {
        if (recoiled && tick <= 14) recoil(-.02);
        if (tick == 6) instructor.setHeadPose(new Rotations(25, 0, 0));
        if (tick == 15) instructor.setHeadPose(new Rotations(0, 0, 0));
        if (lane == Lane.HOLD && tick == 1) {
            for (var man : squad) {
                man.setLeftLegPose(new Rotations(0, 0, 0));
                man.setRightLegPose(new Rotations(0, 0, 0));
                man.setLeftArmPose(new Rotations(-12, 0, 0));
                man.setRightArmPose(new Rotations(-64, 0, 0));
            }
        }
    }

    void success(Lane lane) {
        instructor.setRightArmPose(new Rotations(-122, 8, 24));
        if (lane == Lane.BANDAGE) {
            var patient = squad.getFirst();
            patient.setPos(x(4), stand.y(), z(0));
            patient.setHeadPose(new Rotations(0,0,0));
            patient.setBodyPose(new Rotations(0,0,0));
            for (var strip : dressing) strip.setPos(strip.getX(), strip.getY() + .58, strip.getZ());
        } else if (lane == Lane.MELEE) {
            squad.getFirst().setBodyPose(new Rotations(-24, 0, 8));
        }
        for (var man : squad) level.sendParticles(ParticleTypes.HAPPY_VILLAGER,
                man.getX(), man.getY() + 2, man.getZ(), 5, .15, .12, .15, .01);
        if (trail != null) level.sendParticles(ParticleTypes.HAPPY_VILLAGER,
                trail.x, trail.y, trail.z, 12, .24, .26, .24, .01);
    }

    void clear() {
        props.forEach(Entity::discard);
        props.clear();
        squad.clear();
        barrel.clear();
        dressing.clear();
    }
}
