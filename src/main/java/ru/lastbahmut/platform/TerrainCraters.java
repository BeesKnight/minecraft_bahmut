package ru.lastbahmut.platform;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import java.util.function.Predicate;
import ru.lastbahmut.maps.BattleMap;
import ru.lastbahmut.maps.MapPlan;
import ru.lastbahmut.maps.MapPlan.Change;
import ru.lastbahmut.maps.MapPlan.Tile;
import ru.lastbahmut.maps.SiteAccess;
import ru.lastbahmut.siege.BattleDamage;

/** Excavations outside the original road and gate ledger. Only natural, exposed ground is diggable. */
final class TerrainCraters {
    record Hole(int x,int z,double impactY,int radius,List<Change> removed,String engineer,long due) {
        Hole { removed=List.copyOf(removed); }
        Hole assign(String worker,long until) {
            return new Hole(x,z,impactY,radius,removed,worker,until);
        }
        double distance2(double px,double pz) {
            double dx=px-x-.5,dz=pz-z-.5;
            return dx*dx+dz*dz;
        }
    }

    private final List<Hole> holes=new ArrayList<>();
    private long revision;
    private transient List<Change> overlay;
    long revision() { return revision; }
    boolean attached() { return overlay!=null; }
    List<Change> overlay() { return overlay==null?List.of():overlay; }
    List<Hole> holes() { return List.copyOf(holes); }

    /** Cut a shallow rim and a deeper core. Loose uphill shoulders slump one extra
     * layer inside the rim. Only exposed columns are eligible, never buried supports. */
    static List<Change> shape(BattleMap map,int x,int z,int radius,Predicate<Change> matches) {
        if(x<1 || z<1 || x>=map.width()-1 || z>=map.length()-1)return List.of();
        return shape(map,x,map.feet(x,z),z,radius,matches);
    }

    static List<Change> shape(BattleMap map,int x,double impactY,int z,int radius,Predicate<Change> matches) {
        if(radius<2 || radius>3 || map.sectors()==0 || SiteAccess.protectedCell(map,x,z)
                || !SiegeZones.reaches(impactY,map.feet(x,z),0,radius))return List.of();
        var plan=MapPlan.forMap(map);
        int altitude=map.feet(x,z);
        var result=new ArrayList<Change>();
        for(int dx=-radius;dx<=radius;dx++)for(int dz=-radius;dz<=radius;dz++) {
            int u=x+dx,v=z+dz,r2=dx*dx+dz*dz;
            if(r2>radius*radius || SiteAccess.protectedCell(map,u,v)
                    || Math.abs(v-map.point("bridge").z())<=map.riverRadius()+2)continue;
            int feet=map.feet(u,v);
            if(!SiegeZones.reaches(impactY,feet,r2,radius) || !matches.test(new Change(u,feet,v,Tile.AIR)))continue;
            boolean slump=feet>altitude && r2<radius*radius;
            int depth=slump || r2<=(radius-2)*(radius-2)?2:1;
            for(int y=feet-1;y>=feet-depth;y--) {
                Tile tile=plan.tileAt(u,y,v);
                if(!soil(tile) || !SiegeZones.reaches(impactY,y+1,r2,radius))break;
                var cell=new Change(u,y,v,tile);
                if(!matches.test(cell))break;
                result.add(cell);
            }
        }
        // The serialized order is also the repair order. Restore the underlying
        // strata first even when columns on opposite sides have different heights.
        result.sort(Comparator.comparingInt(Change::y));
        return List.copyOf(result);
    }

    private static boolean soil(Tile tile) {
        return switch(tile) {
            case DIRT,COARSE_DIRT,PACKED_MUD,PODZOL,SNOW_BLOCK,GRAVEL,CLAY,SAND -> true;
            default -> false;
        };
    }

    Hole excavate(BattleMap map,int x,int z,int radius,Predicate<Change> matches) {
        if(x<1 || z<1 || x>=map.width()-1 || z>=map.length()-1)return null;
        return excavate(map,x,map.feet(x,z),z,radius,matches);
    }

    Hole excavate(BattleMap map,int x,double impactY,int z,int radius,Predicate<Change> matches) {
        if(holes.size()>=256 || holes.stream().anyMatch(h->h.distance2(x+.5,z+.5)<=16))return null;
        var cells=shape(map,x,impactY,z,radius,matches);
        if(cells.isEmpty())return null;
        var hole=new Hole(x,z,impactY,radius,cells,"",0);
        holes.add(hole);
        return hole;
    }

    boolean busy(String worker) { return holes.stream().anyMatch(h->worker.equals(h.engineer)); }

    boolean assign(Hole hole,String engineer,long now) {
        int i=holes.indexOf(hole);
        if(i<0 || !hole.engineer.isEmpty() || busy(engineer))return false;
        holes.set(i,hole.assign(engineer,now+BattleDamage.REPAIR_TICKS));
        return true;
    }

    void interrupt(Hole hole) {
        int i=holes.indexOf(hole);
        if(i>=0)holes.set(i,hole.assign("",0));
    }

    boolean finish(Hole hole,long now) {
        return !hole.engineer.isEmpty() && now>=hole.due && holes.remove(hole);
    }

    /** Reject forged coordinates and restore the navigation overlay from both damage sources. */
    void restore(BattleMap map,long now,BattleDamage ledger) {
        if(revision<0 || revision==Long.MAX_VALUE || holes.size()>256)throw invalid();
        var workers=new HashSet<String>();
        var positions=new HashSet<BattleMap.Point>();
        for(var repair:ledger.repairs())workers.add(repair.worker());
        for(var site:ledger.damage())for(var c:site.cells())positions.add(new BattleMap.Point(c.x(),c.y(),c.z()));
        for(var hole:holes) {
            if(hole.removed.isEmpty() || hole.removed.size()>54 || hole.engineer==null
                    || hole.engineer.isEmpty()!=(hole.due==0) || hole.due<0 || hole.due>now+BattleDamage.REPAIR_TICKS)
                throw invalid();
            if(!hole.engineer.isEmpty()) {
                UUID.fromString(hole.engineer);
                if(!workers.add(hole.engineer))throw invalid();
            }
            // A missing upper layer makes all lower layers in that column unreachable.
            // Replaying the admissible subset also checks the recovery order.
            var expected=shape(map,hole.x,hole.impactY,hole.z,hole.radius,c->c.tile()==Tile.AIR || hole.removed.contains(c));
            if(!expected.equals(hole.removed))throw invalid();
            for(var c:hole.removed)
                if(!positions.add(new BattleMap.Point(c.x(),c.y(),c.z())))throw invalid();
        }
        rebuild(ledger);
    }

    private static IllegalArgumentException invalid() { return new IllegalArgumentException("Invalid crater ledger"); }

    void changed(BattleDamage ledger) {
        revision++;
        rebuild(ledger);
    }

    private void rebuild(BattleDamage ledger) {
        var next=new ArrayList<Change>();
        for(var d:ledger.damage())for(var c:d.cells())next.add(new Change(c.x(),c.y(),c.z(),Tile.AIR));
        for(var h:holes)for(var c:h.removed)next.add(new Change(c.x(),c.y(),c.z(),Tile.AIR));
        overlay=List.copyOf(next);
    }
}
