package ru.lastbahmut.client;

import java.util.ArrayList;
import java.util.List;
import static org.lwjgl.glfw.GLFW.*;

/** Frame-local actions for the command table. Clipped controls never enter the keyboard order. */
final class DeskInput {
    record Area(int x,int y,int w,int h,String label,boolean panel,Runnable action) {
        boolean same(Area other) {
            return other!=null && x==other.x && y==other.y && w==other.w && h==other.h
                    && panel==other.panel && java.util.Objects.equals(label,other.label);
        }
    }

    /** Resolve local editing shortcuts before considering the two user-assigned field bindings. */
    enum Key { NEXT, PREVIOUS, ACCEPT, BACK, PAGE_UP, PAGE_DOWN, ROTATE, IGNORE, OTHER }
    static Key key(int code,boolean shift,boolean layers,boolean drafting) {
        return switch(code) {
            case GLFW_KEY_TAB -> shift?Key.PREVIOUS:Key.NEXT;
            case GLFW_KEY_ENTER,GLFW_KEY_KP_ENTER -> Key.ACCEPT;
            case GLFW_KEY_ESCAPE -> Key.BACK;
            case GLFW_KEY_PAGE_UP -> layers?Key.PREVIOUS:Key.PAGE_UP;
            case GLFW_KEY_PAGE_DOWN -> layers?Key.NEXT:Key.PAGE_DOWN;
            case GLFW_KEY_UP,GLFW_KEY_LEFT -> layers?Key.PREVIOUS:Key.OTHER;
            case GLFW_KEY_DOWN,GLFW_KEY_RIGHT -> layers?Key.NEXT:Key.OTHER;
            case GLFW_KEY_SPACE -> layers?Key.ACCEPT:Key.OTHER;
            case GLFW_KEY_R -> layers?Key.IGNORE:drafting?Key.ROTATE:Key.OTHER;
            default -> layers?Key.IGNORE:Key.OTHER;
        };
    }

    record Cursor(int x,int z) {
        Cursor move(int dx,int dz,int step,int width,int length) {
            return new Cursor(Math.clamp(x+dx*step,0,width-1),Math.clamp(z+dz*step,0,length-1));
        }
    }

    private final List<Area> areas=new ArrayList<>();
    private boolean layers;
    private int held=-1;
    private Area previous;
    private int focus=-1,page,edge;

    boolean layers(){return layers;}
    void layers(boolean open){layers=open; clear();}
    void clear(){areas.clear(); previous=null; focus=-1; page=0;}
    void unfocus(){focus=-1; page=0;}
    List<Area> frontFirst(){return areas.reversed();}
    Area focused(){return focus>=0 && focus<areas.size()?areas.get(focus):null;}
    boolean press(int code) {
        if(held!=-1)return false;
        held=code;
        return true;
    }
    void release(int code){if(code==held)held=-1;}
    void reset(){clear(); held=-1;}

    void begin() {
        previous=focused();
        areas.clear();
    }
    boolean add(Area area,boolean overlay) {
        if(layers!=overlay || area.action==null)return false;
        areas.add(area);
        return areas.size()-1==focus && area.same(previous);
    }
    void end(int scroll) {
        if(page!=0) {
            // Search in document coordinates, skipping the overlap shared by two pages.
            for(int i=0;i<areas.size();i++) {
                int index=page>0?i:areas.size()-1-i;
                var a=areas.get(index);
                if(a.panel && (page>0?a.y+a.h+scroll>edge:a.y+scroll<edge)) {
                    focus=index;
                    break;
                }
            }
            page=0;
        } else if(focused()==null || !focused().same(previous))focus=-1;
        previous=null;
    }

    /** Tab continues through long panels. Page keys also work on text-only pages. */
    int navigate(Key key,int scroll,int max,int top,int bottom) {
        int delta=key==Key.PREVIOUS || key==Key.PAGE_UP?-1:1;
        boolean paging=key==Key.PAGE_UP || key==Key.PAGE_DOWN;
        int n=areas.size();
        int next=n==0?-1:focus<0?(delta>0?0:n-1):Math.floorMod(focus+delta,n);
        boolean boundary=focused()!=null && focused().panel &&
                (!areas.get(next).panel || delta>0 && next<=focus || delta<0 && next>=focus);
        if(!layers && (paging || boundary)) {
            // The tallest button is 36 pixels. Preserve a whole row across the page break.
            int to=Math.clamp(scroll+delta*Math.max(1,bottom-top-40),0,max);
            if(to!=scroll) {
                clear();
                edge=scroll+(delta>0?bottom:top);
                page=delta;
                return to;
            }
        }
        if(!paging)focus=next;
        return scroll;
    }
}
