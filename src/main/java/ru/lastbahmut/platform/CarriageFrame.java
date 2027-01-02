package ru.lastbahmut.platform;

import java.util.function.DoubleBinaryOperator;

/**
 * Coordinates in blocks. Local +Z points towards the horse, +X towards the left wheel.
 * The body rides on the two axle midpoints. Each wheel follows its own rut, the shafts
 * are a separate rigid link pivoted at the front of the chassis.
 */
record CarriageFrame(double x, double y, double z, float yaw, float pitch, float shafts,
                     double rearLeft, double rearRight, double frontLeft, double frontRight) {
    static final double TRACK = 1.04, AXLE = 1.10, RADIUS = .54, HITCH = 1.30, HORSE = 3.12;
    record Point(double x, double y, double z) {}

    static CarriageFrame fit(double x,double z,float yaw,DoubleBinaryOperator floor) {
        double angle=Math.toRadians(yaw), c=Math.cos(angle), s=Math.sin(angle);
        double rl=floor.applyAsDouble(x+TRACK*c+AXLE*s,z+TRACK*s-AXLE*c);
        double rr=floor.applyAsDouble(x-TRACK*c+AXLE*s,z-TRACK*s-AXLE*c);
        double fl=floor.applyAsDouble(x+TRACK*c-AXLE*s,z+TRACK*s+AXLE*c);
        double fr=floor.applyAsDouble(x-TRACK*c-AXLE*s,z-TRACK*s+AXLE*c);
        double y=(rl+rr+fl+fr)/4;
        double pitch=-Math.atan2((fl+fr-rl-rr)/2,AXLE*2);
        double hitchY=y-HITCH*Math.sin(pitch)+.78*Math.cos(pitch);
        double hoof=floor.applyAsDouble(x-HORSE*s,z+HORSE*c);
        double rise=(hoof+.78-hitchY)/(HORSE-HITCH);
        return new CarriageFrame(x,y,z,yaw,(float)Math.toDegrees(pitch),
                (float)-Math.toDegrees(Math.asin(Math.clamp(rise,-.8,.8))),rl,rr,fl,fr);
    }

    Point local(double left,double up,double forward) {
        double p=Math.toRadians(pitch);
        return world(left,y+up*Math.cos(p)-forward*Math.sin(p),forward*Math.cos(p)+up*Math.sin(p));
    }

    private Point world(double left,double height,double forward) {
        double a=Math.toRadians(yaw);
        return new Point(x+left*Math.cos(a)-forward*Math.sin(a),height,z+left*Math.sin(a)+forward*Math.cos(a));
    }

    Point hub(int axle,int side) {
        // The rim's X offset lives in the display matrix. Keep its pivot on the tilted
        // axle in XZ, letting a rut affect only that wheel's vertical suspension.
        var centre=local(0,RADIUS,AXLE*axle);
        double contact=axle<0?(side>0?rearLeft:rearRight):(side>0?frontLeft:frontRight);
        return new Point(centre.x,contact+RADIUS,centre.z);
    }

    Point hitch() { return local(0,.78,HITCH); }

    Point horse() {
        var h=hitch();
        double p=Math.toRadians(shafts);
        double length=(HORSE-HITCH)*Math.cos(p);
        return new Point(h.x-length*Math.sin(Math.toRadians(yaw)),h.y-.78-(HORSE-HITCH)*Math.sin(p),
                h.z+length*Math.cos(Math.toRadians(yaw)));
    }

    // Two rows along the sides plus the box seat. A rider on the box looks over
    // the horse. No guard sits directly between that rider and the road.
    static final int LAST_SEAT=6;

    static double row(int slot) {
        if(slot< -1 || slot>LAST_SEAT)throw new IllegalArgumentException("Invalid bench");
        return 1.395-((slot+1)/2)*.93;
    }

    static double cushion(int slot,boolean occupiedByCrew) {
        if(occupiedByCrew)return slot<0?1.04:.98;
        return slot<=0?1.69:slot<=2?1.82:1.97;
    }

    private Point seat(int slot,double height) {
        return local((slot%2==0?1:-1)*.66,height,row(slot));
    }

    Point bench(int slot) {
        // Player.DEFAULT_VEHICLE_ATTACHMENT is .60 above the player's feet.
        // Leave the rear seats a little higher for a view over the forward pair.
        return seat(slot,cushion(slot,false));
    }

    Point crew(int slot) {
        // Armour stands pivot at the feet. Their bent legs clear the floor.
        return seat(slot,cushion(slot,true)-.75);
    }

    /** Rotation in degrees about the local X axis. An inside wheel covers less road in a turn. */
    double spin(CarriageFrame previous,int side) {
        double turn=Math.toRadians(Math.IEEEremainder(yaw-previous.yaw,360));
        double heading=Math.toRadians(previous.yaw)+turn*.5;
        double dx=x-previous.x,dz=z-previous.z;
        double direction=Math.signum(dz*Math.cos(heading)-dx*Math.sin(heading));
        double travel=Math.sqrt(dx*dx+dz*dz+(y-previous.y)*(y-previous.y))*direction;
        return Math.toDegrees((travel+turn*side*TRACK)/RADIUS);
    }
}
