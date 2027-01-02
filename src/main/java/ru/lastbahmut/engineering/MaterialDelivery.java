package ru.lastbahmut.engineering;

import static ru.lastbahmut.maps.TerrainText.ru;
import ru.lastbahmut.maps.BattleMap;
import ru.lastbahmut.maps.relief.Relief;
import ru.lastbahmut.simulation.Navigation;

/**
 * One prepaid bundle per approved section. It belongs to the order, never an entity inventory.
 * A replacement worker must first reach the last recorded position of a dropped bundle.
 */
public final class MaterialDelivery {
    public record Step(double x,double y,double z,boolean moving,boolean loaded,boolean delivered,String status) {}
    private final int depot;
    private double x,y,z;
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
    public double y() {return y;}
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
                && (carrier>=0 || handling==0) && (y==0 && !picked || y>0 && y<=Relief.MAX_Y_EXCLUSIVE-2)
                && x>0 && z>0 && x<map.width() && z<map.length() && handling>=0 && handling<=10;
    }
    public String status() {
        return carrier>=0?ru("lastbahmut.01.crew.carrying"):picked?ru("lastbahmut.01.crew.recover"):ru("lastbahmut.01.crew.fetching", depot);
    }

    /** The same footprint, bridge/ford policy and obstacle checks as the workers' ordinary walk. */
    public Step step(Navigation nav,int builder,double bx,double bz,double finishX,double finishZ,boolean supplied) {
        return step(nav,builder,bx,nav.floor(bx,bz),bz,finishX,nav.floor(finishX,finishZ),finishZ,supplied);
    }

    /** Persist the drop level. A replacement on the roof cannot pick up a bundle in the street. */
    public Step step(Navigation nav,int builder,double bx,double by,double bz,
                     double finishX,double finishY,double finishZ,boolean supplied) {
        if (carrier>=0 && carrier!=builder) throw new IllegalStateException(ru("lastbahmut.01.crew.assigned"));
        if (!picked && !supplied)
            return new Step(bx,by,bz,false,false,false,ru("lastbahmut.01.crew.access",depot));
        // A porter who had to evacuate must retrieve the original parcel.
        if (carrier>=0 && (Math.hypot(x-bx,z-bz)>.30 || Math.abs(y-by)>.3)) release();
        if (!picked) {
            y=nav.floor(x,nav.map().feet((int)x,(int)z),z);
        } else if (carrier<0 && !nav.fits(x,y,z,.3,2)) {
            // Settle a bundle on a single changed step, never on a roof above it.
            int height=nav.floor(x,y,z);
            if(height>0 && nav.fits(x,height,z,.3,2))y=height;
        }
        if(carrier<0 && !nav.fits(x,y,z,.3,2))
            return new Step(bx,by,bz,false,false,false,ru("lastbahmut.01.crew.blocked"));
        if (carrier<0 && Math.hypot(x-bx,z-bz)<=.30 && Math.abs(y-by)<=.3 && nav.fits(bx,by,bz,.3,2)) {
            carrier=builder;
            picked=true;
            x=bx;
            y=by;
            z=bz;
            handling=10;
        }
        boolean loaded=carrier>=0;
        if (handling>0) {
            handling--;
            return new Step(bx,by,bz,false,true,false,ru("lastbahmut.01.crew.handling"));
        }
        double tx=loaded?finishX:x, ty=loaded?finishY:y, tz=loaded?finishZ:z;
        var next=nav.step(-1L-builder,bx,by,bz,tx,ty,tz,loaded?.155:.19,"worker");
        boolean moving=Math.hypot(next.x()-bx,next.z()-bz)>.0001 || Math.abs(next.y()-by)>.0001;
        if (loaded) {
            x=next.x();
            y=next.y();
            z=next.z();
        }
        boolean done=loaded && Math.hypot(next.x()-tx,next.z()-tz)<=.24 && Math.abs(next.y()-ty)<.3
                && nav.fits(next.x(),next.y(),next.z(),.3,2);
        String label=done?ru("lastbahmut.01.crew.delivered"):ru("lastbahmut.01.crew.distance", status(),(int)Math.ceil(Math.hypot(tx-next.x(),tz-next.z())));
        return new Step(next.x(),next.y(),next.z(),moving,loaded,done,label);
    }
}
