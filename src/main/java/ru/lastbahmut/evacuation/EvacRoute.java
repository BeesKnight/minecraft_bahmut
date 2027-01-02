package ru.lastbahmut.evacuation;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;
import ru.lastbahmut.maps.BattleMap;
import ru.lastbahmut.maps.routing.Routing;
import ru.lastbahmut.simulation.Navigation;

/** Follow a fixed sequence of road junctions, retaining the current segment across reloads. */
final class EvacRoute {
    record Stop(double x, double z) {}
    double x,y,z;
    Routing.Status status = Routing.Status.READY;
    private double remainingTicks = -1;
    private Stop apron;
    private Stop parking;
    private transient Routing.Search search;
    private transient long revision = -1;
    private transient List<Stop> candidates;
    private transient int candidate;
    private transient Routing.Position startingPoint;
    float yaw;
    boolean detour;
    List<Stop> path = new ArrayList<>();

    EvacRoute(double x,double z) { this.x=x; this.z=z; }

    private void via(double x,double z) {
        Stop p = path.isEmpty() ? new Stop(this.x,this.z) : path.getLast();
        if (p.x != x || p.z != z) path.add(new Stop(x,z));
    }

    void plot(BattleMap map, boolean ford, double toX, double toZ) {
        if (y == 0) y = map.feet((int)x,(int)z);
        remainingTicks = -1;
        status = Routing.Status.CALCULATING;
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

    /** Until the first route is confirmed the crew is still at the depot. */
    boolean berth(Navigation nav) {
        var start = nav.cartBay(x + .5, z + .5);
        if (start == null) return false;
        apron = new Stop(x, z);
        x = start.x() - .5;
        y = start.y();
        z = start.z() - .5;
        return true;
    }

    boolean staging() { return apron != null; }

    /** Search a small ring of parking positions in order of distance. Never relocate a moving wagon. */
    private boolean prepare(Navigation nav, Routing.Position target, Routing.Profile profile,
                            Predicate<Routing.Position> clear) {
        var router = nav.routing();
        if (revision != router.revision() || candidates == null) {
            revision = router.revision();
            search = null;
            candidates = new ArrayList<>();
            candidate = 0;
            int cx = (int)apron.x, cz = (int)apron.z;
            for (int dz = -6; dz <= 6; dz++) for (int dx = -6; dx <= 6; dx++) {
                if (dx * dx + dz * dz <= 36) candidates.add(new Stop(cx + dx, cz + dz));
            }
            candidates.sort(java.util.Comparator.comparingDouble(p -> Math.hypot(p.x - cx, p.z - cz)));
        }
        if (search == null) {
            while (candidate < candidates.size()) {
                var p = candidates.get(candidate++);
                if (!nav.cartFits(p.x + .5, p.z + .5)) continue;
                startingPoint = new Routing.Position(p.x + .5, nav.floor(p.x + .5, p.z + .5), p.z + .5);
                if (!clear.test(startingPoint)) continue;
                search = router.search(startingPoint, target, 0, profile, Routing.Conditions.OPEN);
                break;
            }
            if (search == null) {
                status = Routing.Status.NO_PATH;
                return false;
            }
        }
        var result = search.advance(1024, 750_000);
        status = result.status();
        if (status == Routing.Status.CALCULATING) return false;
        if (status != Routing.Status.NO_PATH && !clear.test(startingPoint)) {
            search = null;
            status = Routing.Status.CALCULATING;
            return false;
        }
        search = null;
        if (status == Routing.Status.NO_PATH) {
            if (candidate < candidates.size()) status = Routing.Status.CALCULATING;
            return false;
        }
        x = startingPoint.x() - .5;
        y = startingPoint.y();
        z = startingPoint.z() - .5;
        parking = new Stop(x,z);
        apron = null;
        candidates = null;
        return true;
    }

    /** A commanded ford is a mandatory waypoint, while an open bridge allows a cheaper route. */
    void chooseDirect(Navigation nav, int lane, boolean home) {
        search = null;
        candidates = null;
        if (path.isEmpty()) return;
        var goal = path.getLast();
        if (!detour) path.clear();
        else path.removeLast();
        if (home && parking != null) {
            path.add(parking);
            return;
        }
        double x = goal.x + .5, z = goal.z + .5;
        double side = lane == 2 ? -4 : lane == 3 ? 4 : 0;
        if (side != 0 && nav.cartFits(x + side, z) && nav.clear(x, z, x + side, z)) x += side;
        var target = nav.cartBay(x, z);
        path.add(target == null ? goal : new Stop(target.x() - .5, target.z() - .5));
    }

    boolean advance(Navigation nav, long key, double speed, boolean heavy,
                    Predicate<Routing.Position> clear, Routing.Conditions conditions) {
        if (path.isEmpty()) {
            status = Routing.Status.ARRIVED;
            return true;
        }
        var stop = path.getFirst();
        var goal = new Routing.Position(stop.x + .5, nav.floor(stop.x + .5, stop.z + .5), stop.z + .5);
        var profile = heavy ? new Routing.Profile(2.4, 2.4, 3, 1, .75, speed, speed * .5, speed, speed)
                : Routing.Profile.wagon(speed, speed * .5);
        if (staging() && !prepare(nav, goal, profile, clear)) return false;
        var now = new Routing.Position(x + .5, y, z + .5);
        var router = nav.routing();
        var next = router.step(key, now, goal, 0, profile, conditions);
        status = router.status(key);
        if (!clear.test(next)) {
            if (path.size() == 1 && Math.hypot(now.x() - goal.x(), now.z() - goal.z()) <= 3.5) {
                path.clear();
                router.forget(key);
                status = Routing.Status.ARRIVED;
                remainingTicks = 0;
                return true;
            }
            return false;
        }
        if (next.x() != now.x() || next.z() != now.z())
            yaw = (float)Math.toDegrees(Math.atan2(now.x() - next.x(), next.z() - now.z()));
        x = next.x() - .5;
        y = next.y();
        z = next.z() - .5;
        remainingTicks = router.cartTicks(key);
        if (status != Routing.Status.ARRIVED) {
            if (!Double.isFinite(remainingTicks)) remainingTicks = -1;
            return false;
        }
        path.removeFirst();
        router.forget(key);
        if (path.isEmpty()) return true;
        remainingTicks = -1;
        status = Routing.Status.CALCULATING;
        return false;
    }

    double ticks(double speed) {
        if (remainingTicks < 0 || path.isEmpty()) return remaining() / speed;
        var stop = path.getFirst();
        return remainingTicks + Math.max(0, remaining() - Math.hypot(stop.x - x, stop.z - z)) / speed;
    }

    /** A rendezvous uses its own temporary route. The order to the warehouse survives interruption. */
    boolean approach(Navigation nav, long key, EvacRoute broken, double speed, boolean heavy,
                     Predicate<Routing.Position> clear) {
        var from = new Routing.Position(x + .5, y, z + .5);
        var target = new Routing.Position(broken.x + .5, broken.y, broken.z + .5);
        var profile = heavy ? new Routing.Profile(2.4, 2.4, 3, 1, .75, speed, speed * .5, speed, speed)
                : Routing.Profile.wagon(speed, speed * .5);
        var router = nav.routing();
        var next = router.step(key, from, target, 3.25, profile, Routing.Conditions.OPEN);
        status = router.status(key);
        if (status == Routing.Status.NO_PATH || status == Routing.Status.ARRIVED && next.equals(from)) return false;
        if (!clear.test(next)) return true;
        if (next.x() != from.x() || next.z() != from.z())
            yaw = (float)Math.toDegrees(Math.atan2(from.x() - next.x(), next.z() - from.z()));
        x = next.x() - .5;
        y = next.y();
        z = next.z() - .5;
        remainingTicks = -1;
        return true;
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
        if (!inside(map,x,z) || !Float.isFinite(yaw) || path.size()>8 || status==null
                || !Double.isFinite(remainingTicks) || remainingTicks < -1
                || apron != null && !inside(map,apron.x,apron.z)
                || parking != null && !inside(map,parking.x,parking.z)
                || !Double.isFinite(y) || y<=0 || y>320) return false;
        for(var p:path) if(!inside(map,p.x,p.z)) return false;
        return true;
    }
    static boolean inside(BattleMap map,double x,double z) {
        return x>=0 && x<map.width() && z>=0 && z<map.length();
    }
}
