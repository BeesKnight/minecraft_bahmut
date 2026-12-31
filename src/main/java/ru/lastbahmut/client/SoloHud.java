package ru.lastbahmut.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import ru.lastbahmut.api.Board;
import static ru.lastbahmut.client.Ink.*;

final class SoloHud {
    private SoloHud() {}
    /** Brackets sit outside the symbol already present, without creating a second label. */
    static void marker(GuiGraphics g,int x,int y,boolean mini) {
        int r=mini?5:11,n=mini?3:6;
        for(int i=-1;i<=1;i+=2)for(int j=-1;j<=1;j+=2) {
            int u=x+i*r,v=y+j*r;
            box(g,u-(i==1?n-1:0),v,n,1,GOLD);
            box(g,u,v-(j==1?n-1:0),1,n,GOLD);
        }
    }

    static void draw(GuiGraphics g,Board board) {
        var player=Minecraft.getInstance().player;
        if(player==null || !board.phase().equals("ACTIVE"))return;
        Board.Mark mission=null;
        String note="";
        for(var mark:board.marks()) {
            if(mark.kind().equals("mission"))mission=mark;
            if(mark.kind().equals("soloStatus"))note=mark.label();
        }
        if(mission==null && note.isEmpty())return;
        int y=board.station().contains("В ЭФИРЕ") || board.desk().until()>board.ticks()?58:41;
        int max=g.guiWidth()-Math.clamp(g.guiWidth()/6,82,132)-25;
        if(mission==null) {
            int w=Math.min(max,len(note)+18);
            box(g,7,y,w,17,0xe012201a);
            text(g,fit(note,w-14),15,y+4,SEA);
            return;
        }
        int dx=mission.x()-player.getBlockX(), dz=mission.z()-player.getBlockZ();
        String range=Math.round(Math.hypot(dx,dz))+" м";
        int w=Math.min(max,Math.max(len(mission.label())+len(range)+50,len(note)+28));
        box(g,7,y,w,31,0xec17251d);
        box(g,7,y,2,31,GOLD);
        int u=20,v=y+9;
        if(dx*dx+dz*dz<64)badge(g,u,v,3,SEA,INK);
        else {
            // Bearing relative to the camera. The arrow points up when moving toward the objective.
            double angle=Math.atan2(-dx,dz)-Math.toRadians(player.getYRot());
            double sn=Math.sin(angle),cs=Math.cos(angle);
            for(int i=-4;i<=5;i++)box(g,u+(int)Math.round(i*sn),v-(int)Math.round(i*cs),2,2,GOLD);
            for(int j:new int[]{-1,1})for(int i=1;i<=3;i++)
                box(g,u+(int)Math.round((5-i)*sn+j*i*cs),v-(int)Math.round((5-i)*cs-j*i*sn),2,2,GOLD);
        }
        text(g,fit(mission.label(),w-len(range)-36),31,y+5,GOLD);
        end(g,range,w,y+5,PAPER);
        text(g,fit(note,w-14),15,y+18,SOFT);
    }
}
