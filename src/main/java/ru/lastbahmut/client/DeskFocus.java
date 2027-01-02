package ru.lastbahmut.client;

import java.util.ArrayList;
import java.util.List;
import java.util.function.IntConsumer;

/** Rebuild the input targets from each painted frame. Only stable identities survive a refresh. */
final class DeskFocus {
    enum Key { TAB, ENTER, KP_ENTER, SPACE, OTHER }
    record Target(String id,int x,int y,int w,int h,boolean row,int reveal,Runnable action) {
        boolean visible() { return reveal<0; }
        boolean hit(double u,double v) { return visible() && u>=x && u<x+w && v>=y && v<y+h; }
    }

    private final List<Target> targets=new ArrayList<>();
    private String selected;
    private Key held;

    void invalidate() { targets.clear(); }
    void reset() { invalidate(); selected=null; held=null; }

    void add(String context,int x,int y,int w,int h,Runnable action) {
        if(action!=null)targets.add(new Target(context+"/"+x+"/"+y,x,y,w,h,false,-1,action));
    }

    /** Hidden rows can request a scroll, but have no callback until they are drawn. */
    boolean row(String id,int index,int first,int count,int x,int y,int w,int h,Runnable action) {
        int reveal=index<first?index:index>=first+count?index-count+1:-1;
        if(action!=null)targets.add(new Target("row/"+id,x,y,w,h,true,reveal,reveal<0?action:null));
        return reveal<0;
    }

    private int index() {
        if(selected!=null)for(int i=0;i<targets.size();i++)if(targets.get(i).id.equals(selected))return i;
        return -1;
    }

    Target current() {
        if(targets.isEmpty())return null;
        int i=index();
        if(i>=0 && targets.get(i).visible())return targets.get(i);
        selected=null;
        return null;
    }

    private void move(boolean back,IntConsumer scroll) {
        if(targets.isEmpty())return;
        int from=index(), step=back?-1:1;
        int i=from<0?(back?targets.size()-1:0):Math.floorMod(from+step,targets.size());
        // Enter a manually scrolled list at its visible edge. Continue past that edge one row at a time.
        if(from<0 || !targets.get(from).row) {
            while(!targets.get(i).visible()) {
                i+=step;
                if(i<0 || i>=targets.size())return;
            }
        }
        Target next=targets.get(i);
        selected=next.id;
        if(!next.visible()) {
            invalidate();
            scroll.accept(next.reveal);
        }
    }

    boolean key(Key key,boolean back,boolean foreground,IntConsumer scroll) {
        if(!foreground) { reset();return true; }
        if(key==Key.TAB)move(back,scroll);
        else if(key!=Key.OTHER) {
            if(held==null) {
                held=key;
                var target=current();
                if(target!=null) {
                    invalidate();
                    target.action.run();
                }
            }
        } else return false;
        return true;
    }

    void release(Key key) { if(held==key)held=null; }

    boolean click(double x,double y) {
        selected=null;
        for(var t:targets.reversed())if(t.hit(x,y)) {
            invalidate();
            t.action.run();
            return true;
        }
        return false;
    }
}
