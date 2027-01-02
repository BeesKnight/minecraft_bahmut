package ru.lastbahmut.maps;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.List;
import java.util.Random;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;

import ru.lastbahmut.maps.debris.Debris;
import ru.lastbahmut.maps.BattleMap.Point;
import ru.lastbahmut.maps.BattleMap.Site;
import ru.lastbahmut.siege.FixedFort;

import static ru.lastbahmut.maps.MapPlan.Tile.*;

/** A sparse, deterministic list of cuboids. The cursor counts attempted writes, including unchanged blocks. */
public final class MapPlan {
    public enum Tile {
        AIR, BARRIER, STONE_BRICKS, CRACKED_STONE_BRICKS, MOSSY_STONE_BRICKS, ANDESITE, COBBLESTONE,
        COBBLED_DEEPSLATE, POLISHED_DEEPSLATE, DEEPSLATE_BRICKS, TUFF_BRICKS, POLISHED_TUFF, BASALT,
        BRICKS, MUD_BRICKS, RED_TERRACOTTA, TERRACOTTA, WHITE_TERRACOTTA, WHITE_CONCRETE, RED_CONCRETE,
        BLUE_CONCRETE, LIGHT_GRAY_CONCRETE, YELLOW_CONCRETE, RED_WOOL, WHITE_WOOL, BLUE_WOOL,
        STRIPPED_SPRUCE_LOG, SPRUCE_LOG, OAK_LOG, DARK_OAK_LOG, OAK_PLANKS, SPRUCE_PLANKS, DARK_OAK_PLANKS,
        SPRUCE_LEAVES, OAK_LEAVES, SPRUCE_FENCE, OAK_FENCE, IRON_BARS, IRON_BLOCK, HAY_BLOCK, GLASS,
        GRAVEL, DIRT, COARSE_DIRT, PODZOL, MUD, PACKED_MUD, CLAY, SAND, SNOW_BLOCK, PACKED_ICE, WATER,
        LANTERN, SEA_LANTERN, REDSTONE_LAMP, SOUL_LANTERN, SHROOMLIGHT, CHISELED_STONE_BRICKS,
        CRAFTING_TABLE, SMITHING_TABLE, ANVIL, FURNACE, COLD_CAULDRON, BOOKSHELF, BELL, CARTOGRAPHY_TABLE,
        LODESTONE, COAL_ORE, IRON_ORE, COAL_BLOCK, TARGET, BARREL, GREEN_WOOL, MOSS_BLOCK,
        RED_BANNER, WHITE_BANNER, BLUE_BANNER,
        BED_HEAD_EAST, BED_FOOT_EAST, BED_HEAD_WEST, BED_FOOT_WEST,
        BED_HEAD_SOUTH, BED_FOOT_SOUTH, BED_HEAD_NORTH, BED_FOOT_NORTH,
        STONE_SLAB, TUFF_SLAB, DEEPSLATE_SLAB, DEEPSLATE_TOP, BRICK_SLAB, MUD_SLAB,
        SPRUCE_SLAB, SPRUCE_TOP, DARK_OAK_SLAB, OAK_SLAB, CUT_SANDSTONE_SLAB,
        RED_SANDSTONE_SLAB, WEATHERED_COPPER, COPPER_GRATE,
        POLISHED_ANDESITE, SMOOTH_STONE, CHISELED_TUFF, CHISELED_DEEPSLATE,
        SPRUCE_BEAM_X, SPRUCE_BEAM_Z, STRIPPED_BEAM_X, STRIPPED_BEAM_Z,
        BARREL_X, BARREL_Z, BASALT_X, BASALT_Z, IRON_GRILLE_X, IRON_GRILLE_Z,
        WOOD_RAIL_X, WOOD_RAIL_Z, CHAIN_X, CHAIN_Z, CHAIN, HANGING_LIGHT, HANGING_SOUL,
        BROWN_WOOL, MOSS_CARPET, BROWN_CARPET, WHITE_CARPET, GREEN_CARPET,
        POLISHED_BLACKSTONE_SLAB, COMPOSTER, LECTERN, FLOWERS,
        SMOKER, BLAST_FURNACE, GRINDSTONE, LIT_CANDLES, COBWEB,
        LADDER_NORTH, LADDER_EAST, LADDER_SOUTH, LADDER_WEST,
        WOOD_STAIRS_NORTH, WOOD_STAIRS_EAST, WOOD_STAIRS_SOUTH, WOOD_STAIRS_WEST,
        STONE_STAIRS_NORTH, STONE_STAIRS_EAST, STONE_STAIRS_SOUTH, STONE_STAIRS_WEST,
        SLATE_STAIRS_NORTH, SLATE_STAIRS_EAST, SLATE_STAIRS_SOUTH, SLATE_STAIRS_WEST,
        RED_STAIRS_NORTH, RED_STAIRS_EAST, RED_STAIRS_SOUTH, RED_STAIRS_WEST,
        CORBEL_NORTH, CORBEL_EAST, CORBEL_SOUTH, CORBEL_WEST,
        SHUTTER_NORTH, SHUTTER_EAST, SHUTTER_SOUTH, SHUTTER_WEST;

        /** Directional variants above follow the clockwise horizontal block-state order. */
        private static final Tile[] ALL = values();
        Tile rotated(int turns) {
            int n = ordinal();
            if (n >= LADDER_NORTH.ordinal()) {
                int r = (n - LADDER_NORTH.ordinal()) & 3;
                return ALL[n - r + ((r + turns) & 3)];
            }
            if ((turns & 1) != 0 && n >= SPRUCE_BEAM_X.ordinal() && n <= WOOD_RAIL_Z.ordinal())
                return ALL[n + (((n - SPRUCE_BEAM_X.ordinal()) & 1) == 0 ? 1 : -1)];
            return this;
        }
    }

    /** Inclusive start, extents in blocks. Cuboids never span more than one chunk. */
    public record Fill(Tile tile, int x, int y, int z, int dx, int dy, int dz) {
        public int volume() { return dx * dy * dz; }
    }

    private record Rect(int x1,int z1,int x2,int z2) {
        boolean near(int x, int z, int padding) {
            return x >= x1-padding && x <= x2+padding && z >= z1-padding && z <= z2+padding;
        }
    }

    private final BattleMap map;
    private final TreeMap<Integer,List<Fill>> chunks = new TreeMap<>();
    private final BitSet reserved = new BitSet();
    private final BitSet roads = new BitSet();
    private List<Debris> debris=List.of();
    private final Random random;
    private int total;
    private List<Fill> program;

    // At most one weak slot for each bundled profile. An integrated server and its
    // client may load separate BattleMap instances, including concurrent first use.
    private static final Map<String,Slot> CACHE=new ConcurrentHashMap<>();
    private static final class Slot {
        private WeakReference<MapPlan> ref=new WeakReference<>(null);
        synchronized MapPlan get(BattleMap map) {
            MapPlan plan=ref.get();
            if(plan==null || !plan.matches(map)) {
                plan=new MapPlan(map);
                plan.chunks.replaceAll((key,values)->List.copyOf(values));
                plan.program=plan.fills();
                ref=new WeakReference<>(plan);
            }
            return plan;
        }
    }

    public static MapPlan forMap(BattleMap map) {
        return CACHE.computeIfAbsent(map.id(),key->new Slot()).get(map);
    }

    private boolean matches(BattleMap other) {
        return map==other || (map.id().equals(other.id()) && map.version()==other.version()
                && map.seed()==other.seed() && map.width()==other.width() && map.length()==other.length()
                && map.rules().equals(other.rules()) && map.terrain().equals(other.terrain())
                && map.sites().equals(other.sites()) && map.routes().equals(other.routes()));
    }

    public MapPlan(BattleMap map) {
        this.map = map;
        this.random = new Random(map.seed());
        WinterTerrain winter = winter() ? new WinterTerrain(this,map) : null;
        if(map.sectors()>0) ground();
        if (winter != null) winter.ground();
        for(var entry:map.points().entrySet())if(map.landmark(entry.getKey())) {
            var p=entry.getValue();
            reserve(p.x(),p.z(),4);
        }
        outline();
        river();
        roads();
        crossing();
        for (Site site : map.sites()) {
            Point p = site.at();
            reserve(p.x(),p.z(),site.radius());
            new Structures(this,site).build();
        }
        debris=List.copyOf(Debris.generate(map,this::free,this::tileAt));
        for(var d:debris) {
            reserve(d.at().x(),d.at().z(),4);
            for(var c:d.scars())set(c.tile(),c.x(),c.y(),c.z());
            for(var c:d.blocks())set(c.tile(),c.x(),c.y(),c.z());
        }
        if (winter != null) winter.populate();
        else scenery();
        validate();
    }

    boolean winter() { return map.id().equals("long"); }
    int galleryZ(boolean human) {
        return map.point(human?"fort":"citadel").z()+(human?-31:31);
    }

    private MapPlan(BattleMap map, boolean intact) {
        this.map = map;
        this.random = new Random(map.seed());
        deck(intact);
    }

    private MapPlan(BattleMap map, Site site, boolean gunRemoved) {
        this.map = map;
        this.random = new Random(map.seed());
        new Structures(this,site).build(gunRemoved);
    }

    /** Last write wins, including overlaps between the wheels, axle and barrel. */
    private static Map<Point,Tile> template(BattleMap map, Site site, boolean gunRemoved) {
        Map<Point,Tile> cells=new LinkedHashMap<>();
        for(Fill f:new MapPlan(map,site,gunRemoved).fills())
            for(int z=f.z;z<f.z+f.dz;z++)for(int x=f.x;x<f.x+f.dx;x++)
                for(int y=Math.max(64,f.y);y<f.y+f.dy;y++) {
                    Point point=new Point(x,y,z);
                    if(f.tile==AIR)cells.remove(point);
                    else cells.put(point,f.tile);
                }
        return cells;
    }

    public record GunChange(int x,int y,int z,Tile before,Tile after) {}

    /** Only replace the movable part of the west gun. Retain the surrounding emplacement. */
    public static List<GunChange> yardGunChanges(BattleMap map) {
        if(!map.id().equals("long"))return List.of();
        Site site=map.sites().stream().filter(s->s.id().equals("gunWest") && s.kind().equals("battery"))
                .findFirst().orElseThrow();
        var before=template(map,site,false);
        var after=template(map,site,true);
        after.keySet().forEach(p->before.putIfAbsent(p,AIR));
        var changes=new ArrayList<GunChange>();
        before.forEach((p,tile)->{
            var next=after.getOrDefault(p,AIR);
            if(tile!=next)changes.add(new GunChange(p.x(),p.y(),p.z(),tile,next));
        });
        return List.copyOf(changes);
    }

    /** Saved progress per chunk, independent of the shared immutable map template. */
    public static final class YardProjection {
        private record Chunk(int x,int z) {}
        private final java.util.Set<Chunk> done=new java.util.HashSet<>();
        private transient Map<Chunk,List<GunChange>> groups;

        private Map<Chunk,List<GunChange>> changes(BattleMap map) {
            if(groups==null) {
                groups=new LinkedHashMap<>();
                for(var cell:yardGunChanges(map))
                    groups.computeIfAbsent(new Chunk(cell.x>>4,cell.z>>4),p->new ArrayList<>()).add(cell);
            }
            return groups;
        }

        public void validate(BattleMap map,boolean removed) {
            if(done==null || removed && !map.id().equals("long") ||
                    !done.isEmpty() && (!removed || !changes(map).keySet().containsAll(done)))
                throw new IllegalArgumentException("Повреждено состояние западной батареи");
        }

        /** A failed write is retried in that chunk only. Never fetch the unloaded half of a gun. */
        public boolean project(BattleMap map,java.util.function.BiPredicate<Integer,Integer> loaded,
                               java.util.function.Predicate<GunChange> apply) {
            var chunks=changes(map);
            if(done.size()==chunks.size())return true;
            for(var group:chunks.entrySet()) {
                var chunk=group.getKey();
                if(done.contains(chunk) || !loaded.test(chunk.x,chunk.z))continue;
                if(group.getValue().stream().allMatch(apply))done.add(chunk);
            }
            return done.size()==chunks.size();
        }
    }

    public record Change(int x,int y,int z,Tile tile) {}

    /** Rebuild from the actual template, not an approximation of its walls. A hit never
     * touches the surrounding terrain or the empty central passage. */
    public static List<Change> bunkerChanges(BattleMap map, String id, int before, int after) {
        Site site = map.sites().stream().filter(s -> s.id().equals(id) && s.kind().equals("bunker"))
                .findFirst().orElseThrow();
        var original=template(map,site,false);
        Map<Point,Tile> previous = damaged(map,site,original,before);
        Map<Point,Tile> next = damaged(map,site,original,after);
        var changes = new ArrayList<Change>();
        next.forEach((point,tile) -> {
            if (previous.get(point) != tile) changes.add(new Change(point.x(),point.y(),point.z(),tile));
        });
        return changes;
    }

    private static Map<Point,Tile> damaged(BattleMap map, Site site, Map<Point,Tile> original, int hp) {
        var result = new LinkedHashMap<>(original);
        for (var c : FixedFort.changes(map,site.id(),FixedFort.MAX,hp)) {
            var pos = new Point(c.x(),c.y(),c.z());
            if (!original.containsKey(pos)) continue;
            result.put(pos,switch (c.tile()) {
                case AIR -> AIR;
                case CRACKED -> CRACKED_STONE_BRICKS;
                case RUBBLE -> DEEPSLATE_SLAB;
                default -> original.get(pos);
            });
        }
        int orient = site.rotation()==2 ? -1 : 1;
        result.replaceAll((point,tile) -> {
            int side = (point.x()-site.at().x()) * orient;
            int front = (point.z()-site.at().z()) * orient;
            if (hp == 0 && point.y()>site.at().y()) return AIR;
            if (hp <= 500 && side>0 && point.y()>=site.at().y()+3) return AIR;
            if (hp <= 250 && side>=2 && side<=4 && front>=5) return AIR;
            return tile;
        });
        return result;
    }

    public static List<Fill> bridge(BattleMap map, boolean intact) {
        return new MapPlan(map, intact).fills();
    }

    public List<Fill> fills() {
        return program!=null?program:chunks.values().stream().flatMap(List::stream).toList();
    }
    /** Chunk coordinates, not block coordinates. Returned lists preserve the write order. */
    public List<Fill> chunk(int cx,int cz) {
        if(cx<0 || cz<0 || cx>((map.width()-1)>>4) || cz>((map.length()-1)>>4)) return List.of();
        var contents=chunks.get(cz*1024+cx);
        return contents==null?List.of():List.copyOf(contents);
    }
    public int total() { return total; }
    public List<Debris> debris() { return debris; }
    public int feet(int x,int z) { return map.feet(x,z); }

    /** Static carriageway under the decorative wheel ruts. Damage and completed works
     * are separate, per-campaign changes. */
    public boolean road(int x,int z) {
        return x>=0 && x<map.width() && z>=0 && z<map.length() && roads.get(z*map.width()+x);
    }

    boolean level(int x,int z,int r) {
        if(x-r<0 || z-r<0 || x+r>=map.width() || z+r>=map.length())return false;
        for(int j=z-r;j<=z+r;j++)for(int i=x-r;i<=x+r;i++)if(feet(i,j)!=64)return false;
        return true;
    }

    /** Coalesce adjacent runs into rectangles before chunk clipping. The flat arena
     * already contains soil up to Y=63, so only cuts, fills and snow require writes. */
    private void ground() {
        int w=map.width(),h=map.length();
        var used=new BitSet(w*h);
        int river=map.point("bridge").z(),r=map.riverRadius();
        if(winter()) {
            // The channel is cleared by river(). Keep both edge foundations intact.
            box(SNOW_BLOCK,0,63,0,w-1,63,river-r-1);
            box(SNOW_BLOCK,0,63,river+r+1,w-1,63,h-1);
            for(int x:new int[]{0,w-1})box(SNOW_BLOCK,x,63,river-r,x,63,river+r);
        }
        for(int z=1;z<h-1;z++) {
            if(Math.abs(z-river)<=r)continue;
            for(int x=1;x<w-1;x++) {
                int y=feet(x,z);
                if(y==64 || used.get(z*w+x))continue;
                boolean frozen=y<64 && map.frozenBed(x,z);
                int right=x,bottom=z;
                while(right+1<w-1 && !used.get(z*w+right+1) && feet(right+1,z)==y
                        && (y>=64 || map.frozenBed(right+1,z)==frozen))right++;
                next:while(bottom+1<h-1 && Math.abs(bottom+1-river)>r) {
                    for(int i=x;i<=right;i++)if(used.get((bottom+1)*w+i) || feet(i,bottom+1)!=y
                            || y<64 && map.frozenBed(i,bottom+1)!=frozen)break next;
                    bottom++;
                    used.set(bottom*w+x,bottom*w+right+1);
                }
                if(y<64) {
                    box(AIR,x,y,z,right,63,bottom);
                    box(frozen?PACKED_ICE:winter()?SNOW_BLOCK:DIRT,x,y-1,z,right,y-1,bottom);
                } else {
                    // A single snow cap exposes rock at the vertical quarry benches.
                    if(y>=70)box(y>=76?COBBLED_DEEPSLATE:ANDESITE,x,64,z,right,y-2,bottom);
                    box(winter()?SNOW_BLOCK:DIRT,x,y>=70?y-1:64,z,right,y-1,bottom);
                }
                x=right;
            }
        }
    }

    /** A surface material follows the support instead of floating above a cut. */
    void cover(Tile tile,int x1,int z1,int x2,int z2) {
        if(program!=null)throw new IllegalStateException("Shared map plan is immutable");
        if(tile==PACKED_MUD)for(int z=z1;z<=z2;z++)roads.set(z*map.width()+x1,z*map.width()+x2+1);
        int y=feet(x1,z1)-1;
        for(int z=z1;z<=z2;z++)for(int x=x1;x<=x2;x++)if(feet(x,z)!=y+1) {
            for(int row=z1;row<=z2;row++)for(int col=x1;col<=x2;) {
                int start=col,top=feet(col,row)-1;
                while(++col<=x2 && feet(col,row)==top+1) {}
                box(tile,start,top,row,col-1,top,row);
            }
            return;
        }
        box(tile,x1,y,z1,x2,y,z2);
    }

    void set(Tile tile, int x,int y,int z) { box(tile,x,y,z,x,y,z); }

    void box(Tile tile, int x1,int y1,int z1,int x2,int y2,int z2) {
        if(program!=null) throw new IllegalStateException("Shared map plan is immutable");
        if (x1<0 || z1<0 || x2>=map.width() || z2>=map.length() || x1>x2 || y1>y2 || z1>z2)
            throw new IllegalArgumentException("Invalid volume for " + tile + " at " + new Point(x1,y1,z1));
        for (int z=z1; z<=z2; z=(z|15)+1) {
            for (int x=x1; x<=x2; x=(x|15)+1) {
                Fill f = new Fill(tile,x,y1,z,Math.min(x|15,x2)-x+1,y2-y1+1,Math.min(z|15,z2)-z+1);
                int chunk = (z>>4)*1024+(x>>4);
                var writes=chunks.computeIfAbsent(chunk,key -> new ArrayList<>());
                // Successive contour slices often have the same footprint once clipped
                // to a chunk. Y is the outer loop in MapBuilder, so this is also safe
                // when resuming halfway through a slice from a saved write cursor.
                if (winter() && tile==SNOW_BLOCK && y1>=64 && !writes.isEmpty()) {
                    Fill previous=writes.getLast();
                    if (previous.tile==tile && previous.x==x && previous.z==z &&
                            previous.dx==f.dx && previous.dz==f.dz && previous.y+previous.dy==y1) {
                        writes.set(writes.size()-1,new Fill(tile,x,previous.y,z,f.dx,previous.dy+f.dy,f.dz));
                        total+=f.volume();
                        continue;
                    }
                }
                writes.add(f);
                total += f.volume();
            }
        }
    }

    void reserve(int x,int z,int r) { reserveRoute(x-r,z-r,x+r,z+r); }

    // A row bitmap keeps thousands of grove and track exclusions cheap to query.
    void reserveRoute(int x1,int z1,int x2,int z2) {
        if(program!=null) throw new IllegalStateException("Shared map plan is immutable");
        int w=map.width();
        int left=Math.max(x1,0),right=Math.min(x2+1,w);
        for(int z=Math.max(z1,0);z<=Math.min(z2,map.length()-1);z++)
            reserved.set(z*w+left,z*w+right);
    }

    private void outline() {
        int maxX=map.width()-1,maxZ=map.length()-1;
        int ceiling=winter()?84:70; // Also contain players standing on the flanking ridges.
        for (int x : new int[]{0,maxX}) {
            box(COBBLED_DEEPSLATE,x,64,0,x,64,maxZ);
            box(BARRIER,x,65,0,x,ceiling,maxZ);
            for (int z=0;z<maxZ;z+=8) box(DARK_OAK_LOG,x,64,z,x,66,z);
        }
        for (int z : new int[]{0,maxZ}) {
            box(COBBLED_DEEPSLATE,1,64,z,maxX-1,64,z);
            box(BARRIER,1,65,z,maxX-1,ceiling,z);
            for (int x=8;x<maxX;x+=8) box(DARK_OAK_LOG,x,64,z,x,66,z);
        }
    }

    private void river() {
        int z=map.point("bridge").z(),r=map.riverRadius();
        reserveRoute(0,z-r-3,map.width(),z+r+3);
        box(AIR,1,63,z-r,map.width()-2,63,z+r);
        box(map.terrain().ice()?PACKED_ICE:WATER,1,62,z-r,map.width()-2,62,z+r);
        for (int x=1;x<map.width()-1;x++) {
            for (int sign : new int[]{-1,1}) {
                int bank=z+sign*(r+1);
                Tile soil = map.terrain().ice() ? SNOW_BLOCK : random.nextBoolean()?CLAY:GRAVEL;
                int drift = random.nextInt(4);
                box(soil,x,63,Math.min(bank,bank+sign*drift),x,63,Math.max(bank,bank+sign*drift));
            }
        }
    }

    private void roads() {
        int r=map.rules().roadRadius();
        var primary = map.route("main");
        road(primary.getFirst(),primary.getLast(),r);
        road(map.point("yard"), map.point("westA"),r);
        road(map.point("westA"),map.point("westB"),r);
        road(map.point("westB"),map.point("ward"),r);
        if (map.sectors()>0) {
            int west=map.point("westA").x(),east=map.width()-west;
            int depth=Grid.depth(map.length());
            for (int n=0;n<map.sectors();n++) {
                int z=n*depth+depth/2;
                road(new Point(west-2,64,z),new Point(east+2,64,z),2);
            }
            for (int x : new int[]{west,east}) {
                int z=map.point("bridge").z();
                road(new Point(x,64,depth/2),new Point(x,64,z-18),2);
                road(new Point(x,64,z+18),new Point(x,64,map.length()-depth/2),2);
            }
        } else {
            for (String id : List.of("yard","ward")) {
                Point p=map.point(id);
                box(ANDESITE,p.x()-8,63,p.z()-6,p.x()+8,63,p.z()+6);
                for (int s : new int[]{-1,1}) {
                    box(YELLOW_CONCRETE,p.x()+s*5,63,p.z()-5,p.x()+s*5,63,p.z()+5);
                    box(WHITE_CONCRETE,p.x()+s*2,63,p.z()-2,p.x()+s*2,63,p.z()+2);
                    post(p.x()+s*7,p.z()+6);
                }
            }
        }
    }

    private void road(Point a,Point b,int r) {
        int x1=Math.min(a.x(),b.x())-r,x2=Math.max(a.x(),b.x())+r;
        int z1=Math.min(a.z(),b.z())-r,z2=Math.max(a.z(),b.z())+r;
        reserveRoute(x1,z1,x2,z2);
        // A stone foundation keeps the gravel carriageway stable on a river crossing.
        if (z1<=map.point("bridge").z() && z2>=map.point("bridge").z() && a.x()!=map.point("bridge").x())
            box(COBBLESTONE,x1,62,map.point("bridge").z()-map.riverRadius(),x2,62,map.point("bridge").z()+map.riverRadius());
        cover(PACKED_MUD,x1,z1,x2,z2);
        for (int sign : new int[]{-1,1}) {
            if (a.x()==b.x()) {
                int x=a.x()+sign*(r-1);
                box(COARSE_DIRT,x,63,z1,x,63,z2);
            } else {
                int z=a.z()+sign*(r-1);
                box(COARSE_DIRT,x1,63,z,x2,63,z);
            }
        }
        for (int i=0;i<a.distance(b)/2;i++)
            set(random.nextBoolean()?MUD:ANDESITE,random.nextInt(x1,x2+1),63,random.nextInt(z1,z2+1));
    }

    private void post(int x, int z) {
        box(STRIPPED_SPRUCE_LOG,x,64,z,x,66,z);
        set(LANTERN,x,67,z);
    }

    private void crossing() {
        Point p=map.point("bridge");
        int x=p.x(),z=p.z(),r=map.bridgeRadius(),d=map.riverRadius()+2;
        for (int s : new int[]{-1,1}) {
            int az=z+s*(r+1),bz=z+s*d;
            box(SPRUCE_PLANKS,x-r,63,Math.min(az,bz),x+r,63,Math.max(az,bz));
            for (int sign : new int[]{-1,1}) {
                int edge=x+r*sign;
                box(STONE_BRICKS,edge,64,Math.min(az,bz),edge,64,Math.max(az,bz));
                box(POLISHED_DEEPSLATE,edge,61,az,edge,65,az);
                box(SPRUCE_LOG,edge,66,az,edge,68,az);
                set(POLISHED_DEEPSLATE,edge,69,az);
                set(LANTERN,edge,70,az);
                box(TUFF_BRICKS,edge,61,bz,edge,65,bz);
                box(SPRUCE_LOG,edge,66,bz,edge,69,bz);
                set(CHISELED_DEEPSLATE,edge,65,bz);
                set(LANTERN,edge,70,bz);
                int outside=edge+sign;
                box(POLISHED_TUFF,outside,61,bz,outside,64,bz);
                set(STONE_SLAB,outside,65,bz);
                box(IRON_GRILLE_Z,edge,65,Math.min(az,bz)+1,edge,65,Math.max(az,bz)-1);
                box(SPRUCE_BEAM_Z,edge,68,Math.min(az,bz),edge,68,Math.max(az,bz));
                for(int i=1;i<Math.abs(az-bz);i+=2)
                    box(CHAIN,edge,66,az+s*i,edge,67,az+s*i);
                set(STRIPPED_BEAM_Z,edge,64,az+s*3);
                box(MUD_BRICKS,Math.min(edge,outside),63,bz+s,Math.max(edge,outside),63,bz+s);
                set(sign>0?STONE_STAIRS_WEST:STONE_STAIRS_EAST,outside,64,bz+s);
            }
            // Clearance below the truss is five blocks, including the two wagon lanes.
            box(STRIPPED_BEAM_X,x-r,69,bz,x+r,69,bz);
            box(SPRUCE_SLAB,x-r+1,70,bz,x+r-1,70,bz);
            set(CORBEL_WEST,x-r+1,68,bz);
            set(CORBEL_EAST,x+r-1,68,bz);
            set(HANGING_LIGHT,x,68,bz);
            box(STRIPPED_BEAM_X,x-r,63,bz,x+r,63,bz);
            box(STRIPPED_BEAM_X,x-r,63,az,x+r,63,az);
        }
        deck(true);
    }

    private void deck(boolean intact) {
        Point p=map.point("bridge");
        int x=p.x(),z=p.z(),r=map.bridgeRadius();
        box(intact?SPRUCE_PLANKS:AIR,x-r,63,z-r,x+r,63,z+r);
        for (int sign : new int[]{-1,1}) {
            int edge=x+r*sign;
            box(intact?DARK_OAK_PLANKS:AIR,edge,64,z-r,edge,64,z+r);
            box(intact?IRON_GRILLE_Z:AIR,edge,65,z-r,edge,65,z+r);
            for(int i : new int[]{-3,0,3}) {
                set(intact?CHISELED_TUFF:AIR,edge,65,z+i);
                set(intact?LANTERN:AIR,edge,66,z+i);
            }
        }
    }

    boolean free(int x,int z,int r) {
        if (x<=r || z<=r || x+r>=map.width()-1 || z+r>=map.length()-1) return false;
        int w=map.width();
        for (int row=z-r;row<=z+r;row++) {
            int i=reserved.nextSetBit(row*w+x-r);
            if(i>=0 && i<=row*w+x+r) return false;
        }
        return true;
    }

    private void scenery() {
        // Reserve footprints before decoration to preserve every exit, even with a new seed.
        for(int i=0;i<map.terrain().fieldCount();i++) {
            int x=random.nextInt(map.width()),z=random.nextInt(map.length());
            if (!free(x,z,12) || !level(x,z,12)) continue;
            reserve(x,z,12);
            for (int lane=-10;lane<=10;lane+=2) {
                int dz=random.nextInt(6);
                box(random.nextBoolean()?PODZOL:COARSE_DIRT,x-9,63,z+lane,x+11-dz,63,z+lane);
                if (lane%4==0) set(HAY_BLOCK,x-10,64,z+lane);
            }
        }
        for(int i=0;i<map.terrain().trees();i++) {
            int x=random.nextInt(map.width()),z=random.nextInt(map.length());
            if (!free(x,z,4) || !level(x,z,4)) continue;
            reserve(x,z,2);
            int h = random.nextInt(4,9);
            boolean burned = map.sectors()>0 && z>380 && z<600;
            if (!burned) {
                int r=1+random.nextInt(2);
                box(SPRUCE_LEAVES,x-r,61+h,z-r,x+r,62+h,z+r);
                box(SPRUCE_LEAVES,x-1,63+h,z-1,x+1,64+h,z+1);
                set(SPRUCE_LEAVES,x,65+h,z);
            }
            box(burned?BASALT:SPRUCE_LOG,x,64,z,x,63+h,z);
            if (burned) box(COARSE_DIRT,x-2,63,z-1,x+2,63,z+1);
        }
    }

    public Tile tileAt(int x,int y,int z) {
        var list=chunks.get((z>>4)*1024+(x>>4));
        if (list!=null) for(int i=list.size()-1;i>=0;i--) {
            Fill f=list.get(i);
            if (x>=f.x && y>=f.y && z>=f.z && x<f.x+f.dx && y<f.y+f.dy && z<f.z+f.dz) return f.tile;
        }
        return y<64 ? DIRT : AIR;
    }

    private void validate() {
        for (String id : map.routes().keySet()) {
            List<Point> path=map.route(id);
            for(int i=1;i<path.size();i++) {
                Point a=path.get(i-1),b=path.get(i);
                for (Site site : map.sites()) if (site.kind().equals("farm")) {
                    Rect field = new Rect(Math.min(a.x(),b.x()),Math.min(a.z(),b.z()),
                            Math.max(a.x(),b.x()),Math.max(a.z(),b.z()));
                    if (field.near(site.at().x(),site.at().z(),12))
                        throw BattleMap.error(site.id(),site.at(),"field crosses a transport corridor");
                }
                int dx=Integer.signum(b.x()-a.x()),dz=Integer.signum(b.z()-a.z());
                for(int s=0;s<=Math.max(Math.abs(a.x()-b.x()),Math.abs(a.z()-b.z()));s++) for (int lane=-2;lane<=2;lane++) {
                    int x=a.x()+s*dx+lane*dz,z=a.z()+s*dz-lane*dx;
                    int y=feet(x,z);
                    if (tileAt(x,y-1,z)==AIR || tileAt(x,y,z)!=AIR || tileAt(x,y+1,z)!=AIR || tileAt(x,y+2,z)!=AIR)
                        throw new IllegalArgumentException("routes.json: blocked " + id + " at " + new Point(x,y,z));
                }
            }
        }
        for(Site site:map.sites()) {
            Point p=site.at();
            Tile expected=switch(site.kind()){
                case "flag" -> WHITE_BANNER;
                case "human","mob" -> LODESTONE;
                case "spawn","loading","unloading","junction","pad","bunker","hospital" -> AIR;
                default -> null;
            };
            if(expected!=null && (tileAt(p.x(),p.y(),p.z())!=expected || tileAt(p.x(),p.y()+1,p.z())!=AIR))
                throw BattleMap.error(site.id(),p,"obstructed position");
        }
    }
}
