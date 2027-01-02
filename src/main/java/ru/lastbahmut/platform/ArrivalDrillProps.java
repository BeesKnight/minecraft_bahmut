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
    private Vec3 trail;
    private int barrelStart;

    ArrivalDrillProps(ServerLevel level, Lane lane) {
        this.level = level;
        stand = StationPlan.drill(lane.id());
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
                    box(Blocks.SPRUCE_PLANKS, 4, .72, side * .82, 1.3, 1.44, .22);
                    box(Blocks.IRON_BLOCK, 4, .72, side, .46, .46, .12);
                }
                barrelStart = props.size();
                box(Blocks.POLISHED_DEEPSLATE, 4.15, 1.31, 0, 2.7, .54, .54);
                box(Blocks.NETHERITE_BLOCK, 5.38, 1.31, 0, .26, .65, .65);
                box(Blocks.BLACK_CONCRETE, 5.52, 1.31, 0, .04, .41, .41);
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

    private void box(Block block, double forward, double height, double side, double a, double b, double c) {
        var part = EntityType.BLOCK_DISPLAY.create(level);
        if (part == null) return;
        CompoundTag tag = part.saveWithoutId(new CompoundTag());
        tag.put("block_state", NbtUtils.writeBlockState(block.defaultBlockState()));
        ListTag scale = new ListTag();
        for (double v : new double[]{a,0,0,0, 0,b,0,0, 0,0,c,0, 0,0,0,1}) scale.add(FloatTag.valueOf((float)v));
        tag.put("transformation", scale);
        part.load(tag);
        part.setPos(x(forward) - a/2, stand.y() + height - b/2, z(side) - c/2);
        add(part);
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
        switch (round.lane()) {
            case HOLD -> {
                for (var man : squad) {
                    man.setPos(x(round.formation()), man.getY(), man.getZ());
                    if (age % 3 == 0) {
                        float stride = (float) Math.sin(age * .47) * 29;
                        man.setLeftLegPose(new Rotations(stride, 0, 0));
                        man.setRightLegPose(new Rotations(-stride, 0, 0));
                    }
                }
            }
            case MELEE -> {
                if (age % 40 == 27) squad.getFirst().setRightArmPose(new Rotations(-152, 0, 0));
                if (age % 40 == 0) {
                    squad.getFirst().setRightArmPose(new Rotations(-55, 0, 0));
                    if (round.counter()) dust(ParticleTypes.CRIT, 3.4, 1.3, 0, 9);
                }
            }
            case BANDAGE -> {
                if (age % 7 == 0) dust(ParticleTypes.DAMAGE_INDICATOR, 4, 1.6, 0, 1);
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
        if (trail == null && round.lane() == Lane.CANNON) {
            trail = new Vec3(x(5.5), stand.y() + 1.45, z(0));
            dust(ParticleTypes.FLASH, 5.55, 1.45, 0, 1);
            dust(ParticleTypes.CAMPFIRE_COSY_SMOKE, 5.62, 1.45, 0, 6);
            // The barrel slides back on the carriage; wheels and trail stay planted.
            for (int i = barrelStart; i < props.size(); i++) {
                Entity tube = props.get(i);
                tube.setPos(tube.getX() + .22, tube.getY(), tube.getZ());
            }
        }
        if (trail == null) trail = end;
        for (int i = 1; i <= 4; i++) {
            var at = trail.lerp(end, i * .25);
            level.sendParticles(round.lane() == Lane.BOW ? ParticleTypes.CRIT : ParticleTypes.SMOKE,
                    at.x, at.y, at.z, 1, .01, .01, .01, 0);
        }
        trail = end;
        if (round.result() != DrillRound.Result.ACTIVE && round.lane() != Lane.BOW) {
            level.sendParticles(ParticleTypes.EXPLOSION, end.x, end.y, end.z, 1, 0, 0, 0, 0);
            level.sendParticles(ParticleTypes.SNOWFLAKE, end.x, end.y, end.z, 27, .47, .34, .47, .06);
        }
    }

    void success(Lane lane) {
        if (lane == Lane.BANDAGE) {
            var patient = squad.getFirst();
            patient.setPos(x(4), stand.y(), z(0));
            patient.setHeadPose(new Rotations(0,0,0));
            patient.setBodyPose(new Rotations(0,0,0));
            box(Blocks.WHITE_WOOL, 4, 1.2, .35, .29, .20, .29);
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
    }
}
