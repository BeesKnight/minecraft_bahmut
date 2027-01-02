package ru.lastbahmut.front;

import ru.lastbahmut.maps.MagnetRoom;
import ru.lastbahmut.simulation.Navigation;

/** Tests a real footing and an unobstructed ray to the edge of the objective's occupied block. */
public final class CaptureSurface {
    private CaptureSurface() {}

    public static boolean flag(Navigation nav, Front.Point point, double x, double y, double z) {
        if (point.magnet || Math.hypot(x-point.x,z-point.z) > 12) return false;
        int base = nav.map().point(point.id).y();
        int feet = footing(nav,x,y,z);
        return feet > 0 && Math.abs(feet-base) <= 1 && sight(nav,point,x,y,z,base+1);
    }

    public static boolean magnet(Navigation nav, Front.Point point, double x, double y, double z) {
        if (!point.magnet) return false;
        int base = nav.map().point(point.id).y();
        return footing(nav,x,y,z) == base && MagnetRoom.of(point.id).canCapture(x-point.x,y-base,z-point.z,
                sight(nav,point,x,y,z,base+.5));
    }

    private static int footing(Navigation nav, double x, double y, double z) {
        if (!(x > 0 && x < nav.map().width() && z > 0 && z < nav.map().length() && y > 0 && y < 320)) return 0;
        int ground = nav.floor(x,y,z);
        return ground > 0 && Math.abs(ground-y) <= .51 && nav.fits(x,ground,z,.30,2) ? ground : 0;
    }

    private static boolean sight(Navigation nav, Front.Point point, double x, double y, double z, double targetY) {
        double dx = point.x+.5-x, dz = point.z+.5-z;
        double scale = Math.max(0,1-1.1/Math.max(.01,Math.hypot(dx,dz)));
        return nav.visible(x,y+1.6,z,x+dx*scale,targetY,z+dz*scale);
    }
}
