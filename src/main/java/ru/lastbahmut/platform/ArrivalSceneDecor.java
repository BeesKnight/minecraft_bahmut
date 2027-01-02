package ru.lastbahmut.platform;

import java.util.List;
import net.minecraft.core.Rotations;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.AABB;
import ru.lastbahmut.arrival.scene.Convoy;
import ru.lastbahmut.arrival.scene.ConvoyRoute;
import ru.lastbahmut.arrival.scene.ConvoyRoute.Point;
import ru.lastbahmut.arrival.scene.ConvoyRoute.Pose;
import ru.lastbahmut.arrival.scene.SceneColumn;

/**
 * Replaceable projections on the approach. The field gun, cottage, trees and
 * lanterns belong to terrain. The wounded roadside crew are silent extras,
 * without a unit or crew ID, an inventory, a treatment or a combat tick.
 */
final class ArrivalSceneDecor {
    private static final String AMBULANCE = "arrival-return";
    private final ArmorStand[] soldiers = new ArmorStand[7];
    private Point ambulance;
    private int lastTick = -1;

    Point ambulance() { return ambulance; }

    void clear() {
        for (int i = 0; i < soldiers.length; i++) retire(i);
        ambulance = null;
        lastTick = -1;
    }

    void frame(ServerLevel level, CarriageScene carts, int t, ConvoyRoute road,
               List<Pose> poses, double lead) {
        int count = poses.size();
        double tail = lead - (count-1)*ConvoyRoute.SPACING;
        double gate = road.gateDistance(count);
        boolean fresh = t != lastTick;
        lastTick = t;
        // Winter road runs north, with a second lane on the west and a
        // separate footpath beyond the lanterns. All offsets are road local.
        double at = SceneColumn.ambulance(road,count,t);
        ambulance = null;
        if (at > 5 && at < road.length()-5 && lead+58 >= at && tail-58 <= at+11) {
            var pose = SceneColumn.returning(road,at);
            Point p = grounded(level,pose.at(),6);
            if (p != null && ArrivalScene.clearance(level,new Pose(p,pose.yaw()))
                    && carts.show(level,AMBULANCE,CarriageScene.Kind.MEDICAL,
                    p.x(),p.y(),p.z(),pose.yaw(),0,2,0,-1)) {
                ambulance = p;
                if (fresh && t%47 < 4) breath(level,new Pose(p,pose.yaw()));
            } else carts.remove(AMBULANCE);
            for (int i = 0; i < 3; i++) {
                double position = at+5.25+i*2.7+.17*Math.sin((t+i*29)*.053);
                if (position >= road.length()) { retire(i); continue; }
                var heading = road.pose(position);
                var soldier = actor(level,i,heading.offset(i == 1 ? 9 : 8,0),heading.yaw()+180);
                if (soldier == null) continue;
                double stride = Math.sin(t*.30+i*2.3);
                // A limping scout, a rifleman looking back and the rear guard.
                float swing = (float)(stride*(i==0 ? 13 : 26));
                float glance = (float)(i==1 ? 52*Math.sin(t*.041) : 11*Math.cos(t*.064+i));
                soldier.setHeadPose(new Rotations(i==0 ? 19 : 6,glance,0));
                soldier.setBodyPose(new Rotations(i==0 ? 14 : 6,0,i==0 ? 7 : 0));
                soldier.setRightLegPose(new Rotations(swing,0,0));
                soldier.setLeftLegPose(new Rotations(i==0 ? -swing*.5f : -swing,0,0));
                soldier.setRightArmPose(new Rotations(i==0 ? -65 : -26-swing*.5f,-17,0));
                soldier.setLeftArmPose(new Rotations(i==0 ? -54 : -12+swing*.75f,14,0));
                if (fresh && Math.abs(stride) > .98) {
                    level.sendParticles(ParticleTypes.SNOWFLAKE,soldier.getX(),soldier.getY()+.08,
                            soldier.getZ(),1,.08,.04,.06,.012);
                }
            }
        } else {
            carts.remove(AMBULANCE);
            for (int i = 0; i < 3; i++) retire(i);
        }

        // The abandoned gun and burned cottage sit 156 and 97 blocks south
        // of the gate. Retain each detail until the last bench is past it.
        if (gate > 156 && lead+46 >= gate-156 && tail-46 <= gate-156) {
            var gun = road.pose(gate-156);
            var wounded = actor(level,5,gun.offset(-15,0),gun.yaw()-82);
            if (wounded != null) {
                wounded.moveTo(wounded.getX(),wounded.getY()-.64,wounded.getZ(),gun.yaw()-82,0);
                wounded.setLeftLegPose(new Rotations(-82,11,0));
                wounded.setRightLegPose(new Rotations(-69,-9,0));
                wounded.setLeftArmPose(new Rotations(-55,35,0));
                wounded.setRightArmPose(new Rotations(-45,-35,0));
                wounded.setHeadPose(new Rotations((float)(19+3*Math.sin(t*.09)),0,9));
            }
            var medic = actor(level,6,gun.offset(-13.94,.18),gun.yaw()+80);
            if (medic != null) {
                float dressing = (float)Math.sin(t*.14);
                medic.setBodyPose(new Rotations(28,0,0));
                medic.setHeadPose(new Rotations(38,0,0));
                medic.setLeftArmPose(new Rotations(-52+dressing*8,12,0));
                medic.setRightArmPose(new Rotations(-53-dressing*8,-11,0));
            }
        } else {
            retire(5);
            retire(6);
        }
        if (fresh && gate > 97 && t%7 == 0 && lead+60 >= gate-97 && tail-45 <= gate-97) {
            var hearth = grounded(level,road.pose(gate-97).offset(20,0),2);
            if (hearth != null) {
                level.sendParticles(ParticleTypes.CAMPFIRE_COSY_SMOKE,hearth.x(),hearth.y()+1.3,
                        hearth.z(),2,.75,.22,.46,.014);
                level.sendParticles(ParticleTypes.SMALL_FLAME,hearth.x(),hearth.y()+.21,
                        hearth.z(),2,.28,.07,.29,.01);
            }
        }

        // Sentries stand in front of the grille, signal the drivers, and
        // turn to follow the column. Never spawn them inside the iron bars.
        if (t >= Convoy.ORDER+10) {
            var post = road.pose(gate);
            float glance = (float)Math.clamp((lead-gate)*6,-70,70);
            for (int i = 3; i < 5; i++) {
                int side = i == 3 ? 1 : -1;
                var guard = actor(level,i,post.offset(2.85*side,-3),post.yaw()+90*side);
                if (guard == null) continue;
                guard.setHeadPose(new Rotations(0,-glance*side,0));
                double signal = SceneColumn.ease((lead-gate+15)/5)*SceneColumn.ease((gate-lead+5)/7);
                guard.setLeftArmPose(new Rotations((float)(-15-signal*104),8,0));
                guard.setRightArmPose(new Rotations(-38,-10,0));
            }
        }
        if (fresh) for (int i = 0; i < count; i++) {
            if ((t+i*11)%48 < 4) breath(level,poses.get(i));
        }
    }

    private static void breath(ServerLevel level, Pose pose) {
        Point nose = pose.offset(.1,4.05);
        level.sendParticles(ParticleTypes.CLOUD,nose.x(),nose.y()+1.55,nose.z(),1,.07,.03,.07,.009);
    }

    private static Point grounded(ServerLevel level, Point p, int radius) {
        if (!ArrivalScene.ready(level,p,radius)) return null;
        double floor = ArrivalScene.support(level,p,1.3);
        return Double.isFinite(floor) ? new Point(p.x(),floor,p.z()) : null;
    }

    private void retire(int i) {
        if (soldiers[i] != null) soldiers[i].discard();
        soldiers[i] = null;
    }

    private ArmorStand actor(ServerLevel level, int i, Point p, float yaw) {
        var spot = grounded(level,p,1);
        if (spot == null) { retire(i); return null; }
        var box = new AABB(p.x()-.3,spot.y()+.01,p.z()-.3,p.x()+.3,spot.y()+1.96,p.z()+.3);
        if (level.containsAnyLiquid(box) || level.getBlockCollisions(null,box).iterator().hasNext()) {
            retire(i);
            return null;
        }
        var actor = soldiers[i];
        boolean spawn = actor == null || actor.isRemoved();
        if (spawn) {
            actor = CarriageScene.marker(level);
            if (actor == null) return null;
            CarriageCrew.dress(actor,switch (i) {
                case 0, 5 -> Convoy.Role.WOUNDED;
                case 6 -> Convoy.Role.MEDIC;
                default -> Convoy.Role.SOLDIER;
            },i);
            if (i == 3 || i == 4) {
                actor.setItemSlot(EquipmentSlot.MAINHAND,new ItemStack(Items.IRON_SWORD));
                actor.setItemSlot(EquipmentSlot.OFFHAND,new ItemStack(Items.LANTERN));
            }
        }
        actor.moveTo(p.x(),spot.y(),p.z(),yaw,0);
        actor.setYBodyRot(yaw);
        actor.setYHeadRot(yaw);
        if (spawn && !level.addFreshEntity(actor)) return null;
        soldiers[i] = actor;
        return actor;
    }
}
