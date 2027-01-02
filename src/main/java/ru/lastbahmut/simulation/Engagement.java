package ru.lastbahmut.simulation;

/** Timings use campaign ticks. No count of nearby enemies or bonuses for merely being in a party. */
public final class Engagement {
    public static final int DRAW=10, RELOAD=30, OPENING=50;
    private static final double COS_75=.25881904510252074;

    public enum Draw { WAIT, AIM, FIRE }

    private long aim=-1,previous=-1;
    private long release,ready,openUntil,hitAt,lastStrike=-20;
    private long standUntil;
    private long recoilUntil;
    private long hurtAt;
    private float damageTaken;
    private long guardUntil;
    private double guardX,guardZ;
    private double moveX,moveZ;
    private double aimX,aimZ,fromX,fromZ;

    public boolean aiming() { return aim!=-1; }
    public boolean aimingAt(long id) { return aiming() && aim==id; }
    public boolean canAim(long tick) { return tick>=ready; }
    public boolean canBlock(long tick) { return tick>=openUntil; }

    public void breakGuard(long tick) { openUntil=tick+OPENING; }
    public void lower() { aim=-1; }

    public void start(long id,long tick,double x,double z) {
        aim=id;release=tick+DRAW;aimX=x;aimZ=z;
    }
    public boolean due(long id,long tick) { return aimingAt(id) && tick>=release; }

    /** A change of target costs a fresh draw. A completed draw consumes its attack window once. */
    public Draw draw(long tick,long id,double x,double z) {
        if(!aimingAt(id))lower();
        if(!canAim(tick))return Draw.WAIT;
        if(!aiming()) {
            start(id,tick,x,z);
            return Draw.AIM;
        }
        if(!due(id,tick))return Draw.WAIT;
        shoot(tick);
        return Draw.FIRE;
    }

    public static double reachSquared(String role) { return role.equals("ravager")?10:5; }

    public static float melee(String role) {
        return switch(role) {
            case "ravager" -> 7;
            case "heavy", "vindicator" -> 5;
            case "gunner", "witch", "sapper" -> 2;
            default -> 3;
        };
    }

    public boolean strike(long tick,long id) {
        if(tick-lastStrike<20 || (tick/10+id)%2!=0)return false;
        lastStrike=tick;
        return true;
    }

    public boolean brace(long tick,long id) {
        return lastStrike!=tick && canBlock(tick) && (tick/10+id)%3!=0;
    }

    void face(long tick,double dx,double dz) {
        guardUntil=tick+10;
        guardX=dx;
        guardZ=dz;
    }

    boolean blocks(long tick,double dx,double dz) {
        return guardUntil>tick && canBlock(tick) && guardX*dx+guardZ*dz>0;
    }

    void stand(long tick,double x,double z) {
        if(tick<recoilUntil)return;
        standUntil=tick+10;
        moveX=x;
        moveZ=z;
    }

    void recoil(long tick,double x,double z) {
        stand(tick,x,z);
        recoilUntil=tick+10;
    }

    /** The initial 0.4 block impulse decays in air and on contact with the ground. */
    public double recoilSpeed(long tick) {
        int elapsed=(int)(tick-(recoilUntil-10));
        if(recoilUntil==0 || elapsed<1 || elapsed>10)return 0;
        if(elapsed<=3)return .4*Math.pow(.91,elapsed-1);
        return .4*.91*.91*Math.pow(.546,elapsed-3);
    }

    double moveX() { return moveX; }
    double moveZ() { return moveZ; }
    public boolean standing(long tick) { return standUntil>0 && standUntil>=tick; }

    /** A new order drops pursuit and cover movement but leaves the attack and hurt windows intact. */
    public void redirect() {
        standUntil=recoilUntil=0;
        lower();
    }

    /** Minecraft's hurt window accepts only excess damage from a stronger follow-up. */
    float recentDamage(long tick) { return tick-hurtAt<10?damageTaken:0; }
    public void recordDamage(long tick,float damage) {
        if(recentDamage(tick)==0)hurtAt=tick;
        damageTaken=damage;
    }

    /** Predict a fraction of the last half-second of motion. A sharp turn still dodges the shot. */
    public double leadX(double x,double distance) { return predict(x-aimX,distance); }
    public double leadZ(double z,double distance) { return predict(z-aimZ,distance); }
    private double predict(double moved,double distance) {
        return Math.clamp(moved,-3,3)*Math.min(1,distance/22);
    }

    public void shoot(long tick) { lower();ready=tick+RELOAD; }
    public boolean hit(long source,long tick,double dx,double dz) {
        previous=source;hitAt=tick;fromX=dx;fromZ=dz;
        if(!aiming())return false;
        lower();
        ready=Math.max(ready,tick+15);
        return true;
    }

    public boolean flank(long source,long tick,double dx,double dz) {
        if(previous==-1 || previous==source || tick<hitAt || tick-hitAt>50)return false;
        double scale=(dx*dx+dz*dz)*(fromX*fromX+fromZ*fromZ);
        return scale>1e-6 && dx*fromX+dz*fromZ<=COS_75*Math.sqrt(scale);
    }
    public float damage(float amount,long source,long tick,double dx,double dz) {
        return flank(source,tick,dx,dz)?amount+Math.min(2,amount*.35f):amount;
    }

    public void validate(long tick) {
        if(aim==0 || previous==0 || release<0 || release>tick+DRAW || ready<0 || ready>tick+RELOAD
                || openUntil<0 || openUntil>tick+OPENING || hitAt<0 || hitAt>tick
                || hurtAt<0 || hurtAt>tick || !(damageTaken>=0 && damageTaken<=1000)
                || guardUntil<0 || guardUntil>tick+10 || !Double.isFinite(guardX) || !Double.isFinite(guardZ)
                || recoilUntil<0 || recoilUntil>standUntil || standUntil<0 || standUntil>tick+10
                || lastStrike < -20 || lastStrike>tick
                || !Double.isFinite(aimX) || !Double.isFinite(aimZ)
                || !Double.isFinite(moveX) || !Double.isFinite(moveZ)
                || !Double.isFinite(fromX) || !Double.isFinite(fromZ))
            throw new IllegalArgumentException("Повреждено состояние боя");
    }
}
