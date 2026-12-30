package ru.lastbahmut.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.ChatFormatting;

/** Geometry in logical map pixels. All icons are original 9 by 9 stencils. */
final class Ink {
    static final int PAPER=0xfff1f0df, SOFT=0xffa4bbb9, GOLD=0xffffc66a, SEA=0xff7fdfc5,
            RED=0xffff8c73, BLUE=0xff81cff3, INK=0xff101b20, DEEP=0xff0a1318, PANEL=0xff16252b,
            LINE=0xff394d50, EDGE=0xff567071, HOVER=0xff35494c, SURFACE=0xff22353b;
    static final Font FONT=Minecraft.getInstance().font;
    static int len(String text) { return FONT.width(text); }
    static String fit(String text,int w) {
        return len(text)<=w ? text : FONT.plainSubstrByWidth(text,Math.max(0,w-9))+"…";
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
    static void icon(GuiGraphics g,String id,int x,int y,int color) {
        int[] bits=switch(id) {
            case "loft" -> new int[]{16,56,124,254,511,146,238,238,254};
            case "pigeon" -> new int[]{0,6,14,415,242,126,60,224,0};
            case "base" -> new int[]{325,325,511,511,495,455,455,455,455};
            case "flag" -> new int[]{254,254,252,254,254,128,128,128,128};
            case "care","hospital" -> new int[]{56,56,56,511,511,511,56,56,56};
            case "work" -> new int[]{124,254,255,24,24,24,24,24,24};
            case "wagon" -> new int[]{0,508,254,254,254,255,0,102,102};
            case "magnet" -> new int[]{56,124,238,455,387,455,238,124,56};
            case "bridge" -> new int[]{130,130,511,130,511,130,130,130,130};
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
