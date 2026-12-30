package ru.lastbahmut.simulation;

/** Timings use campaign ticks. No count of nearby enemies or bonuses for merely being in a party. */
public final class Engagement {
    public static final int DRAW=10, RELOAD=30, OPENING=50;
    private static final double COS_75=.25881904510252074;

    private int aim=-1,previous=-1;
    private long release,ready,openUntil,hitAt;
    private double aimX,aimZ,fromX,fromZ;

    public boolean aiming() { return aim!=-1; }
    public boolean aimingAt(int id) { return aiming() && aim==id; }
    public boolean canAim(long tick) { return tick>=ready; }
    public boolean canBlock(long tick) { return tick>=openUntil; }

    public void breakGuard(long tick) { openUntil=tick+OPENING; }
    public void lower() { aim=-1; }

    public void start(int id,long tick,double x,double z) {
        aim=id;release=tick+DRAW;aimX=x;aimZ=z;
    }
    public boolean due(int id,long tick) { return aimingAt(id) && tick>=release; }

    /** Predict a fraction of the last half-second of motion. A sharp turn still dodges the shot. */
    public double leadX(double x,double distance) { return predict(x-aimX,distance); }
    public double leadZ(double z,double distance) { return predict(z-aimZ,distance); }
    private double predict(double moved,double distance) {
        return Math.clamp(moved,-3,3)*Math.min(1,distance/22);
    }

    public void shoot(long tick) { lower();ready=tick+RELOAD; }
    public boolean hit(int source,long tick,double dx,double dz) {
        previous=source;hitAt=tick;fromX=dx;fromZ=dz;
        if(!aiming())return false;
        lower();
        ready=Math.max(ready,tick+15);
        return true;
    }

    public boolean flank(int source,long tick,double dx,double dz) {
        if(previous<0 || previous==source || tick<hitAt || tick-hitAt>50)return false;
        double scale=(dx*dx+dz*dz)*(fromX*fromX+fromZ*fromZ);
        return scale>1e-6 && dx*fromX+dz*fromZ<=COS_75*Math.sqrt(scale);
    }
    public float damage(float amount,int source,long tick,double dx,double dz) {
        return flank(source,tick,dx,dz)?amount+Math.min(2,amount*.35f):amount;
    }
}
