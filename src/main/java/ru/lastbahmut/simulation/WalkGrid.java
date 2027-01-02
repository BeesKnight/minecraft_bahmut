package ru.lastbahmut.simulation;

import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import ru.lastbahmut.engineering.Blueprint;
import ru.lastbahmut.maps.BattleMap;
import ru.lastbahmut.maps.MapPlan;
import ru.lastbahmut.maps.CityCourtyard;

/**
 * Terrain slice at Y61..66. The low six bits denote collision and the next six
 * denote support. A slit above a wall is visible but cannot support passage.
 */
final class WalkGrid {
    private record Layout(String id, int version, long seed, int width, int length) {}
    private record Sample(int mask,int until) {}
    private static final Map<Layout,short[]> BASES = new LinkedHashMap<>();
    private static final int GROUND = 7 | 7 << 6, BLOCKED = 63, LADDER=4096;
    private static final double EPS = 1e-7;
    final int width,length,bridge,river,ford,bank,deck;
    final BattleMap map;
    private final short[] base;
    private short[] cells;
    private boolean open = true, cityGate;
    private List<MapPlan.GunChange> yard=List.of();
    private int tick,version,worksVersion;
    private Map<Blueprint,Integer> works = Map.of();
    private Map<Blueprint,java.util.List<Blueprint.Cell>> building=Map.of();
    private final Map<Integer,Integer> partial=new HashMap<>();
    private Map<String,Integer> bunkers = Map.of();
    private Navigation.Probe probe;
    private final Map<Integer,Sample> samples = new HashMap<>();
    private final Map<Integer,Integer> changes = new HashMap<>();

    WalkGrid(BattleMap map) {
        this.map=map;
        width=map.width();
        length=map.length();
        bridge=map.point("bridge").x();
        river=map.point("bridge").z();
        ford=map.point("westA").x();
        bank=map.riverRadius();
        deck=map.bridgeRadius();
        base=layout(map);
        cells=base;
    }

    private static synchronized short[] layout(BattleMap map) {
        Layout key=new Layout(map.id(),map.version(),map.seed(),map.width(),map.length());
        var cached=BASES.get(key);
        if (cached!=null) return cached;
        short[] result=new short[map.width()*map.length()];
        Arrays.fill(result,(short)GROUND);
        for (var f : MapPlan.forMap(map).fills()) {
            int from=Math.max(f.y(),61),to=Math.min(f.y()+f.dy(),67);
            if (from>=to) continue;
            boolean solid=switch(f.tile()) {
                case AIR,WATER,RED_BANNER,WHITE_BANNER,BLUE_BANNER,WHITE_CARPET,GREEN_CARPET,MOSS_CARPET,
                    BROWN_CARPET,FLOWERS,LADDER_EAST,LADDER_WEST,LADDER_NORTH,LADDER_SOUTH -> false;
                default -> true;
            };
            int flags=((1<<(to-from))-1)<<(from-61);
            int mask=flags | (flags&7)<<6;
            for (int z=f.z();z<f.z()+f.dz();z++) {
                int end=z*map.width()+f.x()+f.dx();
                for (int n=end-f.dx();n<end;n++) result[n]=(short)(solid ? result[n]|mask : result[n]&~mask);
            }
        }
        // The channel is not a pedestrian route, even when it freezes. Only the deck and ford cross it.
        int river=map.point("bridge").z(), road=map.point("bridge").x(), ford=map.point("westA").x();
        for (int z=river-map.riverRadius();z<=river+map.riverRadius();z++) {
            for (int x=0;x<map.width();x++)
                if (Math.abs(x-road)>=map.bridgeRadius() && Math.abs(x-ford)>3) result[z*map.width()+x]=0;
        }
        if (BASES.size()>=4) BASES.remove(BASES.keySet().iterator().next());
        BASES.put(key,result);
        return result;
    }

    void works(Map<Blueprint,Integer> plans) {
        if (works.equals(plans)) return;
        works=new LinkedHashMap<>(plans);
        rebuild();
    }

    // Keep active jobs sparse: a single shovel stroke must not copy the whole winter map.
    void construction(Map<Blueprint,java.util.List<Blueprint.Cell>> placed) {
        if(building.equals(placed))return;
        building=Map.copyOf(placed);
        refreshConstruction();
        invalidate();
    }

    private void refreshConstruction() {
        partial.clear();
        for(var steps:building.values()) for(var b:steps) {
            if(!inside(b.x(),b.z()) || b.y()<61 || b.y()>66)continue;
            int at=b.z()*width+b.x(), bit=1<<(b.y()-61);
            int mask=partial.getOrDefault(at,(int)cells[at]);
            if(b.tile().passable()) {
                if(b.y()<64)mask&=~(bit|bit<<6);
                if(b.tile()==Blueprint.Material.LADDER)mask|=LADDER;
            } else {
                mask|=bit;
                if(b.y()<64 && b.tile().footing())mask|=bit<<6;
            }
            partial.put(at,mask);
        }
    }

    void bunkers(Map<String,Integer> hp) {
        if (bunkers.equals(hp)) return;
        bunkers=Map.copyOf(hp);
        rebuild();
    }

    private void rebuild() {
        worksVersion++;
        if (works.isEmpty() && bunkers.isEmpty() && !cityGate && yard.isEmpty()) cells=base;
        else {
            if (cells==base) cells=base.clone();
            else System.arraycopy(base,0,cells,0,base.length);
            if(cityGate) {
                var gate=CityCourtyard.GATE;
                for(int dz=-CityCourtyard.RADIUS;dz<=CityCourtyard.RADIUS;dz++)
                    cells[(gate.z()+dz)*width+gate.x()]&=~(7<<3);
            }
            for(var b:yard) {
                if(b.y()<64 || b.y()>66)continue;
                int at=b.z()*width+b.x(),bit=1<<(b.y()-61);
                if(b.after()==MapPlan.Tile.AIR || b.after()==MapPlan.Tile.BROWN_CARPET)
                    cells[at]&=~bit;
                else cells[at]|=bit;
            }
            for (var entry : bunkers.entrySet()) {
                if (!map.points().containsKey(entry.getKey()) || entry.getValue()>=1000) continue;
                for (var b : MapPlan.bunkerChanges(map,entry.getKey(),1000,entry.getValue())) {
                    if (b.y()<64 || b.y()>66 || b.tile()!=MapPlan.Tile.AIR) continue;
                    int at=b.z()*width+b.x();
                    cells[at]=(short)(cells[at]&~(1<<(b.y()-61)));
                }
            }
            // Cut the earth first. Air belonging to a roof or one ruined wall cannot erase its neighbour.
            for (boolean excavate : new boolean[]{true,false}) for (var entry : works.entrySet()) {
                var plan=entry.getKey();
                for (var b : plan.cells(entry.getValue())) {
                    if (!inside(b.x(),b.z()) || b.y()<61 || b.y()>66) continue;
                    int at=b.z()*width+b.x(), bit=1<<(b.y()-61);
                    if (excavate) {
                        if (plan.kind().cut() && b.y()<64 && b.tile().passable())
                            cells[at]=(short)(cells[at]&~(bit|bit<<6));
                        if (b.tile()==Blueprint.Material.LADDER) cells[at]|=LADDER;
                    } else if (!b.tile().passable()) {
                        cells[at]=(short)(cells[at]|bit);
                        if (b.y()<64 && b.tile().footing()) cells[at]=(short)(cells[at]|bit<<6);
                    }
                }
            }
        }
        refreshConstruction();
        invalidate();
    }

    private int fixed(int n) { return partial.isEmpty()?cells[n]:partial.getOrDefault(n,(int)cells[n]); }
    private void invalidate() {
        version++;
        changes.clear();
        samples.clear();
    }
    void yardGunRemoved(boolean removed) {
        boolean alreadyRemoved=!yard.isEmpty();
        if(removed==alreadyRemoved)return;
        if(!map.id().equals("long"))throw new IllegalArgumentException("Нет западной батареи");
        yard=removed?MapPlan.yardGunChanges(map):List.of();
        rebuild();
    }
    void cityGate(boolean raised) {
        if(cityGate==raised)return;
        if(!map.id().equals("long"))throw new IllegalArgumentException("Нет городских ворот");
        cityGate=raised;
        rebuild();
    }
    void bridge(boolean intact) {
        if (open!=intact) {
            open=intact;
            invalidate();
        }
    }
    boolean open() { return open; }
    int version() { return version; }
    int worksVersion() { return worksVersion; }
    Map<Blueprint,Integer> works() { return works; }
    boolean standing(String id) { return bunkers.getOrDefault(id,1000)>0; }
    int tick() { return tick; }

    void probe(Navigation.Probe probe) {
        if (this.probe==probe) return;
        this.probe=probe;
        invalidate();
    }

    void advance() {
        tick++;
        if (tick%40==0) samples.entrySet().removeIf(e -> e.getValue().until<tick && !changes.containsKey(e.getKey()));
        if (tick%20==0 && !changes.isEmpty()) {
            // Only a few cells differ in ordinary play. Forget observations when a chunk unloads.
            for (int n : changes.keySet().stream().mapToInt(Integer::intValue).toArray()) inspect(n%width,n/width);
        }
    }

    boolean inside(int x,int z) { return x>=0 && z>=0 && x<width && z<length; }
    private void inspect(int x,int z) {
        if (probe==null || !inside(x,z)) return;
        int n=z*width+x;
        Sample recent=samples.get(n);
        if (recent!=null && recent.until>=tick) return;
        int observed=probe.column(x,z);
        samples.put(n,new Sample(observed,tick+5));
        int fixed=fixed(n);
        // Never open a planned wall ahead of construction. Extra live collision, craters and rubble
        // may close a route. Unknown columns retain their generated terrain without loading a chunk.
        int effective=observed<0 ? fixed : (fixed&LADDER) | ((observed|fixed)&56) | (observed&7) | (observed&fixed&448);
        if (effective==fixed) {
            if (changes.remove(n)!=null) version++;
        } else {
            Integer prior=changes.put(n,effective);
            if (prior==null || prior!=effective) version++;
        }
    }

    void checkAhead(double x,double z,double tx,double tz,double r) {
        if (probe==null) return;
        // Sample a narrow corridor along a local waypoint, avoiding its entire bounding rectangle.
        double dx=tx-x,dz=tz-z;
        int count=Math.max(1,(int)Math.ceil(Math.max(Math.abs(dx),Math.abs(dz))));
        double px=x,pz=z;
        for (int i=1;i<=count;i++) {
            double nx=x+dx*i/count,nz=z+dz*i/count;
            inspectBox(px,pz,nx,nz,r);
            px=nx;
            pz=nz;
        }
    }

    private void inspectBox(double x,double z,double tx,double tz,double r) {
        int a=(int)Math.floor(Math.min(x,tx)-r), b=(int)Math.floor(Math.max(x,tx)+r);
        int c=(int)Math.floor(Math.min(z,tz)-r), d=(int)Math.floor(Math.max(z,tz)+r);
        for (int v=c;v<=d;v++) for (int u=a;u<=b;u++) inspect(u,v);
    }

    private int mask(int x,int z) {
        if (x<=0 || z<=0 || x>=width-1 || z>=length-1) return BLOCKED;
        if (!open && Math.abs(x-bridge)<=deck && Math.abs(z-river)<=deck) return 0;
        int n=z*width+x;
        return changes.isEmpty()?fixed(n):changes.getOrDefault(n,fixed(n));
    }

    int floor(int x,int z) {
        int mask=mask(x,z);
        // Prefer normal grade. Entrances to two-deep trenches require a one-block intermediate step.
        for (int i=3;i>=1;i--) if ((mask&(1<<(i+5)))!=0 && (mask&(3<<i))==0) return 61+i;
        return 0;
    }

    // At least three consecutive occupied columns distinguish a wall from a lone
    // post. Do not query the live level just to draw a status line on a map.
    boolean besideWall(double x,double z) {
        for(int dx=-2;dx<=2;dx++) for(int dz=-2;dz<=2;dz++) {
            int u=(int)x+dx,v=(int)z+dz;
            if((mask(u,v)&24)==0) continue;
            if((mask(u-1,v)&24)!=0 && (mask(u+1,v)&24)!=0
                    || (mask(u,v-1)&24)!=0 && (mask(u,v+1)&24)!=0) return true;
        }
        return false;
    }

    /** Test the swept rectangular footprint at the higher of two consecutive foot levels. */
    private int span(double x,double z,double tx,double tz,double radius,int height,int previous) {
        int minX=(int)Math.floor(Math.min(x,tx)-radius+EPS),maxX=(int)Math.floor(Math.max(x,tx)+radius-EPS);
        int minZ=(int)Math.floor(Math.min(z,tz)-radius+EPS),maxZ=(int)Math.floor(Math.max(z,tz)+radius-EPS);
        int end=floor((int)tx,(int)tz);
        if (end==0) return 0;
        int y=Math.max(previous,end);
        boolean climb=false;
        int low=y;
        for(int v=minZ;v<=maxZ;v++) for(int u=minX;u<=maxX;u++) {
            int floor=floor(u,v);
            if(floor==0) return 0;
            if ((mask(u,v)&LADDER)!=0) climb=true;
            low=Math.min(low,floor);
            y=Math.max(y,floor);
        }
        if(y-low>1 && (!climb || radius>.5)) return 0;
        int body=((1<<height)-1)<<(y-61);
        for(int v=minZ;v<=maxZ;v++) for(int u=minX;u<=maxX;u++) {
            int bits=mask(u,v);
            if ((bits&body)!=0 || (bits&448)==0) return 0;
        }
        return end;
    }

    boolean fits(double x,double z,double radius,int height) {
        int y=floor((int)x,(int)z);
        return y!=0 && span(x,z,x,z,radius,height,y)!=0;
    }

    /** Conservative swept boxes, not just endpoint tests. Corner contacts cannot clip a wall. */
    boolean clear(double x,double z,double tx,double tz,double radius,int height) {
        double dx=tx-x,dz=tz-z;
        int count=Math.max(1,(int)Math.ceil(Math.max(Math.abs(dx),Math.abs(dz))*4));
        int y=floor((int)x,(int)z);
        if (y==0) return false;
        double px=x,pz=z;
        for (int i=1;i<=count;i++) {
            double nx=x+dx*i/count,nz=z+dz*i/count;
            y=span(px,pz,nx,nz,radius,height,y);
            if (y==0) return false;
            px=nx; pz=nz;
        }
        return true;
    }

    boolean sight(double x,double z,double tx,double tz) {
        int y=floor((int)x,(int)z),target=floor((int)tx,(int)tz);
        if (y==0 || target==0) return false;
        int n=Math.max(1,(int)Math.ceil(Math.hypot(tx-x,tz-z)*3));
        for (int i=1;i<n;i++) {
            double t=i/(double)n;
            int eye=(int)(y+1.5+(target-y)*t);
            if ((mask((int)(x+(tx-x)*t),(int)(z+(tz-z)*t)) & (1<<(eye-61)))!=0) return false;
        }
        return true;
    }
}
