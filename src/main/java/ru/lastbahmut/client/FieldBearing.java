package ru.lastbahmut.client;

import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.StairBlock;
import ru.lastbahmut.maps.MagnetRoom;
import static ru.lastbahmut.client.ui.Texts.get;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.client.gui.GuiGraphics;
import ru.lastbahmut.api.Board;
import static ru.lastbahmut.client.Ink.*;

/** One shared route marker. Only a public objective or a deliberately tracked ally is projected. */
final class FieldBearing {
    private FieldBearing() {}
    record Pin(int x,int y,int direction,boolean onSurface) {}
    static Pin project(int w,int h,double fov,double yaw,double pitch,double dx,double dy,double dz) {
        double a=Math.toRadians(yaw),b=Math.toRadians(pitch);
        double right=-Math.cos(a)*dx-Math.sin(a)*dz;
        double along=-Math.sin(a)*dx+Math.cos(a)*dz;
        double depth=Math.cos(b)*along-Math.sin(b)*dy;
        double up=Math.sin(b)*along+Math.cos(b)*dy;
        double focal=.5*h/Math.tan(Math.toRadians(Math.clamp(fov,30,110))*.5);
        int x=w/2+(int)Math.round(focal*right/Math.max(1,depth));
        int y=h/2-(int)Math.round(focal*up/Math.max(1,depth));
        int edge=depth<1 || x<26 || x>w-26?right<0?-1:1:0;
        int original=y;
        if(edge!=0)x=edge<0?22:w-22;
        // Keep the crosshair and the action immediately above the hotbar clear.
        if(Math.abs(x-w/2)<25 && Math.abs(y-h/2)<23)y=h/2-24;
        if(edge!=0 || x>w-155)y=Math.max(y,Math.min(h/2,179));
        y=Math.clamp(y,Math.min(96,h/2),Math.max(h/2,h-117));
        return new Pin(x,y,edge,edge==0 && original==y);
    }
    static String direction(int dy) { return dy>2?"↑ ":dy< -2?"↓ ":""; }
    static void draw(GuiGraphics g,Board.Mark mission) { Scene.draw(g,mission); }
    static String floor(Board.Mark target) { return Scene.floor(target); }

    /** Keep projection math usable without a Minecraft world. */
    private static final class Scene {
        /** A capture's X/Z is public. Determine the floor only from the actual nearby lodestone. */
        static String floor(Board.Mark target) {
            var mc=Minecraft.getInstance();
            if(mc.level==null || mc.player==null)return "";
            if(target.kind().equals("friend")) {
                var ally=ally(mc,target);
                if(ally==null || !mc.player.hasLineOfSight(ally))return "";
                return direction(ally.getBlockY()-mc.player.getBlockY());
            }
            var point=new BlockPos.MutableBlockPos(target.x(),mc.player.getBlockY(),target.z());
            if(!mc.level.hasChunkAt(point))return "";
            for(int dy=-12;dy<=12;dy++) {
                point.setY(mc.player.getBlockY()+dy);
                if(mc.level.getBlockState(point).is(Blocks.LODESTONE)) {
                    String arrow=direction(dy);
                    return !arrow.isEmpty() && seesStair(mc,point)?arrow+get("hud.stairs")+" · ":arrow;
                }
            }
            return "";
        }

        private static net.minecraft.world.entity.player.Player ally(Minecraft mc,Board.Mark mission) {
            return mc.level.players().stream().filter(p->p.getGameProfile().getName().equals(mission.label())
                    && !p.isInvisibleTo(mc.player) && !p.isSpectator() && p.isAlive()
                    && p.getBlockX()==mission.x() && p.getBlockZ()==mission.z()).findFirst().orElse(null);
        }

        /** The tower stairs have a known horizontal offset. A blocked or missing stair is not a route. */
        private static boolean seesStair(Minecraft mc,BlockPos stone) {
            var eye=mc.player.getEyePosition();
            for(int step=5;step>=0;step--)for(int side=-1;side<=1;side+=2) {
                var stair=stone.offset(MagnetRoom.STAIR_X,step,(2-step)*side);
                if(!loaded(mc,eye,stair.getX(),stair.getZ())
                        || !(mc.level.getBlockState(stair).getBlock() instanceof StairBlock)
                        || !mc.level.getBlockState(stair.above()).isAir()
                        || !mc.level.getBlockState(stair.above(2)).isAir())continue;
                var hit=mc.level.clip(new ClipContext(eye,stair.getCenter(),ClipContext.Block.COLLIDER,
                        ClipContext.Fluid.NONE,mc.player));
                if(hit.getType()==HitResult.Type.BLOCK && hit.getBlockPos().equals(stair))return true;
            }
            return false;
        }

        private static boolean loaded(Minecraft mc,Vec3 pos,int x,int z) {
            int cx=(int)Math.floor(pos.x)>>4,cz=(int)Math.floor(pos.z)>>4;
            for(int i=Math.min(cx,x>>4);i<=Math.max(cx,x>>4);i++)
                for(int j=Math.min(cz,z>>4);j<=Math.max(cz,z>>4);j++)
                    if(!mc.level.hasChunk(i,j))return false;
            return true;
        }

        /** Do not turn a remote 2D report into a precise floor or project a route through a wall. */
        static void draw(GuiGraphics g,Board.Mark mission) {
            var mc=Minecraft.getInstance();
            if(mc.player==null || mc.level==null || mc.player.isUsingItem() || mc.player.isSpectator()
                    || !FrontClient.showHints || FrontClient.board.paused())return;
            var cam=mc.gameRenderer.getMainCamera();
            var pos=cam.getPosition();
            int x=mission.x(),z=mission.z();
            double dx=x+.5-pos.x,dz=z+.5-pos.z;
            if(dx*dx+dz*dz<64 || dx*dx+dz*dz>64*64)return;
            // Preflight the small rectangle crossed by the ray before any block lookup.
            if(!loaded(mc,pos,x,z))return;
            Vec3 end;
            if(mission.kind().equals("friend")) {
                var ally=ally(mc,mission);
                if(ally==null)return;
                end=ally.position().add(0,.15,0);
            } else {
                var block=mc.level.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING,new BlockPos(x,mc.player.getBlockY(),z));
                if(block.getY()<=mc.level.getMinBuildHeight())return;
                end=Vec3.atBottomCenterOf(block).add(0,.1,0);
            }
            var pin=project(g.guiWidth(),g.guiHeight(),mc.options.fov().get(),cam.getYRot(),cam.getXRot(),
                    end.x-pos.x,end.y-pos.y,end.z-pos.z);
            int u=pin.x(),v=pin.y();
            if(!pin.onSurface() || v<g.guiHeight()/2-8 || v>g.guiHeight()-117)return;
            var ray=mc.level.clip(new ClipContext(pos,end,ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,mc.player));
            if(ray.getType()!=HitResult.Type.MISS)return;
            for(int i=-4;i<=4;i++) {
                int row=4-Math.abs(i);
                box(g,u-row-1,v+i,2*row+3,1,INK);
                box(g,u-row,v+i,2*row+1,1,GOLD);
            }
            box(g,u-1,v-1,3,3,INK);
        }
    }
}
