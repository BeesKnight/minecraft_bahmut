package ru.lastbahmut.evacuation;

import java.util.ArrayList;
import java.util.List;
import ru.lastbahmut.maps.BattleMap;

/** Follow a fixed sequence of road junctions, retaining the current segment across reloads. */
final class EvacRoute {
    record Stop(double x, double z) {}
    double x,z;
    float yaw;
    boolean detour;
    List<Stop> path = new ArrayList<>();

    EvacRoute(double x,double z) { this.x=x; this.z=z; }

    private void via(double x,double z) {
        Stop p = path.isEmpty() ? new Stop(this.x,this.z) : path.getLast();
        if (p.x != x || p.z != z) path.add(new Stop(x,z));
    }

    void plot(BattleMap map, boolean ford, double toX, double toZ) {
        path.clear();
        double road=map.point("bridge").x(), river=map.point("bridge").z();
        double west=map.point("westA").x();
        boolean towardNorth=toZ<river;
        double entry=map.point(towardNorth?"ward":"yard").z();
        double exit=map.point(towardNorth?"yard":"ward").z();
        boolean onSpan=Math.abs(z-river)<=map.riverRadius()+1;
        boolean crossing=(z<river)!=towardNorth;
        boolean westCrossing=x==west && z>=Math.min(entry,exit) && z<=Math.max(entry,exit);
        // A team already in the ford finishes crossing there even when the bridge reopens.
        detour=(ford && (crossing || onSpan)) || westCrossing;
        if (detour) {
            if (!westCrossing) {
                if(z!=entry) via(road,z);
                via(z==entry ? x : road,entry);
                via(west,entry);
            }
            via(west,exit);
            via(road,exit);
        } else if(x!=toX || crossing) via(road,z);
        if(detour || x!=toX || crossing) via(road,toZ);
        via(toX,toZ);
    }

    boolean drive(double distance) {
        while (!path.isEmpty() && distance>0) {
            var p=path.getFirst();
            double dx=p.x-x, dz=p.z-z, d=Math.hypot(dx,dz);
            yaw=(float)Math.toDegrees(Math.atan2(-dx,dz));
            if (d>distance+1e-8) {
                x+=dx*distance/d;
                z+=dz*distance/d;
                return false;
            }
            x=p.x;
            z=p.z;
            path.removeFirst();
            distance-=d;
        }
        return path.isEmpty();
    }

    /** First encounter on the untravelled polyline. A nearby parallel road is not a rendezvous. */
    double distanceTo(double targetX,double targetZ) {
        double a=x,b=z,travelled=0;
        for(var p:path) {
            double length=Math.hypot(p.x-a,p.z-b);
            double distance=Math.hypot(targetX-a,targetZ-b);
            if(Math.abs(distance+Math.hypot(p.x-targetX,p.z-targetZ)-length)<1e-8)
                return travelled+distance;
            travelled+=length;
            a=p.x;
            b=p.z;
        }
        return Double.POSITIVE_INFINITY;
    }

    double remaining() {
        double a=x,b=z,total=0;
        for(var p:path) {
            total+=Math.hypot(p.x-a,p.z-b);
            a=p.x; b=p.z;
        }
        return total;
    }

    boolean valid(BattleMap map) {
        if (!inside(map,x,z) || !Float.isFinite(yaw) || path.size()>8) return false;
        for(var p:path) if(!inside(map,p.x,p.z)) return false;
        return true;
    }
    static boolean inside(BattleMap map,double x,double z) {
        return x>=0 && x<map.width() && z>=0 && z<map.length();
    }
}
