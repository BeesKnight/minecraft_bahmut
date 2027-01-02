package ru.lastbahmut.economy;

import ru.lastbahmut.logistics.Transport;
import ru.lastbahmut.maps.routing.Routing;
import ru.lastbahmut.simulation.Navigation;

/** Physical cursor shared by outward and return legs. The navigation cache belongs to the match. */
final class Haul {
    private double y;
    private float yaw;
    private Routing.Status status=Routing.Status.CALCULATING;
    private double remaining=-1;

    static Routing.Profile profile(Transport kind,int boxes) {
        double road=20.0/kind.ticksFor(20,Transport.Surface.DIRT,boxes);
        return switch(kind) {
            case PORTER -> Routing.Profile.foot(road);
            case PACK_ANIMAL -> new Routing.Profile(1.2,1.2,2,1,1,road,road,road,road);
            case HANDCART -> new Routing.Profile(1.5,1.5,2,1,1,road,road*.5,road,road);
            case WAGON -> Routing.Profile.wagon(road,road*.5);
            case HEAVY_WAGON -> new Routing.Profile(2.4,2.4,3,1,.75,road,road*.5,road,road);
            case SLED -> new Routing.Profile(1.95,1.95,3,1,1,road*.58,road,road*.58,road);
            case TRAIN -> throw new IllegalArgumentException("Нет железнодорожной линии");
        };
    }

    static long key(long id) { return Long.MIN_VALUE/4+id; }
    double y() { return y; }
    int eta() { return remaining<0?-1:(int)Math.ceil(remaining/20); }
    float yaw() { return yaw; }
    Routing.Status status() { return status; }

    void reset() {
        status=Routing.Status.CALCULATING;
        remaining=-1;
    }

    Routing.Position advance(Navigation nav,long id,double x,double z,double targetX,double targetZ,
                             Routing.Profile profile,double radius) {
        if(y==0)y=nav.floor(x,z);
        var from=new Routing.Position(x,y,z);
        double targetY=nav.floor(targetX,targetZ);
        if(targetY==0) {
            var bay=nav.cartBay(targetX,targetZ);
            if(bay==null) {
                status=Routing.Status.NO_PATH;
                remaining=-1;
                return from;
            }
            targetX=bay.x();
            targetY=bay.y();
            targetZ=bay.z();
        }
        var end=new Routing.Position(targetX,targetY,targetZ);
        var routing=nav.routing();
        var next=routing.step(key(id),from,end,radius,profile,Routing.Conditions.OPEN);
        status=routing.status(key(id));
        double ticks=routing.cartTicks(key(id));
        remaining=Double.isFinite(ticks)?ticks:-1;
        if (next.x()!=x || next.z()!=z)
            yaw=(float)Math.toDegrees(Math.atan2(x-next.x(),next.z()-z));
        y=next.y();
        return next;
    }

    void validate() {
        if(status==null || !Double.isFinite(y) || y<0 || y>320 || !Float.isFinite(yaw)
                || !Double.isFinite(remaining) || !(switch(status) {
                    case CALCULATING,NO_PATH -> remaining==-1;
                    case READY -> remaining>0;
                    case ARRIVED -> remaining==0;
                }))throw new IllegalArgumentException("Повреждён маршрут обоза");
    }
}
