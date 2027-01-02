package ru.lastbahmut.simulation;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import ru.lastbahmut.engineering.Blueprint;
import ru.lastbahmut.maps.BattleMap;
import ru.lastbahmut.maps.MapPlan;
import ru.lastbahmut.maps.CityCourtyard;
import ru.lastbahmut.maps.relief.Relief;

/**
 * Collision, floor and ladder masks indexed by column. A shared palette keeps even a
 * five-million-column map at two bytes per column plus the distinct vertical profiles.
 * Campaign edits and short-lived observations are sparse, never copies of the map.
 */
final class WalkGrid {
    private static final int LOW=40, HIGH=LOW+Long.SIZE;
    private static final double EPS=1e-7;
    private static long bit(int y) { return 1L<<(y-LOW); }
    private static long range(int low,int high) {
        return (-1L<<Math.max(0,low-LOW)) & (-1L>>>Math.max(0,HIGH-high));
    }
    private record Column(long solid,long support,long ladder,long stairs) {
        Column paint(long mask,int action) {
            return new Column((solid&~mask) | ((action&1)!=0 ? mask : 0),
                    (support&~mask) | ((action&2)!=0 ? mask : 0),
                    (ladder&~mask) | ((action&4)!=0 ? mask : 0),
                    (stairs&~mask) | ((action&8)!=0 ? mask : 0));
        }
        long floors(int height) {
            long air=~solid;
            for(int i=1;i<height;i++) air&=~(solid>>>i);
            return (support<<1)&air;
        }
    }
    private static int action(MapPlan.Tile tile) {
        return switch(tile) {
            case AIR,WATER,RED_BANNER,WHITE_BANNER,BLUE_BANNER,WHITE_CARPET,GREEN_CARPET,MOSS_CARPET,
                    BROWN_CARPET,FLOWERS -> 0;
            case LADDER_EAST,LADDER_WEST,LADDER_NORTH,LADDER_SOUTH -> 4;
            case STRIPPED_BEAM_Z,YELLOW_CONCRETE -> 11;
            case BARRIER,SPRUCE_FENCE,OAK_FENCE,IRON_BARS,IRON_GRILLE_X,IRON_GRILLE_Z,
                    WOOD_RAIL_X,WOOD_RAIL_Z,SPRUCE_LEAVES,OAK_LEAVES,LANTERN,SOUL_LANTERN,
                    CHAIN,CHAIN_X,CHAIN_Z,HANGING_LIGHT,HANGING_SOUL,LODESTONE -> 1;
            default -> tile.name().contains("_STAIRS_") ? 11 : 3;
        };
    }

    private record Layout(char[] ids,Column[] profiles) {
        Column get(int index) { return profiles[ids[index]]; }
    }
    private static final Map<MapPlan,Layout> BASES=new java.util.WeakHashMap<>();
    private static final Column OUTSIDE=new Column(-1L,0,0,0);
    private record Sample(int until,int low,int high) {}
    final int width,length,bridge,river,ford,bank,deck;
    final BattleMap map;
    private final MapPlan plan;
    private final Layout base;
    private boolean open = true, cityGate;
    private int tick,version,worksVersion;
    private Map<Blueprint,Integer> works = Map.of();
    private Map<Blueprint,List<Blueprint.Cell>> building=Map.of();
    private Map<String,Integer> bunkers = Map.of();
    private final Map<String,List<MapPlan.Change>> layers=new LinkedHashMap<>();
    private Map<Integer,Column> edits=new HashMap<>();
    private final BitSet changedColumns=new BitSet();
    // Almost all path requests miss both sparse maps. Avoid boxing a key on every footprint lookup.
    private final BitSet edited=new BitSet(),observed=new BitSet();
    private final Map<Integer,MapPlan.Tile> tiles=new HashMap<>();
    private Navigation.Probe probe;
    private Navigation.Probe3D volume;
    private final Map<Integer,Sample> samples=new HashMap<>();
    private final Map<Integer,Column> observations=new HashMap<>();

    WalkGrid(BattleMap map) {
        this.map=map;
        width=map.width();
        length=map.length();
        bridge=map.point("bridge").x();
        river=map.point("bridge").z();
        ford=map.point("westA").x();
        bank=map.riverRadius();
        deck=map.bridgeRadius();
        plan=MapPlan.forMap(map);
        base=layout(plan,width,length);
    }

    private static synchronized Layout layout(MapPlan plan,int width,int length) {
        Layout cached=BASES.get(plan);
        if(cached!=null)return cached;
        var ids=new char[width*length];
        var profiles=new ArrayList<Column>();
        var index=new HashMap<Column,Character>();
        // Height of the vanilla flat generator underneath the map program.
        long substrate=range(LOW,64);
        var soil=new Column(substrate,substrate,0,0);
        profiles.add(soil);
        index.put(soil,(char)0);
        for(var f:plan.fills()) {
            int from=Math.max(f.y(),LOW),to=Math.min(f.y()+f.dy(),HIGH);
            if(from>=to)continue;
            long mask=range(from,to);
            int action=action(f.tile()),prev=-1;
            char next=0;
            for(int z=f.z();z<f.z()+f.dz();z++) {
                int end=z*width+f.x()+f.dx();
                for(int n=end-f.dx();n<end;n++) {
                    if(ids[n]!=prev) {
                        prev=ids[n];
                        Column updated=profiles.get(prev).paint(mask,action);
                        Character id=index.get(updated);
                        if(id==null) {
                            if(profiles.size()>Character.MAX_VALUE)throw new IllegalStateException("Profile limit");
                            id=(char)profiles.size();
                            index.put(updated,id);
                            profiles.add(updated);
                        }
                        next=id;
                    }
                    ids[n]=next;
                }
            }
        }
        var result=new Layout(ids,profiles.toArray(Column[]::new));
        BASES.put(plan,result);
        return result;
    }

    void works(Map<Blueprint,Integer> plans) {
        if (works.equals(plans)) return;
        works=new LinkedHashMap<>(plans);
        rebuild();
    }

    void construction(Map<Blueprint,List<Blueprint.Cell>> placed) {
        if(building.equals(placed))return;
        var next=new LinkedHashMap<Blueprint,List<Blueprint.Cell>>();
        placed.forEach((b,cells)->next.put(b,List.copyOf(cells)));
        building=next;
        rebuild();
    }

    void bunkers(Map<String,Integer> hp) {
        if (bunkers.equals(hp)) return;
        bunkers=Map.copyOf(hp);
        rebuild();
    }

    void changes(String source,Collection<MapPlan.Change> cells) {
        var next=List.copyOf(cells);
        if(next.equals(layers.getOrDefault(source,List.of())))return;
        layers.put(source,next);
        rebuild();
    }

    private void paint(int x,int y,int z,MapPlan.Tile tile,int flags) {
        if(!inside(x,z) || y<LOW || y>=HIGH)return;
        int n=z*width+x;
        edits.put(n,fixed(n).paint(bit(y),flags));
        edited.set(n);
        tiles.put(n*64+y-LOW,tile);
    }
    private void paint(MapPlan.Change b) {
        paint(b.x(),b.y(),b.z(),b.tile(),action(b.tile()));
    }
    private void place(Blueprint plan,Blueprint.Cell b,Map<Integer,Blueprint> cuts) {
        if(plan.kind().cut()) {
            int n=b.z()*width+b.x();
            var existing=cuts.get(n);
            if(existing!=null && !existing.equals(plan)) {
                if(works.getOrDefault(plan,1)<=0)return;
                int y=plan.feet(b.x(),b.z());
                if(b.y()<y-2 || b.y()>=y)return;
                paint(b.x(),b.y(),b.z(),MapPlan.Tile.AIR,0);
                if(b.y()==y-1 && tiles.get(n*64+y-LOW)==MapPlan.Tile.MUD_SLAB)
                    paint(b.x(),y,b.z(),MapPlan.Tile.AIR,0);
                return;
            }
            if(works.getOrDefault(plan,1)>0)cuts.put(n,plan);
        } else if(b.tile().passable() && b.tile()!=Blueprint.Material.LADDER)return;
        var tile=b.tile().tile();
        int flags=b.tile().passable()?action(tile):b.tile().footing()?3:1;
        if(plan.terraced() && b.y()==plan.feet()-1 && b.tile().footing())flags|=8;
        paint(b.x(),b.y(),b.z(),tile,flags);
    }

    private void rebuild() {
        worksVersion++;
        var old=edits;
        edits=new HashMap<>();
        edited.clear();
        tiles.clear();
        if(cityGate) {
            var gate=CityCourtyard.GATE;
            for(int dz=-CityCourtyard.RADIUS;dz<=CityCourtyard.RADIUS;dz++)
                for(int h=0;h<CityCourtyard.HEIGHT;h++)
                    paint(gate.x(),gate.y()+h,gate.z()+dz,MapPlan.Tile.AIR,0);
        }
        for(var entry:bunkers.entrySet()) {
            if(!map.points().containsKey(entry.getKey()) || entry.getValue()>=1000)continue;
            MapPlan.bunkerChanges(map,entry.getKey(),1000,entry.getValue()).forEach(this::paint);
        }
        // Cut the earth first. Air belonging to a roof or one ruined wall cannot erase its neighbour.
        var cuts=new HashMap<Integer,Blueprint>();
        for(boolean excavate:new boolean[]{true,false}) for(var entry:works.entrySet()) {
            var b=entry.getKey();
            if(b.kind().cut()!=excavate)continue;
            for(var c:b.cells(entry.getValue()))place(b,c,cuts);
        }
        building.forEach((b,cells)->cells.forEach(c->place(b,c,cuts)));
        for(var layer:layers.entrySet())if(!layer.getKey().equals("craters"))layer.getValue().forEach(this::paint);
        layers.getOrDefault("craters",List.of()).forEach(this::paint);
        // Replay the actual destruction template last. A road cannot reconstitute a missing deck.
        if(!open)for(var f:MapPlan.bridge(map,false)) {
            for(int z=f.z();z<f.z()+f.dz();z++)for(int x=f.x();x<f.x()+f.dx();x++)
                for(int y=f.y();y<f.y()+f.dy();y++)paint(x,y,z,f.tile(),action(f.tile()));
        }
        if(map.id().equals("long")) {
            // Only persistent geometry affects supply. A transient entity probe never cuts a link.
            old.forEach((key,column)->{
                if(!column.equals(fixed(key)))changedColumns.set(key);
            });
            edits.forEach((key,column)->{
                if(!column.equals(old.getOrDefault(key,base.get(key))))changedColumns.set(key);
            });
        }
        invalidate();
    }

    java.util.BitSet takeChangedColumns() {
        var changed=(java.util.BitSet)changedColumns.clone();
        changedColumns.clear();
        return changed;
    }

    private Column fixed(int n) { return edited.get(n)?edits.get(n):base.get(n); }
    void invalidate() {
        version++;
        observations.clear();
        observed.clear();
        samples.clear();
    }
    void cityGate(boolean raised) {
        if(cityGate==raised)return;
        if(!map.id().equals("long"))throw new IllegalArgumentException("cityGate");
        cityGate=raised;
        rebuild();
    }
    void bridge(boolean intact) {
        if (open!=intact) {
            open=intact;
            rebuild();
        }
    }
    boolean open() { return open; }
    int version() { return version; }
    int worksVersion() { return worksVersion; }
    Map<Blueprint,Integer> works() { return works; }
    boolean standing(String id) { return bunkers.getOrDefault(id,1000)>0; }
    int tick() { return tick; }

    void probe(Navigation.Probe probe,Navigation.Probe3D volume) {
        if(this.probe==probe && this.volume==volume)return;
        this.probe=probe;
        this.volume=volume;
        invalidate();
    }

    void advance() {
        tick++;
        if(tick%40==0)samples.entrySet().removeIf(e->e.getValue().until<tick && !observed.get(e.getKey()));
        if(tick%20==0 && !observations.isEmpty()) {
            for(int n=observed.nextSetBit(0);n>=0;n=observed.nextSetBit(n+1)) {
                Sample recent=samples.get(n);
                if(recent.until<tick)inspect(n%width,n/width,recent.low,recent.high);
            }
        }
    }

    boolean inside(int x,int z) { return x>=0 && z>=0 && x<width && z<length; }
    private void inspect(int x,int z,int y) {
        if(!inside(x,z))return;
        if(y==0)y=map.feet(x,z);
        if(y<LOW || y>=HIGH)return;
        int n=z*width+x;
        Sample recent=samples.get(n);
        int low=volume==null?61:Math.max(LOW,y-4),high=volume==null?67:Math.min(HIGH,y+5);
        // Two actors can stand below and above the same gallery. Sampling the
        // courtyard must not erase a live obstruction on the upper floor.
        if(recent!=null && (recent.until>=tick || observed.get(n))) {
            if(recent.until>=tick && recent.low<=low && recent.high>=high)return;
            low=Math.min(low,recent.low);
            high=Math.max(high,recent.high);
        }
        inspect(x,z,low,high);
    }

    private void inspect(int x,int z,int low,int high) {
        int n=z*width+x;
        samples.put(n,new Sample(tick+5,low,high));
        Column fixed=fixed(n),effective=fixed;
        int old=volume==null?probe.column(x,z):-1;
        if(volume!=null || old>=0) {
            long solid=fixed.solid,support=fixed.support,ladder=fixed.ladder;
            for(int h=low;h<high;h++) {
                int state=volume!=null?volume.block(x,h,z):(old&(1<<(h-61)))==0?0:
                        h>=64 || (old&(1<<(h-55)))!=0?2:1;
                if(state<0)continue;
                long b=bit(h);
                // A stale live chunk must never open a hole in a wall under construction.
                if(state==1 || state==2)solid|=b;
                else if(h<map.feet(x,z))solid&=~b;
                if(state!=2)support&=~b;
                if(state!=3 && volume!=null)ladder&=~b;
            }
            effective=new Column(solid,support,ladder,fixed.stairs);
        }
        if(effective.equals(fixed)) {
            if(observations.remove(n)!=null) {
                observed.clear(n);
                version++;
            }
        } else if(!effective.equals(observations.put(n,effective))) {
            observed.set(n);
            version++;
        }
    }

    void checkAhead(double x,double z,double tx,double tz,double r,int feet) {
        if(probe==null && volume==null)return;
        if(!(x>=0 && x<width && z>=0 && z<length && tx>=0 && tx<width && tz>=0 && tz<length && r>=0 && r<=16))return;
        double dx=tx-x,dz=tz-z;
        int count=Math.max(1,(int)Math.ceil(Math.max(Math.abs(dx),Math.abs(dz))));
        double px=x,pz=z;
        for(int i=1;i<=count;i++) {
            double nx=x+dx*i/count,nz=z+dz*i/count;
            int a=(int)Math.floor(Math.min(px,nx)-r),b=(int)Math.floor(Math.max(px,nx)+r);
            int c=(int)Math.floor(Math.min(pz,nz)-r),d=(int)Math.floor(Math.max(pz,nz)+r);
            // Follow the reachable level as the local waypoint crosses a flight of stairs.
            if(feet!=0) {
                int next=near((int)nx,feet,(int)nz,2);
                if(next!=0)feet=next;
            }
            for(int v=c;v<=d;v++)for(int u=a;u<=b;u++)inspect(u,v,feet);
            px=nx;pz=nz;
        }
    }
    void checkAhead(double x,double z,double tx,double tz,double r) { checkAhead(x,z,tx,tz,r,0); }

    private boolean broken(int x,int z) {
        return !open && Math.abs(x-bridge)<=deck && Math.abs(z-river)<=deck;
    }

    MapPlan.Tile tileAt(int x,int y,int z) {
        if(!inside(x,z) || y<LOW || y>=HIGH)return MapPlan.Tile.BARRIER;
        var tile=tiles.isEmpty()?null:tiles.get((z*width+x)*64+y-LOW);
        return tile!=null?tile:plan.tileAt(x,y,z);
    }

    private Column column(int x,int z) {
        if(x<=0 || z<=0 || x>=width-1 || z>=length-1)return OUTSIDE;
        int n=z*width+x;
        return observed.get(n)?observations.get(n):fixed(n);
    }

    boolean closed(int x,int z) {
        // The frozen channel is not a pedestrian route. Only the deck and ford cross it.
        return Math.abs(z-river)<=bank && (broken(x,z) || Math.abs(x-bridge)>=deck && Math.abs(x-ford)>3);
    }

    private long floors(int x,int z,int height,Column c) {
        if(c==OUTSIDE || closed(x,z))return 0;
        long floors=c.floors(height);
        // Ground-level props and low cover are not steps. Upper floors are accessible
        // only through a continuous succession of steps or a physical ladder.
        return floors&~(bit(map.feet(x,z)+1)&~(c.stairs<<1));
    }

    int floor(int x,int z) {
        Column c=column(x,z);
        long floors=floors(x,z,2,c);
        if(floors==0)return 0;
        long choices=floors&range(LOW,map.feet(x,z)+2);
        return choices==0?0:LOW+63-Long.numberOfLeadingZeros(choices);
    }

    int near(int x,int y,int z,int height) {
        if(y<=LOW || y>=HIGH-height)return 0;
        return near(x,y,z,height,column(x,z));
    }
    private int near(int x,int y,int z,int height,Column c) {
        long choices=floors(x,z,height,c);
        if((choices&bit(y))!=0)return y;
        if((choices&bit(y+1))!=0)return y+1;
        if((choices&bit(y-1))!=0)return y-1;
        return 0;
    }

    boolean besideWall(double x,int y,double z) {
        if(y<LOW || y>=HIGH-1)return false;
        long body=3L<<(y-LOW);
        for(int dx=-2;dx<=2;dx++)for(int dz=-2;dz<=2;dz++) {
            int u=(int)x+dx,v=(int)z+dz;
            if((column(u,v).solid&body)==0)continue;
            if((column(u-1,v).solid&column(u+1,v).solid&body)!=0
                    || (column(u,v-1).solid&column(u,v+1).solid&body)!=0)return true;
        }
        return false;
    }

    boolean climb(int x,int y,int z,int ty,int height) {
        if(Math.min(y,ty)<=LOW || Math.max(y,ty)>=HIGH-height || Math.abs(y-ty)!=1)return false;
        Column c=column(x,z);
        return !closed(x,z) && (c.ladder&bit(Math.min(y,ty)))!=0
                && (c.solid&range(Math.min(y,ty),Math.max(y,ty)+height))==0;
    }

    private static boolean ladder(Column c,int y,int height) {
        return (c.ladder&(bit(y)|bit(y-1)))!=0 && (c.solid&range(y,y+height))==0;
    }

    private int level(int x,int y,int z,double radius,int height) {
        Column c=column(x,z);
        if(radius<=.5 && c.ladder!=0 && !closed(x,z) && ladder(c,y,height))return y;
        return near(x,y,z,height,c);
    }

    /** Test the swept rectangular footprint at the higher of two consecutive foot levels. */
    private int span(double x,double z,double tx,double tz,double radius,int height,int previous) {
        int minX=(int)Math.floor(Math.min(x,tx)-radius+EPS),maxX=(int)Math.floor(Math.max(x,tx)+radius-EPS);
        int minZ=(int)Math.floor(Math.min(z,tz)-radius+EPS),maxZ=(int)Math.floor(Math.max(z,tz)+radius-EPS);
        int u=(int)tx,v=(int)tz;
        int end=level(u,previous,v,radius,height);
        if(end==0)return 0;
        if(minX==maxX && minZ==maxZ && previous==end)return end;
        int high=Math.max(previous,end),low=Math.min(previous,end);
        for(int j=minZ;j<=maxZ;j++)for(int i=minX;i<=maxX;i++) {
            if(i==u && j==v)continue;
            int level=level(i,previous,j,radius,height);
            if(level==0)return 0;
            low=Math.min(low,level);
            high=Math.max(high,level);
            if(high-low>1)return 0;
        }
        if(high==low)return end;
        long body=range(high,high+height);
        for(int j=minZ;j<=maxZ;j++)for(int i=minX;i<=maxX;i++)
            if((column(i,j).solid&body)!=0)return 0;
        return end;
    }

    /** Centre-to-centre neighbour in the pedestrian grid. A single swept footprint
     * includes both orthogonal corner cells on a diagonal, even for narrow bodies. */
    int neighbour(int x,int y,int z,int tx,int tz,double radius,int height) {
        return radius<=.5 ? span(x+.5,z+.5,tx+.5,tz+.5,radius,height,y)
                : walk(x+.5,y,z+.5,tx+.5,tz+.5,radius,height);
    }

    boolean fits(double x,double z,double radius,int height) {
        return fits(x,floor((int)x,(int)z),z,radius,height);
    }
    boolean fits(double x,int y,double z,double radius,int height) {
        return y>LOW && y<HIGH-height && x>0 && x<width && z>0 && z<length
                && radius>0 && radius<=16 && height>0 && height<=16
                && span(x,z,x,z,radius,height,y)==y;
    }

    /** An unsupported remote unit drops by at most one block a tick. The entire
     * sweep must be empty. Never sink through a ledge, a rung or the river deck. */
    boolean canDrop(double x,int y,double z,double radius,int height) {
        if(!(x>0 && x<width && z>0 && z<length && y>LOW+1 && y<HIGH-height))return false;
        int left=(int)Math.floor(x-radius+EPS),right=(int)Math.floor(x+radius-EPS);
        int north=(int)Math.floor(z-radius+EPS),south=(int)Math.floor(z+radius-EPS);
        long sweep=range(y-1,y+height);
        for(int v=north;v<=south;v++)for(int u=left;u<=right;u++) {
            Column c=column(u,v);
            if(closed(u,v) || (c.solid&sweep)!=0 || ladder(c,y,height))return false;
        }
        return true;
    }

    /** Adjacent routing edges dominate wagon search. A flat swept rectangle is
     * sufficient for a positive result only. At a corner, slope or ladder, fall back
     * to the exact substeps so that an unused outer corner cannot veto the path. */
    boolean clear(double x,int y,double z,double tx,double ty,double tz,double radius,int height) {
        if(!(y>LOW && y<HIGH-height && x>0 && x<width && z>0 && z<length
                && tx>0 && tx<width && tz>0 && tz<length && radius>0 && radius<=16 && height>0 && height<=16))
            return false;
        if(y==ty && Math.abs(tx-x)<=1 && Math.abs(tz-z)<=1) {
            int minX=(int)Math.floor(Math.min(x,tx)-radius+EPS),maxX=(int)Math.floor(Math.max(x,tx)+radius-EPS);
            int minZ=(int)Math.floor(Math.min(z,tz)-radius+EPS),maxZ=(int)Math.floor(Math.max(z,tz)+radius-EPS);
            boolean flat=true;
            for(int j=minZ;flat && j<=maxZ;j++)for(int i=minX;i<=maxX;i++) {
                if((floors(i,j,height,column(i,j))&bit(y))==0) {
                    flat=false;
                    break;
                }
            }
            if(flat)return true;
        }
        return fits(x,y,z,radius,height) && walk(x,y,z,tx,tz,radius,height)==ty;
    }

    /** Conservative swept boxes, not just endpoint tests. Corner contacts cannot clip a wall. */
    int walk(double x,int y,double z,double tx,double tz,double radius,int height) {
        if(!(y>LOW && y<HIGH-height && x>0 && x<width && z>0 && z<length
                && tx>0 && tx<width && tz>0 && tz<length && radius>0 && radius<=16 && height>0 && height<=16))return 0;
        double dx=tx-x,dz=tz-z;
        int count=Math.max(1,(int)Math.ceil(Math.max(Math.abs(dx),Math.abs(dz))*4));
        double px=x,pz=z;
        for(int i=1;i<=count;i++) {
            double nx=x+dx*i/count,nz=z+dz*i/count;
            y=span(px,pz,nx,nz,radius,height,y);
            if(y==0)return 0;
            px=nx;pz=nz;
        }
        return y;
    }

    boolean clear(double x,double z,double tx,double tz,double radius,int height) {
        int end=walk(x,floor((int)x,(int)z),z,tx,tz,radius,height);
        return end!=0 && end==floor((int)tx,(int)tz);
    }

    boolean sight(double x,double z,double tx,double tz) {
        int y=floor((int)x,(int)z),target=floor((int)tx,(int)tz);
        return y!=0 && target!=0 && hit(x,y+1.5,z,tx,target+1.5,tz)==null;
    }

    private boolean opaque(int x,int y,int z) {
        // A shell may be above the highest occupied voxel for most of its flight.
        // Never wrap a shift around the collision mask or treat open sky as a hit.
        if(y>=HIGH)return false;
        return y<LOW || (column(x,z).solid&bit(y))!=0;
    }

    /** Voxel traversal. A single tangent edge does not occlude the ray. A seam
     * between two walls does, even when the next diagonal cell is empty. */
    Navigation.Hit hit(double x,double y,double z,double tx,double ty,double tz) {
        if(!(x>=0 && x<width && z>=0 && z<length && tx>=0 && tx<width && tz>=0 && tz<length
                && y>=Relief.MIN_Y && y<Relief.MAX_Y_EXCLUSIVE
                && ty>=Relief.MIN_Y && ty<Relief.MAX_Y_EXCLUSIVE))return new Navigation.Hit(x,y,z,0);
        if(y>=HIGH && ty>=HIGH)return null;
        int u=(int)x,v=(int)Math.floor(y),w=(int)z;
        double dx=tx-x,dy=ty-y,dz=tz-z;
        int sx=(int)Math.signum(dx),sy=(int)Math.signum(dy),sz=(int)Math.signum(dz);
        double ax=dx==0?Double.POSITIVE_INFINITY:(u+(sx>0?1:0)-x)/dx;
        double ay=dy==0?Double.POSITIVE_INFINITY:(v+(sy>0?1:0)-y)/dy;
        double az=dz==0?Double.POSITIVE_INFINITY:(w+(sz>0?1:0)-z)/dz;
        if(opaque(u,v,w))return new Navigation.Hit(x,y,z,0);
        while(true) {
            double t=Math.min(ax,Math.min(ay,az));
            if(t>1-1e-10)return null;
            int faces=(ax==t?1:0)|(ay==t?2:0)|(az==t?4:0);
            if(Integer.bitCount(faces)>1 && (ax!=t || opaque(u+sx,v,w))
                    && (ay!=t || opaque(u,v+sy,w))
                    && (az!=t || opaque(u,v,w+sz)))
                return new Navigation.Hit(x+t*dx,y+t*dy,z+t*dz,t);
            if(ax==t){u+=sx;ax+=Math.abs(1/dx);}
            if(ay==t){v+=sy;ay+=Math.abs(1/dy);}
            if(az==t){w+=sz;az+=Math.abs(1/dz);}
            if(opaque(u,v,w))return new Navigation.Hit(x+t*dx,y+t*dy,z+t*dz,t);
        }
    }
}
