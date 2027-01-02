package ru.lastbahmut.platform;

import ru.lastbahmut.engineering.Shell.Position;
import ru.lastbahmut.maps.BattleMap;
import ru.lastbahmut.maps.MapPlan;
import ru.lastbahmut.maps.SiteAccess;
import ru.lastbahmut.maps.relief.Relief;
import ru.lastbahmut.siege.BattleDamage;
import ru.lastbahmut.siege.FixedFort;
import ru.lastbahmut.simulation.Navigation;

/** Damage volumes in block coordinates. Keep the range and material rules independent of loaded chunks. */
final class SiegeZones {
    private SiegeZones() {}

    static boolean inside(BattleMap map,Position p) {
        return p.x()>=0 && p.x()<map.width() && p.z()>=0 && p.z()<map.length()
                && p.y()>=Relief.MIN_Y && p.y()<Relief.MAX_Y_EXCLUSIVE;
    }

    /** Test the remaining terrain under the trajectory. Roofs and other overhangs
     * have separate collision shapes, so never select a walkable storey above the shot. */
    static int surface(BattleMap map,Navigation nav,int x,int z) {
        int y=map.feet(x,z);
        while(y>Relief.MIN_Y && nav.tileAt(x,y-1,z)==MapPlan.Tile.AIR)y--;
        return y;
    }

    static boolean bridge(BattleMap map,Position p) {
        var deck=map.point("bridge");
        int dx=Math.abs((int)p.x()-deck.x()),dz=Math.abs((int)p.z()-deck.z());
        int r=map.bridgeRadius();
        // Only the two edges have rails and lamps above the deck. A shot under
        // the span or on the fixed approach must not tear down the removable part.
        return dx<=r && dz<=r && p.y()>=deck.y()-1 && p.y()<=deck.y()+(dx==r?3:0);
    }

    static BattleDamage.Gate gate(BattleMap map,Position p) {
        var gate=BattleDamage.gate(map,p.x(),p.y(),p.z());
        if(gate==null)return null;
        int y=map.feet(gate.x(),gate.z());
        // The breach and portcullis are below the rampart walk.
        return p.y()>=y && p.y()<=y+6 ? gate : null;
    }

    static String bunker(BattleMap map,Position p) {
        if(!inside(map,p))return null;
        String id=FixedFort.nearest(map,p.x(),p.z());
        if(id==null)return null;
        int floor=map.point(id).y();
        return p.y()>=floor && p.y()<=floor+6?id:null;
    }

    static boolean road(BattleMap map,int x,int z) {
        return BattleDamage.road(map,x,z) && !SiteAccess.protectedCell(map,x,z)
                && MapPlan.forMap(map).road(x,z);
    }

    /** Radius around the struck column, including the vertical distance to each exposed face. */
    static boolean reaches(double impactY,int y,int horizontalSquared,int radius) {
        double dy=impactY-y;
        return horizontalSquared+dy*dy<=radius*radius;
    }
}
