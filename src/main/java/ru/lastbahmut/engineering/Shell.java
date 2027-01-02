package ru.lastbahmut.engineering;

import java.util.function.IntBinaryOperator;
import ru.lastbahmut.maps.relief.Relief;
import static ru.lastbahmut.maps.TerrainText.ru;

/** A fired shell stores both elevations. Moving the battery or digging a trench cannot retarget it. */
public record Shell(int x, int z, int targetX, int targetZ, long launch, int duration,
                    double muzzleY, double targetY) {
    public record Position(double x,double y,double z) {}

    public Shell {
        double range=Math.hypot((double)targetX-x,(double)targetZ-z);
        if (range<40 || range>240 || duration!=(int)Math.ceil(range/2)
                || launch<0 || launch>Long.MAX_VALUE-duration || !height(muzzleY) || !height(targetY))
            throw new IllegalArgumentException("Invalid shell trajectory");
        double rise=duration+12;
        double apex=Math.clamp((rise+targetY-muzzleY)/(2*rise),0,1);
        if (!height(muzzleY+(targetY-muzzleY)*apex+rise*apex*(1-apex)))
            throw new IllegalArgumentException("Shell leaves the dimension");
    }

    private static boolean height(double y) { return y>=Relief.MIN_Y && y<Relief.MAX_Y_EXCLUSIVE; }

    /** Level firing range, also used to check azimuth and distance before scheduling. */
    public static Shell fire(Blueprint gun,int x,int z,long now) {
        return fire(gun,x,z,now,gun.feet());
    }

    public static Shell fire(Blueprint gun,int x,int z,long now,double targetFeet) {
        double dx=(double)x-gun.x(),dz=(double)z-gun.z(),range=Math.hypot(dx,dz);
        if(gun.kind()!=Blueprint.Kind.GUN || range<40 || range>240)
            throw new IllegalArgumentException(ru("lastbahmut.01.siege.range"));
        if(dx*gun.forwardX()+dz*gun.forwardZ()<range*0.5)
            throw new IllegalArgumentException(ru("lastbahmut.01.siege.arc"));
        return new Shell(gun.x(),gun.z(),x,z,now,(int)Math.ceil(range/2),gun.feet()+2.5,targetFeet);
    }

    public long arrival() { return launch+duration; }
    public Position at(double tick) {
        return position(Math.clamp((tick-launch)/duration,0,1));
    }

    private Position position(double t) {
        double height=muzzleY+(targetY-muzzleY)*t+(duration+12)*t*(1-t);
        return new Position(x+.5+(targetX-x)*t,height,z+.5+(targetZ-z)*t);
    }

    /**
     * First contact with terrain between tick-1 and tick. The caller supplies the current,
     * possibly excavated profile. Cross every X/Z cell edge, including a very short diagonal
     * chord. A concave parabola has its minimum at an endpoint of each such interval.
     * Overhangs and the actual collision shapes of buildings are tested separately.
     */
    public Position terrainHit(long tick,IntBinaryOperator feet) {
        if (tick<=launch || tick>arrival()) return null;
        double start=(tick-launch-1)/(double)duration,end=(tick-launch)/(double)duration;
        double dx=targetX-x,dz=targetZ-z;
        var a=position(start);
        int sx=Double.compare(dx,0),sz=Double.compare(dz,0);
        int cx=(int)Math.floor(a.x),cz=(int)Math.floor(a.z);
        while (start<end) {
            double tx=sx==0?Double.POSITIVE_INFINITY:(cx+(sx>0?1:0)-x-.5)/dx;
            double tz=sz==0?Double.POSITIVE_INFINITY:(cz+(sz>0?1:0)-z-.5)/dz;
            double stop=Math.min(end,Math.min(tx,tz));
            if (start<stop) {
                int surface=feet.applyAsInt(cx,cz);
                if (position(start).y<=surface) return contact(start,cx,cz);
                if (position(stop).y<=surface) {
                    double low=start,high=stop;
                    for (int i=0;i<32;i++) {
                        double mid=(low+high)*.5;
                        if (position(mid).y<=surface) high=mid;
                        else low=mid;
                    }
                    return contact(high,cx,cz);
                }
            }
            if (tx<=tz) cx+=sx;
            if (tz<=tx) cz+=sz;
            start=Math.max(start,stop);
        }
        return null;
    }

    // At a face shared by two columns, floor(hit) must select the struck side even travelling west.
    private Position contact(double t,int cx,int cz) {
        var p=position(t);
        return new Position(Math.clamp(p.x,cx,Math.nextDown(cx+1.0)),p.y,
                Math.clamp(p.z,cz,Math.nextDown(cz+1.0)));
    }
}
