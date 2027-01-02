package ru.lastbahmut.client.planning;

import java.util.ArrayList;
import java.util.List;

/** A single-use set of hit targets for the rendered snapshot. No replay against a later revision. */
public final class PlanInput {
    private record Position(int x,int y) {}
    private record Area(Object id,int x,int y,int w,int h,Runnable press) {
        boolean contains(double u,double v) { return x<=u && u<x+w && y<=v && v<y+h; }
    }
    private final List<Area> areas=new ArrayList<>();
    private Object focus;
    private long revision;
    private boolean held;
    private long retryAt;

    public void begin(long version) {
        areas.clear();
        revision=version;
    }
    public void reset() {
        areas.clear();
        focus=null;
    }
    public void add(int x,int y,int w,int h,Runnable press) {
        add(new Position(x,y),x,y,w,h,press);
    }
    public boolean add(Object id,int x,int y,int w,int h,Runnable press) {
        if(press==null)return false;
        areas.add(new Area(id,x,y,w,h,press));
        return id.equals(focus);
    }
    public boolean focused(int x,int y) {
        var a=current();
        return a!=null && a.x==x && a.y==y;
    }
    private Area current() {
        if(focus!=null)for(var area:areas)if(area.id.equals(focus))return area;
        return null;
    }
    public interface Outline { void draw(int x,int y,int width,int height,int color); }
    public void outline(Outline line) {
        var a=current();
        if(a!=null)line.draw(a.x-1,a.y-1,a.w+2,a.h+2,0xffffda83);
        else focus=null;
    }
    public void step(boolean backwards) {
        if(areas.isEmpty())return;
        int i=areas.indexOf(current());
        var next=areas.get(i<0?(backwards?areas.size()-1:0):Math.floorMod(i+(backwards?-1:1),areas.size()));
        focus=next.id;
    }
    public boolean click(double u,double v,long version) {
        for(var area:areas)if(area.contains(u,v)) {
            focus=null;
            return activate(area,version);
        }
        return false;
    }
    public boolean enter(long version) {
        if(held)return true;
        held=true;
        return activate(current(),version);
    }
    public void release() { held=false; }
    private boolean activate(Area area,long version) {
        if(area==null || version!=revision)return false;
        areas.clear();
        area.press.run();
        return true;
    }
    /** Throttle only commands. Steppers and navigation remain responsive. */
    public boolean send(long now) {
        if(now<retryAt)return false;
        retryAt=now+500;
        return true;
    }
}
