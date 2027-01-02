package ru.lastbahmut.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import ru.lastbahmut.api.Board;
import static ru.lastbahmut.client.Ink.*;

/** One shared route marker. Only a public objective or a deliberately tracked ally is projected. */
final class FieldBearing {
    private FieldBearing() {}
    record Pin(int x,int y,int direction) {}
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
        if(edge!=0)x=edge<0?22:w-22;
        // Keep the crosshair and the action immediately above the hotbar clear.
        if(Math.abs(x-w/2)<25 && Math.abs(y-h/2)<23)y=h/2-24;
        if(edge!=0 || x>w-155)y=Math.max(y,Math.min(h/2,179));
        return new Pin(x,Math.clamp(y,Math.min(96,h/2),Math.max(h/2,h-117)),edge);
    }
    static void draw(GuiGraphics g,Board.Mark mission) {
        var mc=Minecraft.getInstance();
        if(mc.player==null || mc.player.isUsingItem() || mc.player.isSpectator() || !FrontClient.showHints
                || FrontClient.board.paused())return;
        var cam=mc.gameRenderer.getMainCamera();
        var pos=cam.getPosition();
        double dx=mission.x()+.5-pos.x,dz=mission.z()+.5-pos.z;
        int range=(int)Math.round(Math.hypot(mission.x()+.5-mc.player.getX(),mission.z()+.5-mc.player.getZ()));
        if(range<10)return;
        var pin=project(g.guiWidth(),g.guiHeight(),mc.options.fov().get(),cam.getYRot(),cam.getXRot(),
                dx,66-pos.y,dz);
        int u=pin.x(),v=pin.y(),dir=pin.direction();
        String label=range+" м";
        int half=len(label)/2+4;
        u=Math.clamp(u,half+2,g.guiWidth()-half-2);
        box(g,u-half,v-16,half*2,12,0xd913211b);
        mid(g,label,u,v-14,PAPER);
        if(dir==0) {
            for(int i=-4;i<=4;i++) {
                int row=4-Math.abs(i);
                box(g,u-row-1,v+i,2*row+3,1,INK);
                box(g,u-row,v+i,2*row+1,1,GOLD);
            }
            box(g,u-1,v-1,3,3,INK);
        } else {
            for(int i=-4;i<=4;i++) {
                int point=u+dir*(2-Math.abs(i));
                box(g,point-2,v+i,5,1,INK);
                box(g,point-1,v+i,3,1,GOLD);
            }
        }
    }
}
