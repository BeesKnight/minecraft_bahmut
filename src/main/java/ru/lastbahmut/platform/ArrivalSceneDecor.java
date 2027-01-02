package ru.lastbahmut.platform;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.FloatTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import ru.lastbahmut.arrival.scene.ConvoyRoute;
import ru.lastbahmut.arrival.scene.ConvoyRoute.Point;
import ru.lastbahmut.arrival.scene.ConvoyRoute.Pose;

/**
 * Roadside vignettes are views, never additions to the army. Nothing here
 * places blocks, produces a drop, spends ammunition or mutates a campaign.
 */
final class ArrivalSceneDecor {
    private static final String AMBULANCE = "arrival-return";
    private final List<Entity> wreckage = new ArrayList<>();
    private final List<Entity> cottage = new ArrayList<>();
    private final Mob[] soldiers = new Mob[5];

    void clear() {
        discard(wreckage);
        discard(cottage);
        for (int i = 0; i < soldiers.length; i++) retire(i);
    }

    private static void discard(List<Entity> props) {
        props.forEach(Entity::discard);
        props.clear();
    }

    void frame(ServerLevel level, CarriageScene carts, int t, ConvoyRoute road,
               List<Pose> poses, double lead) {
        int count = poses.size();
        // Keep each landmark in view until the last bench, including its
        // rear-facing passengers, has passed. Do not despawn it on a time cut.
        double tail = lead - (count-1) * ConvoyRoute.SPACING;
        double gunAt = road.lead(325, count), houseAt = road.lead(515, count);
        if (lead+50 >= gunAt && tail-50 <= gunAt) {
            var gun = roadside(level, road.pose(gunAt), -5.7);
            if (gun != null && wreckage.isEmpty()) abandonGun(level, gun);
        } else discard(wreckage);
        if (lead+50 >= houseAt && tail-50 <= houseAt) {
            var house = roadside(level, road.pose(houseAt), 9);
            if (house != null) {
                if (cottage.isEmpty()) burnedHouse(level, house);
                if (t % 8 == 0) {
                    var hearth = house.offset(-1.7, 1.2);
                    level.sendParticles(ParticleTypes.CAMPFIRE_COSY_SMOKE, hearth.x(), hearth.y()+1,
                            hearth.z(), 2, .4, .18, .45, .012);
                    level.sendParticles(ParticleTypes.SMALL_FLAME, hearth.x(), hearth.y()+.5,
                            hearth.z(), 2, .21, .03, .17, .01);
                }
            }
        } else discard(cottage);
        // The returning column runs counter to the camera. Its movement is
        // sampled on the same road, not extrapolated across bends.
        double at = road.lead(430, count) + (430 - t)*.085;
        if (lead+50 >= at && tail-50 <= at+11) {
            Pose cart = roadside(level, road.pose(at), 3.8);
            if (cart != null && at > 2 && at < road.length()-2
                    && ArrivalScene.clearance(level, new Pose(cart.at(), cart.yaw()+180))) {
                Point p = cart.at();
                carts.show(level, AMBULANCE, CarriageScene.Kind.MEDICAL,
                        p.x(),p.y(),p.z(),cart.yaw()+180,0,2,0,false);
            } else carts.remove(AMBULANCE);
            for (int i = 0; i < 3; i++) {
                double position = at + 5.3 + i*2.7;
                if (position <= 0 || position >= road.length()) { retire(i); continue; }
                var pace = road.pose(position);
                infantry(level, i, pace.offset(i == 1 ? 4.65 : 3.35, 0), pace.yaw()+180,
                        (float)(pace.yaw()+180+Math.sin((t+i*8)*.047)*11));
            }
        } else {
            carts.remove(AMBULANCE);
            for (int i = 0; i < 3; i++) retire(i);
        }
        // Sentries turn towards the incoming team, then look back down the road.
        if (t >= 910) {
            double gate = road.gateDistance(count);
            var post = road.pose(gate);
            float glance = (float)Math.clamp((lead-gate)*6, -80, 80);
            for (int i = 3; i < 5; i++) {
                int side = i == 3 ? 1 : -1;
                float yaw = post.yaw()+90*side;
                infantry(level, i, post.offset(2.85*side, 0), yaw, yaw-glance*side);
            }
        }
        for (int i = 0; i < count; i++) {
            if ((t+i*11)%48 > 3) continue;
            Point nose = poses.get(i).offset(.1, 4.05);
            level.sendParticles(ParticleTypes.CLOUD, nose.x(), nose.y()+1.55,
                    nose.z(), 1, .07,.03,.07,.009);
        }
    }

    private static Pose roadside(ServerLevel level, Pose road, double lateral) {
        var p = road.offset(lateral,0);
        if (!ArrivalScene.ready(level,p,6)) return null;
        double floor = ArrivalScene.support(level,p,1.3);
        return Double.isFinite(floor) ? new Pose(new Point(p.x(),floor,p.z()),road.yaw()) : null;
    }

    private void retire(int i) {
        if (soldiers[i] != null) soldiers[i].discard();
        soldiers[i] = null;
    }

    private void infantry(ServerLevel level, int i, Point p, float yaw, float glance) {
        if (!ArrivalScene.ready(level,p,1)) { retire(i); return; }
        double y = ArrivalScene.support(level,p,1.25);
        if (!Double.isFinite(y)) { retire(i); return; }
        Mob actor = soldiers[i];
        boolean spawn = actor == null || actor.isRemoved();
        if (spawn) {
            actor = EntityType.VINDICATOR.create(level);
            if (actor == null) return;
            actor.addTag(Actors.ACTOR);
            actor.setNoAi(true);
            actor.setNoGravity(true);
            actor.setSilent(true);
            actor.setInvulnerable(true);
            actor.setCanPickUpLoot(false);
            actor.setPersistenceRequired();
            actor.noPhysics = true;
            actor.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.IRON_HELMET));
            actor.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(i < 3 ? Items.CROSSBOW : Items.IRON_SWORD));
        }
        actor.moveTo(p.x(),y,p.z(),yaw,0);
        actor.setYBodyRot(yaw);
        actor.setYHeadRot(glance);
        actor.setDeltaMovement(Vec3.ZERO);
        if (spawn && level.addFreshEntity(actor)) soldiers[i] = actor;
    }

    private void abandonGun(ServerLevel level, Pose at) {
        // A dropped trail, one upright wheel and the broken one in the snow.
        part(level, wreckage, at, Blocks.DARK_OAK_LOG, 0,.39,-.67, .46,.32,2.4,.22);
        part(level, wreckage, at, Blocks.IRON_BLOCK, 0,.65,0, 1.92,.17,.19,0);
        part(level, wreckage, at, Blocks.POLISHED_DEEPSLATE, 0,.94,.55, .52,.53,2.7,.18);
        part(level, wreckage, at, Blocks.COAL_BLOCK, 0,.71,1.88, .37,.37,.09,.18);
        for (int i = 0; i < 4; i++) {
            part(level, wreckage, at, Blocks.DARK_OAK_WOOD, .82,.68,0, .17,.23,1.36,i*Math.PI/4);
        }
        part(level, wreckage, at, Blocks.DARK_OAK_PLANKS, -1.32,.12,-.43, 1.18,.16,1.18,0);
        part(level, wreckage, at, Blocks.SNOW_BLOCK, -1.46,.22,-.32, .91,.09,.87,0);
    }

    private void burnedHouse(ServerLevel level, Pose at) {
        part(level,cottage,at,Blocks.COBBLED_DEEPSLATE, 0,.19,0, 5,.38,5.6,0);
        part(level,cottage,at,Blocks.BLACKSTONE, -1.65,.43,1.2, 1.6,.18,1.8,0);
        part(level,cottage,at,Blocks.BRICKS, 1.34,2.25,1.83, .91,4.5,.87,0);
        part(level,cottage,at,Blocks.BRICKS, 1.34,4.48,1.83, 1.04,.22,1.04,0);
        for (int s : new int[]{-1,1}) {
            part(level,cottage,at,Blocks.DARK_OAK_PLANKS, 0,1.1,s*2.5, 4.7,1.6,.28,0);
            for (int x : new int[]{-2,2}) {
                double height = x*s > 0 ? 2.4 : 3.6;
                part(level,cottage,at,Blocks.DARK_OAK_LOG, x,height/2,s*2.47, .4,height,.4,0);
            }
            part(level,cottage,at,Blocks.COAL_BLOCK, s*1.8,1.63,.18, .22,.28,5,s*.51);
        }
        part(level,cottage,at,Blocks.SPRUCE_PLANKS, 1,2.65,-1.27, 2.61,.3,2.9,-.64);
        part(level,cottage,at,Blocks.SNOW_BLOCK, 1,2.87,-1.17, 2.5,.13,2.78,-.64);
    }

    /** Local rotated block displays, centred about their own axes. */
    private static void part(ServerLevel level, List<Entity> owner, Pose anchor, Block block,
                             double x, double y, double z, double w, double h, double d, double pitch) {
        var display = EntityType.BLOCK_DISPLAY.create(level);
        if (display == null) return;
        var tag = display.saveWithoutId(new CompoundTag());
        tag.put("block_state", NbtUtils.writeBlockState(block.defaultBlockState()));
        var matrix = new ListTag();
        double c = Math.cos(pitch), s = Math.sin(pitch);
        for (double v : new double[]{
                w,0,0,x-w/2,
                0,c*h,-s*d,y-(c*h-s*d)/2,
                0,s*h,c*d,z-(s*h+c*d)/2,
                0,0,0,1}) matrix.add(FloatTag.valueOf((float)v));
        tag.put("transformation",matrix);
        display.load(tag);
        display.addTag(Actors.ACTOR);
        display.setInvulnerable(true);
        display.setNoGravity(true);
        var p = anchor.at();
        display.moveTo(p.x(),p.y(),p.z(),anchor.yaw(),0);
        if (level.addFreshEntity(display)) owner.add(display);
    }
}
