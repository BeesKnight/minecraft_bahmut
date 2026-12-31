package ru.lastbahmut.engineering;

import ru.lastbahmut.maps.BattleMap;
import ru.lastbahmut.simulation.Navigation;

/**
 * One prepaid bundle per approved section. It belongs to the order, never an entity inventory.
 * A replacement worker must first reach the last recorded position of a dropped bundle.
 */
public final class MaterialDelivery {
    public record Step(double x,double y,double z,boolean moving,boolean loaded,boolean delivered,String status) {}
    private final int depot;
    private double x,z;
    private int carrier=-1;
    private boolean picked;
    private int handling;
    private transient int approach;
    private transient long retryAt;

    MaterialDelivery(int depot,int x,int z) {
        this.depot=depot;
        this.x=x+.5;
        this.z=z+.5;
    }

    public int depot() {return depot;}
    public int carrier() {return carrier;}
    public double x() {return x;}
    public double z() {return z;}
    public boolean picked() {return picked;}
    public boolean handling() {return handling>0;}
    public int approach() {return approach;}
    public boolean delayed(long tick) {return tick<retryAt;}

    /** Give the worker back to the queue and try another side after a short pause. */
    public void blocked(long tick) {
        release();
        approach=approach%4+1;
        retryAt=tick+60;
    }
    public void release() {
        carrier=-1;
        handling=0;
    }
    public boolean valid(BattleMap map,int count) {
        return depot>=0 && carrier>=-1 && carrier<count && (carrier<0 || picked)
                && x>0 && z>0 && x<map.width() && z<map.length() && handling>=0 && handling<=10;
    }
    public String status() {
        return carrier>=0?"Бригадир несёт материалы":picked?"За оставленным грузом":"За материалом · склад №"+depot;
    }

    /** The same footprint, bridge/ford policy and obstacle checks as the workers' ordinary walk. */
    public Step step(Navigation nav,int builder,double bx,double bz,double finishX,double finishZ,boolean supplied) {
        if (carrier>=0 && carrier!=builder) throw new IllegalStateException("Двойное назначение носильщика");
        if (!picked && !supplied)
            return new Step(bx,nav.floor(bx,bz),bz,false,false,false,"Нет доступа к складу №"+depot);
        if (carrier<0 && Math.hypot(x-bx,z-bz)<=.30 && nav.free(bx,bz)) {
            carrier=builder;
            picked=true;
            x=bx;
            z=bz;
            handling=10;
        }
        boolean loaded=carrier>=0;
        if (handling>0) {
            handling--;
            return new Step(bx,nav.floor(bx,bz),bz,false,true,false,"Бригадир поднимает груз");
        }
        double tx=loaded?finishX:x, tz=loaded?finishZ:z;
        var next=nav.step(-1L-builder,bx,bz,tx,tz,loaded?.155:.19);
        boolean moving=Math.hypot(next.x()-bx,next.z()-bz)>.0001;
        if (loaded) {
            x=next.x();
            z=next.z();
        }
        boolean done=loaded && Math.hypot(next.x()-tx,next.z()-tz)<=.24 && nav.free(next.x(),next.z());
        String label=done?"Материалы доставлены":status()+" · "+(int)Math.ceil(Math.hypot(tx-next.x(),tz-next.z()))+" м";
        return new Step(next.x(),next.y(),next.z(),moving,loaded,done,label);
    }
}
