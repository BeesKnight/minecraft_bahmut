package ru.lastbahmut.platform;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.function.IntFunction;
import net.minecraft.core.Rotations;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.FloatTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import ru.lastbahmut.arrival.scene.Convoy;
import ru.lastbahmut.arrival.scene.Convoy.Wagon;
import ru.lastbahmut.arrival.scene.ConvoyRoute.Point;
import ru.lastbahmut.arrival.scene.ConvoyRoute.Pose;
import ru.lastbahmut.arrival.scene.SceneColumn;

/**
 * Last four seconds. Use the actual bench occupant and the actual last
 * package. These projections never run a work order or pay the depot.
 */
final class ArrivalSceneYard {
    private final Map<Long,ArmorStand> people = new HashMap<>();
    private final Map<Long,Display.BlockDisplay> packages = new HashMap<>();
    private Point landing;

    Point landing() { return landing; }

    void clear() {
        people.values().forEach(Entity::discard);
        packages.values().forEach(Entity::discard);
        people.clear();
        packages.clear();
        landing = null;
    }

    List<Wagon> unload(ServerLevel level, CarriageScene carts, IntFunction<String> key,
                       List<Wagon> wagons, List<Pose> poses, int tick) {
        if (tick < SceneColumn.CLIMB_DOWN) return wagons;
        var off = new HashSet<Long>();
        var lifted = new HashSet<Long>();
        landing = null;
        var visible = new ArrayList<>(wagons);
        for (int i = 0; i < wagons.size(); i++) {
            var original = wagons.get(i);
            int count = SceneColumn.dismounts(wagons,i,tick);
            boolean porter = SceneColumn.carries(wagons,i);
            for (int n = 0; n < count; n++) {
                int last = original.riders().size()-1-n;
                var member = original.riders().get(last);
                int slot = CarriageFrame.LAST_SEAT-last;
                int side = slot%2 == 0 ? 1 : -1;
                var at = poses.get(i);
                var target = porter ? poses.get(i+1) : at;
                int age = tick-SceneColumn.CLIMB_DOWN-n*10;
                Point step = at.offset(1.86*side,CarriageFrame.row(slot));
                Point goal = porter ? target.offset(1.86*side,.22) : at.offset(2.94*side,1.58);
                double f = Math.clamp((age-11)/43.,0,1);
                var current = mix(step,goal,f);
                // Only use a real, dry shoulder. If a set piece cannot be staged
                // the worker and package stay on their original cart.
                double y = floor(level,current);
                if (!Double.isFinite(y)) break;
                var actor = people.get(member.id());
                if (actor == null || actor.isRemoved()) {
                    actor = carts.detach(key.apply(i),slot);
                    if (actor == null) {
                        actor = CarriageScene.onFoot(level,member);
                        if (actor == null) break;
                        actor.moveTo(current.x(),y,current.z(),at.yaw(),0);
                        if (!level.addFreshEntity(actor)) break;
                    }
                    people.put(member.id(),actor);
                }
                var seat = CarriageScene.frame(level, at.at().x(), at.at().y(), at.at().z(), at.yaw()).crew(slot);
                double stepOff = SceneColumn.ease(age/11.);
                var start = new Point(seat.x(),seat.y(),seat.z());
                var feet = mix(start,new Point(current.x(), y, current.z()),stepOff);
                double height = feet.y()+Math.sin(Math.PI*stepOff)*.45;
                float out = at.yaw()-side*90;
                float walking = at.yaw()+(porter ? -side*180 : 0);
                float yaw = (float)(out+(walking-out)*SceneColumn.ease((age-7)/7.));
                if (porter) yaw += (float)((at.yaw()-side*270-walking)*SceneColumn.ease((age-49)/6.));
                boolean lifting = porter && tick >= SceneColumn.LIFT;
                if (lifting && !actor.getMainHandItem().isEmpty())
                    actor.setItemSlot(EquipmentSlot.MAINHAND, ItemStack.EMPTY);
                float stride = (float)(f > 0 && f < 1 ? 31*Math.sin(f*5*Math.PI) : 0);
                float bend = (float)(lifting ? 32*Math.sin(Math.PI*SceneColumn.ease(
                        (tick-SceneColumn.LIFT)/16.)) : 0);
                actor.moveTo(feet.x(),height,feet.z(),yaw,0);
                actor.setYBodyRot(yaw);
                actor.setYHeadRot(yaw);
                actor.setBodyPose(new Rotations(bend,0,0));
                actor.setHeadPose(new Rotations(porter ? 14 : 4,0,0));
                actor.setLeftLegPose(new Rotations((float)(-63*(1-stepOff))+stride,0,0));
                actor.setRightLegPose(new Rotations((float)(-63*(1-stepOff))-stride,0,0));
                actor.setLeftArmPose(new Rotations(lifting ? -65 : -14-stride*.45f,12,0));
                actor.setRightArmPose(new Rotations(lifting ? -68 : -22+stride*.45f,-12,0));
                off.add(member.id());
                visible.set(i,SceneColumn.aboard(original,n+1,false));
                if (lifting && lift(level, wagons.get(i+1), target, side, tick)) {
                    lifted.add(SceneColumn.packageIds(wagons.get(i+1)).getFirst());
                    visible.set(i+1,SceneColumn.aboard(wagons.get(i+1),0,true));
                }
            }
        }
        // A live obstruction can invalidate a previously staged pose. Return its
        // representation to the original cart before displaying that cart again.
        people.entrySet().removeIf(entry -> {
            if (off.contains(entry.getKey())) return false;
            entry.getValue().discard();
            return true;
        });
        packages.entrySet().removeIf(entry -> {
            if (lifted.contains(entry.getKey())) return false;
            entry.getValue().discard();
            return true;
        });
        return visible;
    }

    private static double floor(ServerLevel level, Point p) {
        if (!ArrivalScene.ready(level,p,1)) return Double.NaN;
        double y = ArrivalScene.support(level,p,.55);
        if (!Double.isFinite(y)) return Double.NaN;
        var box = new AABB(p.x()-.29,y+.01,p.z()-.29,p.x()+.29,y+2,p.z()+.29);
        return level.getBlockCollisions(null,box).iterator().hasNext()
                || level.containsAnyLiquid(box) ? Double.NaN : y;
    }

    private static Point mix(Point a, Point b, double f) {
        return new Point(a.x()+(b.x()-a.x())*f,a.y()+(b.y()-a.y())*f,a.z()+(b.z()-a.z())*f);
    }

    private boolean lift(ServerLevel level, Wagon freight, Pose pose, int side, int tick) {
        var ids = SceneColumn.packageIds(freight);
        int index = (freight.cargo().size()-1)/2;
        var destination = pose.offset(2.14*side,-.86);
        double y = floor(level,destination);
        if (!Double.isFinite(y)) return false;
        var box = packages.get(ids.getFirst());
        if (box == null || box.isRemoved()) {
            box = EntityType.BLOCK_DISPLAY.create(level);
            if (box == null) return false;
            var tag = box.saveWithoutId(new CompoundTag());
            var material = index%3 == 0 ? Blocks.BARREL : Blocks.STRIPPED_SPRUCE_LOG;
            tag.put("block_state",NbtUtils.writeBlockState(material.defaultBlockState()));
            tag.putInt("teleport_duration",1);
            var matrix = new ListTag();
            for (float v : new float[]{.71f,0,0,-.355f, 0,.65f,0,-.325f, 0,0,.66f,-.33f, 0,0,0,1})
                matrix.add(FloatTag.valueOf(v));
            tag.put("transformation",matrix);
            box.load(tag);
            WagonModels.protect(box);
            box.getPersistentData().putLongArray("lbArrivalCargo",ids);
            box.moveTo(pose.at().x(),pose.at().y()+1.2,pose.at().z(),pose.yaw(),0);
            if (!level.addFreshEntity(box)) return false;
            packages.put(ids.getFirst(),box);
        }
        var start = pose.offset(index%2 == 0 ? -.38 : .38,index%4 < 2 ? -.96 : .16);
        var hands = pose.offset(1.23*side,.22);
        double progress = (tick-SceneColumn.LIFT)/(double)(SceneColumn.SET_DOWN-SceneColumn.LIFT);
        double up = SceneColumn.ease(progress*2), down = SceneColumn.ease(progress*2-1);
        var point = mix(mix(start,hands,up),destination,down);
        double height = pose.at().y()+1.20+index/4*.67;
        height += (pose.at().y()+1.86-height)*up;
        height += (y+.325-height)*down;
        box.moveTo(point.x(),height,point.z(),pose.yaw(),0);
        landing = new Point(destination.x(),y,destination.z());
        return true;
    }
}
