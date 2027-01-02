package ru.lastbahmut.client.interactions;

import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Display.BlockDisplay;
import net.minecraft.world.entity.animal.horse.Horse;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import ru.lastbahmut.evacuation.Hamlet.Cargo;
import ru.lastbahmut.evacuation.Hamlet.View;

/**
 * Local hit testing for the parked HamletScene. Displays have no vanilla collision box.
 * Match the visible props relative to the cart, never their translated names or a fixed Y.
 */
public record CartAim(Cargo cargo,int entity) {
    private static boolean close(double a,double b) {return Math.abs(a-b)<.04;}

    private static int row(double z) {
        return close(z,-1)?0:close(z,1)?1:-1;
    }

    private static boolean visible(Minecraft mc,Vec3 at) {
        return mc.level.clip(new ClipContext(mc.player.getEyePosition(),at,
                ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,mc.player)).getType()==HitResult.Type.MISS;
    }

    private static AABB bounds(Minecraft mc,View cart) {
        double y=mc.player.getY();
        return new AABB(cart.x()-4,y-6,cart.z()-2,cart.x()+5,y+6,cart.z()+3);
    }

    public static boolean canInspect(Minecraft mc,View cart) {
        if(!CartOffer.nearby(cart))return false;
        for(var e:mc.level.getEntitiesOfClass(BlockDisplay.class,bounds(mc,cart))) {
            if(close(e.getX(),cart.x()+.5) && close(e.getZ(),cart.z()+.5)
                    && e.isAlive() && !e.isInvisible() && visible(mc,e.position().add(0,1.15,0)))return true;
        }
        return false;
    }

    public static CartAim find(Minecraft mc,View cart) {
        if(!CartOffer.nearby(cart))return null;
        double x=cart.x()+.5,z=cart.z()+.5;
        Vec3 eye=mc.player.getEyePosition();
        Vec3 ray=mc.player.getLookAngle();
        double distance=mc.player.blockInteractionRange();
        if(mc.hitResult!=null && mc.hitResult.getType()!=HitResult.Type.MISS)
            distance=Math.min(distance,eye.distanceTo(mc.hitResult.getLocation()));
        CartAim nearest=null;
        if(mc.hitResult instanceof EntityHitResult hit) {
            var e=hit.getEntity();
            if(e.isAlive() && !e.isInvisible() && eye.distanceTo(hit.getLocation())<=distance+.01) {
                int row=row(e.getZ()-z);
                if(e instanceof Villager v && v.isSleeping() && close(e.getX(),x-2.14) && row>=0)
                    nearest=new CartAim(row==0?Cargo.FIRST:Cargo.SECOND,e.getId());
                else if(e instanceof Horse && close(e.getX(),x+3.12) && close(e.getZ(),z))
                    nearest=new CartAim(null,e.getId());
            }
        }
        // An unobstructed ray may reach the bed of the wagon, a stretcher or a crate.
        boolean bed=false;
        for(var e:mc.level.getEntitiesOfClass(BlockDisplay.class,bounds(mc,cart))) {
            if(e.isInvisible() || !e.isAlive())continue;
            int row=row(e.getZ()-z);
            AABB box;
            Cargo cargo;
            if(row>=0 && close(e.getX(),x+4)) {
                cargo=row==0?Cargo.TOOLS:Cargo.GRAIN;
                box=new AABB(-.5,0,-.5,.5,1,.5);
            } else if(row>=0 && close(e.getX(),x-3)) {
                cargo=row==0?Cargo.FIRST:Cargo.SECOND;
                box=new AABB(-1.03,0,-.43,1.03,.72,.43);
            } else if(!bed && close(e.getX(),x) && close(e.getZ(),z)) {
                cargo=null;
                bed=true;
                box=new AABB(-1.8,.55,-.96,1.8,1.47,.96);
            } else continue;
            var point=box.move(e.position()).clip(eye,eye.add(ray.scale(distance)));
            if(point.isPresent()) {
                nearest=new CartAim(cargo,e.getId());
                distance=eye.distanceTo(point.get());
            }
        }
        return nearest;
    }
}
