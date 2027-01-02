package ru.lastbahmut.maps;

import com.google.gson.Gson;
import com.google.gson.JsonParseException;
import ru.lastbahmut.maps.relief.Relief;

import java.io.IOException;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;

/** Versioned, immutable map data. Coordinates are absolute and refer to feet, never the block under them. */
public final class BattleMap {
    public record Point(int x, int y, int z) {
        public int distance(Point p) { return Math.abs(x - p.x) + Math.abs(z - p.z); }
        public Point offset(int dx, int dy, int dz) { return new Point(x + dx, y + dy, z + dz); }
    }

    record Site(String id, String kind, Point at, int rotation) {
        int radius() {
            return switch(kind) {
                case "fort" -> 45;
                case "mill","hospital","farm","quarry" -> 18;
                case "bunker" -> 20;
                case "flag","mob","human","pad","junction" -> 5;
                default -> 12;
            };
        }
    }
    record Landmark(String id,int x,int z) {}
    record Terrain(int fieldCount, int trees, int riverRadius, boolean ice,
                   List<Relief.Form> forms, List<Relief.Pad> terraces, List<Landmark> landmarks) {
        Terrain {
            forms=forms==null?List.of():List.copyOf(forms);
            terraces=terraces==null?List.of():List.copyOf(terraces);
            landmarks=landmarks==null?List.of():List.copyOf(landmarks);
        }
    }
    record Rules(int sectors, int roadRadius, int bridgeRadius) {}
    private record Manifest(int schema, String id, int version, String kind, long seed, int[] sizeXZ, int[] origin) {}
    private record Node(String id, String kind, int[] at, int rotation) {}
    private record Route(String id, List<String> via, String gate) {}

    private static final Gson JSON = new Gson();
    private final String id;
    private final Manifest manifest;
    private final Terrain terrain;
    private final Rules rules;
    private final Relief relief;
    private final Point bridge;
    private final int fordX;
    private final Set<String> landmarks;
    private final List<Site> sites;
    private final Map<String, Point> points;
    private final Map<String, List<Point>> routes;
    private final List<Point> flags;
    private final List<Point> human;
    private final List<Point> mobs;

    // Only the four immutable bundled profiles are cached, never test seeds or parsed overrides.
    private static final Map<String,BattleMap> BUNDLED=new ConcurrentHashMap<>();
    public static BattleMap load(String id) { return BUNDLED.computeIfAbsent(id,key->bundled(key,null)); }

    /** Reproduce another deterministic layout without editing a save or the bundled map. */
    public static BattleMap load(String id,long seed) { return bundled(id,seed); }

    private static BattleMap bundled(String id,Long seed) {
        return parse(id, file -> {
            String path = "/data/lastbahmut/maps/" + id + "/" + file;
            var stream = BattleMap.class.getResourceAsStream(path);
            if (stream == null) throw new IllegalArgumentException("Missing map file " + path);
            return new InputStreamReader(stream, StandardCharsets.UTF_8);
        },seed);
    }

    static BattleMap parse(String id, Function<String, Reader> source) { return parse(id,source,null); }

    private static BattleMap parse(String id, Function<String,Reader> source,Long seed) {
        if (!Set.of("mill", "blitz", "normal", "long").contains(id))
            throw new IllegalArgumentException("Unknown map " + id);
        var m=read(source,"manifest",Manifest.class);
        if(seed!=null)m=new Manifest(m.schema,m.id,m.version,m.kind,seed,m.sizeXZ,m.origin);
        return new BattleMap(id, m, read(source, "terrain", Terrain.class), read(source, "rules", Rules.class),
                read(source, "sites", Node[].class), read(source, "routes", Route[].class));
    }

    private static <T> T read(Function<String, Reader> source, String name, Class<T> type) {
        String file = name + ".json";
        try (Reader r = source.apply(file)) {
            T result = JSON.fromJson(r, type);
            if (result == null) throw new IllegalArgumentException(file + " is empty");
            return result;
        } catch (IOException | JsonParseException e) {
            throw new IllegalArgumentException("Invalid " + file + ": " + e.getMessage(), e);
        }
    }

    private BattleMap(String id, Manifest manifest, Terrain terrain, Rules rules, Node[] nodes, Route[] roads) {
        this.id = id;
        this.manifest = manifest;
        this.terrain = terrain;
        this.rules = rules;
        int expected = switch (id) { case "blitz" -> 3; case "normal" -> 6; case "long" -> 10; default -> 0; };
        boolean winter = id.equals("long");
        int[] dimensions = expected == 0 ? new int[]{288,480}
                : winter ? new int[]{1000,5000} : new int[]{500,expected*200};
        if (manifest.schema != 1 || manifest.version != (winter ? 4 : expected==0 ? 1 : 2) || !("lastbahmut:" + id).equals(manifest.id)
                || !(expected == 0 ? "test" : "campaign").equals(manifest.kind)
                || !java.util.Arrays.equals(manifest.origin, new int[]{0,64,0})
                || !java.util.Arrays.equals(manifest.sizeXZ,dimensions))
            throw new IllegalArgumentException("manifest.json: unsupported schema, version, origin or size for " + id);
        if (rules.sectors != expected || rules.roadRadius != 3 || rules.bridgeRadius != 4)
            throw new IllegalArgumentException("rules.json: invalid campaign or road dimensions");
        if (terrain.riverRadius < 5 || terrain.riverRadius > 12 || terrain.trees < 0 || terrain.trees > (winter ? 5000:1000)
                || terrain.fieldCount < 0 || terrain.fieldCount > (winter ? 160:100))
            throw new IllegalArgumentException("terrain.json: invalid river, trees or fields");
        var names = new LinkedHashMap<String, Point>();
        var objects = new ArrayList<Site>();
        for (Node node : nodes) {
            if (node == null || node.id == null || node.kind == null || node.at == null || node.at.length != 3
                    || !node.id.matches("[a-zA-Z][a-zA-Z0-9_]*") || node.rotation < 0 || node.rotation > 3)
                throw new IllegalArgumentException("sites.json: invalid site " + node);
            Point p = new Point(node.at[0], 64 + node.at[1], node.at[2]);
            if (p.y != 64 || p.x <= 0 || p.x >= width()-1 || p.z <= 0 || p.z >= length()-1)
                throw error(node.id, p, "out of bounds");
            if (names.putIfAbsent(node.id, p) != null) throw error(node.id, p, "duplicate ID");
            objects.add(new Site(node.id, node.kind, p, node.rotation));
        }
        sites = List.copyOf(objects);
        // Pass the finished map to callers only after all geographical names are resolved.
        points = Collections.unmodifiableMap(names);
        bridge=point("bridge");
        fordX=point("westA").x;
        relief=buildRelief();
        var markers=new java.util.HashSet<String>();
        for(var mark:terrain.landmarks) {
            if(mark.id==null || !mark.id.matches("[a-zA-Z][a-zA-Z0-9_]*") ||
                    names.containsKey(mark.id) || mark.x<=0 || mark.x>=width()-1 || mark.z<=0 || mark.z>=length()-1)
                throw new IllegalArgumentException("Invalid landmark in terrain.json: "+mark);
            markers.add(mark.id);
            names.put(mark.id,new Point(mark.x,feet(mark.x,mark.z),mark.z));
        }
        landmarks=Set.copyOf(markers);
        var paths = new LinkedHashMap<String, List<Point>>();
        for (Route route : roads) {
            if (route == null || route.id == null || route.via == null || route.via.size() < 2)
                throw new IllegalArgumentException("routes.json: invalid route");
            String prefix = "routes.json: " + route.id + " ";
            if (route.gate != null && !points.containsKey(route.gate))
                throw new IllegalArgumentException(prefix + "unknown gate " + route.gate);
            var via = new ArrayList<Point>();
            for (String key : route.via) {
                Point p = names.get(key);
                if (p == null) throw new IllegalArgumentException(prefix + "missing node " + key);
                if (!via.isEmpty()) {
                    Point prev = via.getLast();
                    boolean diagonal=route.id.equals("timberLink") && p.x!=prev.x &&
                            Math.abs(prev.x-p.x)==Math.abs(prev.z-p.z);
                    if (!diagonal && (prev.x == p.x) == (prev.z == p.z))
                        throw new IllegalArgumentException(prefix + "invalid road segment " + prev + " -> " + p);
                }
                via.add(p);
            }
            if (paths.putIfAbsent(route.id, List.copyOf(via)) != null)
                throw new IllegalArgumentException(prefix + "duplicate route");
            if (route.id.equals("main") ? !"bridge".equals(route.gate) : route.gate != null)
                throw new IllegalArgumentException(prefix + "invalid gate");
        }
        routes = Map.copyOf(paths);
        Point start = point(expected == 0 ? "yard" : "spawn");
        Point end = point(expected == 0 ? "ward" : "enemySpawn");
        for (String route : List.of("main", "detour")) {
            var path = route(route);
            if (!path.getFirst().equals(start) || !path.getLast().equals(end))
                throw new IllegalArgumentException("routes.json: " + route + " endpoints do not connect");
        }
        if (bridge.x != point("yard").x || bridge.x != point("ward").x ||
                bridge.z - riverRadius() <= point("yard").z || bridge.z + riverRadius() >= point("ward").z ||
                !route("detour").containsAll(List.of(point("westA"), point("westB"))))
            throw new IllegalArgumentException("routes.json: invalid crossing at " + bridge);
        if (expected == 0 && (distance("main") != 360 || distance("detour") != 720))
            throw new IllegalArgumentException("routes.json: mill requires main=360 and detour=720");
        spawn(true);
        spawn(false);
        flags = numbered("flag", sectors()*3);
        human = numbered("human", expected == 0 ? 0 : 3);
        mobs = numbered("mob", expected == 0 ? 0 : 3);
        for (int i=0; i<flags.size(); i++) {
            Point f = flags.get(i);
            if (Grid.slot(f.x,f.z,this) != i)
                throw error("flag"+i, f, "wrong cell");
        }
    }

    private List<Point> numbered(String kind, int count) {
        if (sites.stream().filter(s -> s.kind.equals(kind)).count() != count)
            throw new IllegalArgumentException("sites.json: expected " + count + " of " + kind);
        var result = new ArrayList<Point>();
        for (int i=0; i<count; i++) {
            String key = kind + i;
            Point p = point(key);
            if (result.contains(p) || sites.stream().noneMatch(s -> s.id.equals(key) && s.kind.equals(kind)))
                throw error(key, p, "wrong kind or duplicate position");
            result.add(p);
        }
        return List.copyOf(result);
    }

    static IllegalArgumentException error(String id, Point at, String why) {
        return new IllegalArgumentException("sites.json: " + id + " " + at + " " + why);
    }

    private Relief buildRelief() {
        if(sectors()==0)return null;
        var pads=new ArrayList<>(terrain.terraces);
        for(var pad:pads) if(pad.left()<0 || pad.north()<0 || pad.right()>=width() || pad.south()>=length()
                || pad.left()>pad.right() || pad.north()>pad.south())
            throw new IllegalArgumentException("Invalid terrace in terrain.json: "+pad);
        int west=point("westA").x(),east=width()-west,centre=spawn(true).x(),depth=Grid.depth(length());
        for(int x:new int[]{west,centre,east})pads.add(new Relief.Pad(x-12,0,x+12,length()-1));
        for(int z=depth/2;z<length();z+=depth)pads.add(new Relief.Pad(west-12,z-12,east+12,z+12));
        for(int z:new int[]{point("yard").z,point("ward").z})pads.add(new Relief.Pad(west-5,z-5,centre+5,z+5));
        int river=point("bridge").z(),bank=riverRadius()+5;
        pads.add(new Relief.Pad(0,river-bank,width()-1,river+bank));
        for(var site:sites) {
            int x=site.at.x,z=site.at.z;
            int r=site.radius();
            pads.add(new Relief.Pad(x-r,z-r,x+r,z+r));
            int end=approach(site);
            if(end>=0)pads.add(new Relief.Pad(Math.min(x,lane(x))-2,end-2,Math.max(x,lane(x))+2,end+2));
        }
        var paths=new BitSet();
        if(id.equals("long")) {
            int w=width();
            WinterTrails.walk((x,z)->{
                for(int j=z-1;j<=z+1;j++)paths.set(j*w+x-1,j*w+x+2);
            });
            for(var mark:terrain.landmarks)if("passSaddle".equals(mark.id)) {
                if(mark.x<2 || mark.x>=w-2 || mark.z<31 || mark.z>=length()-31)
                    throw new IllegalArgumentException("Invalid pass in terrain.json");
                for(int z=mark.z-30;z<=mark.z+30;z++)paths.set(z*w+mark.x-1,z*w+mark.x+2);
            }
        }
        return new Relief(width(),length(),seed(),id.equals("long"),terrain.forms,pads,paths);
    }

    int approach(Site site) {
        int advance=switch(site.kind) {
            case "mill","hospital","quarry" -> 11;
            case "house","store","smith","bunker","tent","ruin" -> 9;
            case "farm","battery" -> 0;
            case "tower" -> 6;
            default -> -1;
        };
        int end=site.at.z+(site.rotation==2?-advance:advance);
        return advance<0 || Math.abs(end-point("bridge").z)<=riverRadius()+2 ? -1:end;
    }

    int lane(int x) {
        int west=point("westA").x(),east=width()-west,centre=spawn(true).x;
        return x<(west+centre)/2?west:x>(east+centre)/2?east:centre;
    }

    /** Feet on the generated surface before objects and damage. Over open water this
     * denotes the water line, not permission to walk. Bridge and ford include decking. */
    public int feet(int x,int z) {
        if(x<0 || x>=width() || z<0 || z>=length())throw new IndexOutOfBoundsException(x+","+z);
        if(Math.abs(z-bridge.z)<=riverRadius() && x>0 && x<width()-1 &&
                Math.abs(x-bridge.x)>bridgeRadius() && Math.abs(x-fordX)>rules.roadRadius)return 63;
        return relief==null?Relief.DATUM:relief.feet(x,z);
    }

    boolean frozenBed(int x,int z) { return relief!=null && relief.frozenBed(x,z); }

    /** Terrain markers do not reserve a building footprint. */
    public boolean landmark(String id) { return landmarks.contains(id); }
    public String id() { return id; }
    public int version() { return manifest.version; }
    public long seed() { return manifest.seed; }
    public int width() { return manifest.sizeXZ[0]; }
    public int length() { return manifest.sizeXZ[1]; }
    public int sectors() { return rules.sectors; }
    public int bridgeRadius() { return rules.bridgeRadius; }
    public int riverRadius() { return terrain.riverRadius; }
    public Point point(String id) {
        Point p = points.get(id);
        if (p == null) throw new IllegalArgumentException("sites.json: missing " + id);
        return p;
    }
    public Map<String,Point> points() { return points; }
    public List<Point> flags() { return flags; }
    public List<Point> magnets(boolean humans) { return humans ? human : mobs; }
    public Point spawn(boolean humans) { return point(humans ? "spawn" : "enemySpawn"); }
    public List<Point> route(String name) {
        var path = routes.get(name);
        if (path == null) throw new IllegalArgumentException("routes.json: missing " + name);
        return path;
    }
    public int distance(String route) {
        var path = route(route);
        double blocks = 0;
        for (int i=1; i<path.size(); i++) {
            var a=path.get(i-1);
            var b=path.get(i);
            blocks+=Math.hypot(a.x-b.x,a.z-b.z);
        }
        return (int)Math.round(blocks);
    }
    Map<String,List<Point>> routes() { return routes; }
    List<Site> sites() { return sites; }
    Terrain terrain() { return terrain; }
    Rules rules() { return rules; }
}
