package ru.lastbahmut.maps.routing;

import java.util.HashMap;
import java.util.Map;
import ru.lastbahmut.maps.BattleMap;
import ru.lastbahmut.maps.MapPlan;
import ru.lastbahmut.simulation.Navigation;
import static ru.lastbahmut.maps.routing.Routing.*;

/** Both near and distant traffic consult the very same terrain changes as pedestrians. */
final class MapTerrain implements Terrain {
    private final Navigation nav;
    private final Map<Integer,Boolean> roads=new HashMap<>();
    private final Map<BattleMap.Point,MapPlan.Change> overlay=new HashMap<>();
    private MapPlan plan;
    private BattleMap.Point crossing,ford;
    private int roadRevision;
    private boolean dirty;

    MapTerrain(Navigation nav) { this.nav=nav; }
    @Override public int width() { return nav.map().width(); }
    @Override public int length() { return nav.map().length(); }

    void change(MapPlan.Change c) {
        if (c.x()<0 || c.z()<0 || c.x()>=width() || c.z()>=length()) throw new IllegalArgumentException("Map bounds");
        var key=new BattleMap.Point(c.x(),c.y(),c.z());
        if (!c.equals(overlay.put(key,c))) dirty=true;
    }
    void bridge(boolean intact) { nav.bridge(intact); }
    void road(int x,int z,boolean paved) {
        if (x<0 || z<0 || x>=width() || z>=length()) throw new IllegalArgumentException("Map bounds");
        if (!Boolean.valueOf(paved).equals(roads.put(z*width()+x,paved))) roadRevision++;
    }
    @Override public long revision() {
        if (dirty) {
            nav.changes("routing",overlay.values());
            dirty=false;
        }
        return ((long)roadRevision<<32) | Integer.toUnsignedLong(nav.revision());
    }
    Position standing(double x,double z) {
        revision();
        return new Position(x,nav.floor(x,z),z);
    }
    /** Every admissible crossing of a broken bridge's river meets the ford row, even off road.
     * Distance to that whole interval is a lower bound, never a prescribed waypoint. */
    double fordBound(Position a,Position b,boolean centred) {
        if (nav.bridgeOpen()) return 0;
        if (crossing==null) {
            crossing=nav.map().point("bridge");
            ford=nav.map().point("westA");
        }
        double z=crossing.z()+.5;
        if ((a.z()-z)*(b.z()-z)>=0) return 0;
        double x=ford.x()+.5;
        return distance(a,x,z,centred)+distance(b,x,z,centred);
    }
    private static double distance(Position p,double x,double z,boolean centred) {
        double dx=Math.max(0,Math.abs(p.x()-x)-4), dz=Math.abs(p.z()-z);
        return centred?Math.max(dx,dz)+(Math.sqrt(2)-1)*Math.min(dx,dz):Math.hypot(dx,dz);
    }

    @Override public int floor(int x,int previousY,int z) { return nav.floor(x+.5,previousY,z+.5); }
    @Override public Surface surface(int x,int feet,int z) {
        if (plan==null) plan=MapPlan.forMap(nav.map());
        var forced=roads.isEmpty()?null:roads.get(z*width()+x);
        if (forced!=null?forced:plan.road(x,z) && feet==nav.map().feet(x,z)) return Surface.ROAD;
        var tile=nav.tileAt(x,feet-1,z);
        if (tile==MapPlan.Tile.POLISHED_ANDESITE && forced==null) return Surface.ROAD;
        // A prepared dirt bed still has the old snow speed until the section is commissioned.
        if (tile==MapPlan.Tile.DIRT && plan.tileAt(x,feet-1,z)==MapPlan.Tile.SNOW_BLOCK) return Surface.SNOW;
        return switch(tile) {
            case SNOW_BLOCK -> Surface.SNOW;
            case PACKED_ICE -> Surface.ICE;
            default -> Surface.GROUND;
        };
    }
    @Override public boolean clear(Position a,Position b,Profile p) {
        return a.y()>0 && b.y()>0 &&
                nav.clear(a.x(),Math.round(a.y()),a.z(),b.x(),Math.round(b.y()),b.z(),p.radius(),p.height());
    }
    @Override public void checkAhead(Position a,Position b,Profile p) {
        nav.checkAhead(a.x(),a.z(),b.x(),b.z(),p.radius());
    }
}
