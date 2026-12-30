package ru.lastbahmut.maps;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.TreeMap;

import ru.lastbahmut.maps.BattleMap.Point;
import ru.lastbahmut.maps.BattleMap.Site;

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
        BED_HEAD_SOUTH, BED_FOOT_SOUTH, BED_HEAD_NORTH, BED_FOOT_NORTH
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
    private final List<Rect> reserved = new ArrayList<>();
    private final Random random;
    private int total;

    public MapPlan(BattleMap map) {
        this.map = map;
        this.random = new Random(map.seed());
        outline();
        river();
        roads();
        crossing();
        for (Site site : map.sites()) {
            Point p = site.at();
            reserve(p.x(),p.z(),switch (site.kind()) {
                case "fort" -> 45;
                case "mill","hospital","farm","quarry" -> 18;
                case "flag","mob","human","pad","junction" -> 4;
                default -> 12;
            });
            new Structures(this,site).build();
        }
        scenery();
        validate();
    }

    private MapPlan(BattleMap map, boolean intact) {
        this.map = map;
        this.random = new Random(map.seed());
        deck(intact);
    }

    public static List<Fill> bridge(BattleMap map, boolean intact) {
        return new MapPlan(map, intact).fills();
    }

    public List<Fill> fills() { return chunks.values().stream().flatMap(List::stream).toList(); }
    public int total() { return total; }

    void set(Tile tile, int x,int y,int z) { box(tile,x,y,z,x,y,z); }

    void box(Tile tile, int x1,int y1,int z1,int x2,int y2,int z2) {
        if (x1<0 || z1<0 || x2>=map.width() || z2>=map.length() || x1>x2 || y1>y2 || z1>z2)
            throw new IllegalArgumentException("Invalid volume for " + tile + " at " + new Point(x1,y1,z1));
        for (int z=z1; z<=z2; z=(z|15)+1) {
            for (int x=x1; x<=x2; x=(x|15)+1) {
                Fill f = new Fill(tile,x,y1,z,Math.min(x|15,x2)-x+1,y2-y1+1,Math.min(z|15,z2)-z+1);
                int chunk = (z>>4)*1024+(x>>4);
                chunks.computeIfAbsent(chunk,key -> new ArrayList<>()).add(f);
                total += f.volume();
            }
        }
    }

    private void reserve(int x,int z,int r) { reserved.add(new Rect(x-r,z-r,x+r,z+r)); }

    private void outline() {
        int maxX=map.width()-1,maxZ=map.length()-1;
        for (int x : new int[]{0,maxX}) {
            box(COBBLED_DEEPSLATE,x,64,0,x,64,maxZ);
            box(BARRIER,x,65,0,x,70,maxZ);
            for (int z=0;z<maxZ;z+=8) box(DARK_OAK_LOG,x,64,z,x,66,z);
        }
        for (int z : new int[]{0,maxZ}) {
            box(COBBLED_DEEPSLATE,1,64,z,maxX-1,64,z);
            box(BARRIER,1,65,z,maxX-1,70,z);
            for (int x=8;x<maxX;x+=8) box(DARK_OAK_LOG,x,64,z,x,66,z);
        }
    }

    private void river() {
        int z=map.point("bridge").z(),r=map.riverRadius();
        reserved.add(new Rect(0,z-r-3,map.width(),z+r+3));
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
            for (int n=0;n<map.sectors();n++) {
                int z=n*200+100;
                road(new Point(68,64,z),new Point(432,64,z),2);
            }
            for (int x : new int[]{70,430}) {
                int z=map.point("bridge").z();
                road(new Point(x,64,100),new Point(x,64,z-18),2);
                road(new Point(x,64,z+18),new Point(x,64,map.length()-100),2);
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
        reserved.add(new Rect(x1,z1,x2,z2));
        // A stone foundation keeps the gravel carriageway stable on a river crossing.
        if (z1<=map.point("bridge").z() && z2>=map.point("bridge").z() && a.x()!=map.point("bridge").x())
            box(COBBLESTONE,x1,62,map.point("bridge").z()-map.riverRadius(),x2,62,map.point("bridge").z()+map.riverRadius());
        box(PACKED_MUD,x1,63,z1,x2,63,z2);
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
                set(LANTERN,edge,66,az);
                post(edge,bz);
            }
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
        }
    }

    private boolean free(int x,int z,int r) {
        if (x<=r || z<=r || x+r>=map.width()-1 || z+r>=map.length()-1) return false;
        for (Rect rect : reserved) if (rect.near(x,z,r)) return false;
        return true;
    }

    private void scenery() {
        // Reserve footprints before decoration to preserve every exit, even with a new seed.
        for(int i=0;i<map.terrain().fieldCount();i++) {
            int x=random.nextInt(map.width()),z=random.nextInt(map.length());
            if (!free(x,z,12)) continue;
            reserve(x,z,12);
            for (int lane=-10;lane<=10;lane+=2) {
                int dz=random.nextInt(6);
                box(random.nextBoolean()?PODZOL:COARSE_DIRT,x-9,63,z+lane,x+11-dz,63,z+lane);
                if (lane%4==0) set(HAY_BLOCK,x-10,64,z+lane);
            }
        }
        for(int i=0;i<map.terrain().trees();i++) {
            int x=random.nextInt(map.width()),z=random.nextInt(map.length());
            if (!free(x,z,4)) continue;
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

    private Tile tileAt(int x,int y,int z) {
        var list=chunks.get((z>>4)*1024+(x>>4));
        if (list!=null) for(int i=list.size()-1;i>=0;i--) {
            Fill f=list.get(i);
            if (x>=f.x && y>=f.y && z>=f.z && x<f.x+f.dx && y<f.y+f.dy && z<f.z+f.dz) return f.tile;
        }
        return y<64 ? DIRT : AIR;
    }

    private void validate() {
        for (String id : List.of("main","detour")) {
            List<Point> path=map.route(id);
            for(int i=1;i<path.size();i++) {
                Point a=path.get(i-1),b=path.get(i);
                int dx=Integer.signum(b.x()-a.x()),dz=Integer.signum(b.z()-a.z());
                for(int s=0;s<=a.distance(b);s++) for (int lane=-2;lane<=2;lane++) {
                    int x=a.x()+s*dx+lane*dz,z=a.z()+s*dz+lane*dx;
                    if (tileAt(x,63,z)==AIR || tileAt(x,64,z)!=AIR || tileAt(x,65,z)!=AIR || tileAt(x,66,z)!=AIR)
                        throw new IllegalArgumentException("routes.json: blocked " + id + " at " + new Point(x,64,z));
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
            if(expected!=null && (tileAt(p.x(),64,p.z())!=expected || tileAt(p.x(),65,p.z())!=AIR))
                throw BattleMap.error(site.id(),p,"obstructed position");
        }
    }
}
