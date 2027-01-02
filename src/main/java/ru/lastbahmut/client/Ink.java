package ru.lastbahmut.client;

import static ru.lastbahmut.client.CommandPanel.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.ChatFormatting;
import ru.lastbahmut.client.uniform.FieldIcon;

/** Geometry in logical map pixels. All icons are original 9 by 9 stencils. */
final class Ink {
    static final int PAPER=0xfffaf0d6, SOFT=0xffc7c9b3, GOLD=0xffecc27b, SEA=0xffa5ddba,
            RED=0xffff9881, BLUE=0xff91d6f2, INK=0xff17201c, DEEP=0xff101611, PANEL=0xff202c25,
            LINE=0xff505c4b, EDGE=0xff8a937d, HOVER=0xff455640, SURFACE=0xff303e34,
            BRASS=0xffac8951, PARCHMENT=0xffe6d6ad, PRINT=0xff3d3325;
    static final Font FONT=Minecraft.getInstance().font;
    static int len(String text) { return FONT.width(text); }
    static String fit(String text,int w) {
        if(len(text)<=w)return text;
        int dots=len("…");
        return w<dots?"":FONT.plainSubstrByWidth(text,w-dots)+"…";
    }
    static void text(GuiGraphics g,String s,int x,int y,int c) { g.drawString(FONT,s,x,y,c,false); }
    static void bold(GuiGraphics g,String s,int x,int y,int c) {
        g.drawString(FONT,Component.literal(s).withStyle(ChatFormatting.BOLD),x,y,c,false);
    }
    static void end(GuiGraphics g,String s,int x,int y,int c) { text(g,s,x-len(s),y,c); }
    static void mid(GuiGraphics g,String s,int x,int y,int c) { text(g,s,x-len(s)/2,y,c); }
    static void box(GuiGraphics g,int x,int y,int w,int h,int c) {
        if(w>0 && h>0) g.fill(x,y,x+w,y+h,c);
    }
    static void frame(GuiGraphics g,int x,int y,int w,int h,int c) {
        box(g,x,y,w,1,c); box(g,x,y+h-1,w,1,c);
        box(g,x,y+1,1,h-2,c); box(g,x+w-1,y+1,1,h-2,c);
    }
    static void panel(GuiGraphics g,int x,int y,int w,int h,int c,int border) {
        box(g,x,y,w,h,c); frame(g,x,y,w,h,border);
    }
    /** One small note opposite the vanilla tutorial area. Long key names wrap without losing the action. */
    static void entryNote(GuiGraphics g,String heading,String message,int percent) {
        float scale=percent/100f;
        int room=Math.max(88,Math.min(264,(int)((g.guiWidth()-176)/scale)-14));
        int width=Math.min(room,Math.max(len(heading),len(message)));
        var title=FONT.split(Component.literal(heading),width);
        var body=FONT.split(Component.literal(message),width);
        int row=FONT.lineHeight+2;
        g.pose().pushPose();
        g.pose().translate(6,6,0);
        g.pose().scale(scale,scale,1);
        int h=(title.size()+body.size())*row+8;
        box(g,0,0,width+14,h,0xe4101611);
        box(g,0,0,2,h,BRASS);
        int y=5;
        for(var line:title) {
            g.drawString(FONT,line,8,y,GOLD,false);
            y+=row;
        }
        for(var line:body) {
            g.drawString(FONT,line,8,y,PAPER,false);
            y+=row;
        }
        g.pose().popPose();
    }

    static void corners(GuiGraphics g,int x,int y,int w,int h) {
        for(int dx:new int[]{0,w-9})for(int dy:new int[]{0,h-9}) {
            int u=x+dx,v=y+dy;
            box(g,u,v+(dy==0?0:7),9,2,BRASS);
            box(g,u+(dx==0?0:7),v,2,9,BRASS);
            box(g,u+(dx==0?1:6),v+(dy==0?1:6),2,2,GOLD);
        }
    }
    static void brass(GuiGraphics g,int x,int y,int w,int h) {
        panel(g,x,y,w,h,DEEP,BRASS);
        frame(g,x+3,y+3,w-6,h-6,LINE);
        corners(g,x,y,w,h);
    }
    static void clip(GuiGraphics g,int x,int y,int w,int h,float scale) {
        g.flush();
        g.enableScissor(Math.round(x*scale),Math.round(y*scale),Math.round((x+w)*scale),Math.round((y+h)*scale));
    }
    static void unclip(GuiGraphics g) {g.flush(); g.disableScissor();}
    static boolean hit(double u,double v,int x,int y,int w,int h) {return u>=x && u<x+w && v>=y && v<y+h;}
    static void badge(GuiGraphics g,int cx,int cy,int r,int fill,int edge) {
        box(g,cx-r+2,cy-r,r*2-3,2*r+1,edge);box(g,cx-r,cy-r+2,2*r+1,2*r-3,edge);
        box(g,cx-r+2,cy-r+1,r*2-3,2*r-1,fill);box(g,cx-r+1,cy-r+2,2*r-1,2*r-3,fill);
    }
    /** One 20 px row. Preserve space for the label even on the compact count controls. */
    static void action(GuiGraphics g,int x,int y,int w,String name,int type,boolean focus) {
        int base=switch(type) {
            case PRIMARY -> focus?0xffffda96:GOLD;
            case ACTIVE -> focus?0xff35564f:0xff25473f;
            case DANGER -> focus?0xff703832:0xff3d2929;
            case LOCKED -> INK;
            default -> focus?HOVER:SURFACE;
        };
        int ink=switch(type) {
            case PRIMARY -> DEEP;
            case ACTIVE -> SEA;
            case DANGER -> RED;
            case LOCKED -> SOFT;
            default -> focus?GOLD:PAPER;
        };
        int edge=switch(type) {
            case ACTIVE -> 0xff618f82;
            case DANGER -> 0xff875249;
            case LOCKED -> INK;
            default -> LINE;
        };
        panel(g,x,y,w,20,base,focus?PAPER:edge);
        if(type==ACTIVE)box(g,x+1,y+1,2,18,SEA);
        if(type==PRIMARY) {
            box(g,x+1,y+1,w-2,1,focus?DEEP:0xffffe0a9);
            box(g,x+1,y+18,w-2,1,BRASS);
        }
        if(type==LOCKED) {
            // A muted, broken rail remains distinguishable from the solid selected rail in grayscale.
            for(int i=3;i<18;i+=5)box(g,x+1,y+i,2,3,EDGE);
        }
        boolean warn=type==DANGER && len(name)+18<=w;
        if(warn)text(g,"!",x+5,y+6,RED);
        mid(g,fit(name,w-7),x+(w+(warn?7:0))/2,y+6,ink);
    }

    static void icon(GuiGraphics g,FieldIcon id,int x,int y) {
        id.draw(g,x-6,y-6);
    }
    private static int[] stencil(String id) {
        return switch(id) {
            case "desk" -> new int[]{16,56,124,254,511,146,146,511,511};
            case "priority" -> new int[]{16,16,56,511,254,124,108,198,130};
            case "frost" -> new int[]{16,146,84,56,511,56,84,146,16};
            case "storm" -> new int[]{6,2,510,0,124,0,511,1,3};
            case "sun" -> new int[]{16,130,56,124,381,124,56,130,16};
            case "loft" -> new int[]{16,56,124,254,511,146,238,238,254};
            case "pigeon" -> new int[]{0,6,14,415,242,126,60,224,0};
            case "base" -> new int[]{325,325,511,511,495,455,455,455,455};
            case "flag" -> new int[]{254,254,252,254,254,128,128,128,128};
            case "care","hospital" -> new int[]{56,56,56,511,511,511,56,56,56};
            case "work" -> new int[]{124,254,255,24,24,24,24,24,24};
            case "wagon" -> new int[]{0,508,254,254,254,255,0,102,102};
            case "magnet" -> new int[]{56,124,238,455,387,455,238,124,56};
            case "bridge" -> new int[]{130,130,511,130,511,130,130,130,130};
            case "shelter" -> new int[]{16,56,124,254,511,273,273,257,257};
            case "gather" -> new int[]{16,56,16,130,341,130,16,56,16};
            case "squad" -> new int[]{16,56,124,238,455,16,56,108,198};
            case "friend" -> new int[]{56,124,124,56,0,254,511,511,511};
            case "pin" -> new int[]{124,254,238,198,238,254,124,56,16};
            case "crate" -> new int[]{0,511,387,325,297,273,297,325,511};
            case "mill" -> new int[]{271,398,220,120,56,60,118,231,481};
            case "intel","stale" -> new int[]{16,124,146,257,341,257,146,124,16};
            case "paper" -> new int[]{511,257,381,257,381,257,369,257,511};
            case "layers" -> new int[]{16,124,511,124,273,198,313,198,56};
            case "mail" -> new int[]{0,511,387,325,297,273,257,511,0};
            case "radio" -> new int[]{16,146,273,341,341,273,146,16,16};
            case "pause" -> new int[]{198,198,198,198,198,198,198,198,198};
            case "play" -> new int[]{128,192,240,252,255,252,240,192,128};
            case "close" -> new int[]{257,130,68,40,16,40,68,130,257};
            case "clock" -> new int[]{124,146,273,273,285,257,257,130,124};
            case "check" -> new int[]{0,1,3,6,268,408,240,96,0};
            case "zoom" -> new int[]{120,132,258,258,258,133,126,6,3};
            case "crop" -> new int[]{455,257,257,0,16,0,257,257,455};
            default -> new int[]{0,16,56,124,254,124,56,16,0};
        };
    }
    private static final java.util.Map<String,int[]> STENCILS=new java.util.HashMap<>();
    static void icon(GuiGraphics g,String id,int x,int y,int color) {
        int[] bits=STENCILS.computeIfAbsent(id,Ink::stencil);
        for(int row=0;row<9;row++) {
            for(int col=0;col<9;) {
                if((bits[row]&(256>>col))==0){col++;continue;}
                int first=col++;
                while(col<9 && (bits[row]&(256>>col))!=0) col++;
                box(g,x-4+first,y-4+row,col-first,1,color);
            }
        }
    }
}
