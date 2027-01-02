package ru.lastbahmut.platform;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.phys.Vec3;
import ru.lastbahmut.arrival.scene.Convoy;

/** Transient scene projections. Never infer ownership, seats or cargo from an entity. */
final class CarriageScene {
    enum Kind { PASSENGER,FREIGHT,MEDICAL,HEAVY,SLED,WRECK }
    private final Map<String,WagonModels.Cart> carts=new HashMap<>();
    private record Mount(String id,int slot,ArmorStand anchor) {}
    private final Map<UUID,Mount> mounts=new HashMap<>();

    private WagonModels.Cart cart(String id) {
        return carts.computeIfAbsent(id,key->new WagonModels.Cart((key.hashCode()&1)==0));
    }

    /** Keep the original low cushions during unloading, including a restart in the yard. */
    void crewSeats(String id,int count) {
        cart(id).crewSeats=Math.clamp(count,0,CarriageFrame.LAST_SEAT);
    }

    boolean show(ServerLevel level,String id,Kind kind,double x,double y,double z,float yaw,
                 int boxes,int patients,int guards,int reactionTick) {
        var frame=frame(level,x,y,z,yaw);
        var horse=frame.horse();
        if(!level.hasChunkAt(BlockPos.containing(x,y,z))
                || !level.hasChunkAt(BlockPos.containing(horse.x(),horse.y(),horse.z())))return false;
        var cart=cart(id);
        double distance=Double.POSITIVE_INFINITY;
        for(var player:level.players())distance=Math.min(distance,player.distanceToSqr(x,y,z));
        cart.update(level,frame,distance,kind,patients,boxes,guards,null,reactionTick);
        return kind==Kind.WRECK || cart.horse!=null;
    }

    void manifest(String id,Convoy.Wagon wagon) {
        carts.get(id).manifest(wagon);
    }

    /** Before the first frame after a restore there may be no seat projection to transfer. */
    ArmorStand detach(String id,int slot) {
        var cart=carts.get(id);
        return cart==null?null:cart.detach(slot);
    }

    /** The caller decides when the support is clear and owns the resulting projection. */
    static ArmorStand onFoot(ServerLevel level,Convoy.Crew member) {
        var actor=marker(level);
        if(actor!=null) {
            CarriageCrew.identify(actor,member);
            CarriageCrew.stand(actor);
        }
        return actor;
    }

    boolean seat(ServerPlayer player,String id,int slot) {
        var cart=carts.get(id);
        if(cart==null || !cart.free(slot) || cart.horse.level()!=player.level())return false;
        var uuid=player.getUUID();
        for(var entry:mounts.entrySet()) {
            var other=entry.getValue();
            if(!entry.getKey().equals(uuid) && other.id.equals(id) && other.slot==slot
                    && other.anchor.isVehicle())return false;
        }
        var previous=mounts.get(uuid);
        boolean fresh=previous==null || previous.anchor.isRemoved()
                || !previous.id.equals(id) || previous.slot!=slot;
        ArmorStand anchor;
        if(fresh) {
            release(player);
            anchor=marker(player.serverLevel());
            if(anchor==null)return false;
            anchor.setInvisible(true);
            anchor.addTag("lb.arrival.seat");
        } else anchor=previous.anchor;
        var at=cart.previous.bench(slot);
        anchor.moveTo(at.x(),at.y(),at.z(),cart.previous.yaw(),0);
        if(fresh && !player.serverLevel().addFreshEntity(anchor))return false;
        if(player.getVehicle()!=anchor && !player.startRiding(anchor,true)) {
            anchor.discard();
            mounts.remove(uuid);
            return false;
        }
        anchor.positionRider(player);
        player.fallDistance=0;
        if(fresh)mounts.put(uuid,new Mount(id,slot,anchor));
        return true;
    }

    static ArmorStand marker(ServerLevel level) {
        var stand=EntityType.ARMOR_STAND.create(level);
        if(stand==null)return null;
        var tag=stand.saveWithoutId(new CompoundTag());
        tag.putBoolean("Marker",true);
        tag.putBoolean("NoBasePlate",true);
        tag.putInt("DisabledSlots",0x3f3f3f);
        stand.load(tag);
        WagonModels.protect(stand);
        return stand;
    }

    void release(ServerPlayer player) {
        var mount=mounts.remove(player.getUUID());
        if(mount==null)return;
        if(player.getVehicle()==mount.anchor)player.stopRiding();
        mount.anchor.discard();
    }

    void remove(String id) {
        mounts.values().removeIf(mount->{
            if(!mount.id.equals(id))return false;
            mount.anchor.discard();
            return true;
        });
        var cart=carts.remove(id);
        if(cart!=null)cart.clear();
    }

    void clear() {
        mounts.values().forEach(mount->mount.anchor.discard());
        mounts.clear();
        carts.values().forEach(WagonModels.Cart::clear);
        carts.clear();
    }

    static Vec3 bench(ServerLevel level,double x,double y,double z,float yaw,Kind kind,int slot) {
        var f=frame(level,x,y,z,yaw);
        var at=f.bench(slot);
        return new Vec3(at.x(),at.y(),at.z());
    }

    static CarriageFrame frame(ServerLevel level,double x,double y,double z,float yaw) {
        return CarriageFrame.fit(x,z,yaw,(u,v)->support(level,u,y,v));
    }

    // Only sample collision surfaces close to the route's specified deck. Never request chunks
    // or use the heightmap to choose between a bridge and the path beneath it.
    private static double support(ServerLevel level,double x,double y,double z) {
        var base=BlockPos.containing(x,y-.001,z);
        if(!level.hasChunkAt(base))return y;
        for(int dy=1;dy>=-1;dy--) {
            var at=base.offset(0,dy,0);
            var state=level.getBlockState(at);
            if(!state.getFluidState().isEmpty())continue;
            var shape=state.getCollisionShape(level,at);
            if(shape.isEmpty())continue;
            double top=at.getY()+shape.max(Direction.Axis.Y);
            if(Math.abs(top-y)<=1.01)return top;
        }
        return y;
    }
}
