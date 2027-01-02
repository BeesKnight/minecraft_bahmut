package ru.lastbahmut.maps.routing;

import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import ru.lastbahmut.maps.BattleMap;
import ru.lastbahmut.maps.BattleMap.Point;
import ru.lastbahmut.maps.MapPlan;
import ru.lastbahmut.simulation.Navigation;

/**
 * Server-thread time routing. Integer points are columns, real positions are world coordinates
 * (including the .5 centre offset). All y coordinates denote feet. No chunk loads or saved paths.
 */
public final class Routing {
    public enum Surface { ROAD, SNOW, GROUND, ICE }
    public enum Status { READY, ARRIVED, CALCULATING, NO_PATH }
    public enum Failure { NONE, START, DESTINATION, ACCESS, DISCONNECTED }

    public record Position(double x, double y, double z) {
        public Position {
            if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z))
                throw new IllegalArgumentException("Non-finite position");
        }
        public static Position centre(Point p) { return new Position(p.x()+.5,p.y(),p.z()+.5); }
        int u() { return (int)Math.floor(x); }
        int v() { return (int)Math.floor(z); }
        Position between(Position b,double t) {
            if (t<=0) return this;
            if (t>=1) return b;
            return new Position(x+t*(b.x-x), y+t*(b.y-y), z+t*(b.z-z));
        }
    }

    /** Speeds in blocks/tick. The swept square includes the full turning clearance at corners. */
    public record Profile(double width, double length, int height, int step, double slope,
                          double road, double snow, double ground, double ice) {
        public Profile {
            if (!(width>0 && width<=16 && length>0 && length<=16 && height>0 && height<=16
                    && step>=0 && step<=1 && slope>=0 && Double.isFinite(slope)))
                throw new IllegalArgumentException("Body dimensions");
            for (double value:new double[]{road,snow,ground,ice})
                if (!(value>0 && Double.isFinite(value))) throw new IllegalArgumentException("Speed");
        }
        public static Profile wagon(double speed,double snow) {
            return new Profile(1.95,1.95,3,1,1,speed,snow,speed,speed);
        }
        public static Profile foot(double speed) {
            return new Profile(.6,.6,2,1,1,speed,speed,speed,speed);
        }
        double radius() { return .5*Math.max(width,length); }
        double maxSpeed() { return Math.max(Math.max(road,snow),Math.max(ground,ice)); }
        public double speed(Surface s) {
            return switch(s) { case ROAD -> road; case SNOW -> snow; case GROUND -> ground; case ICE -> ice; };
        }
    }

    /** Shared access/weather snapshot. Change revision for any change, including off-route openings.
     * Apply the weather factor here OR in the speeds supplied by the caller, never both. */
    public interface Conditions {
        Conditions OPEN=new Conditions() {};
        default boolean allows(int x,int y,int z) { return true; }
        default double factor(int x,int y,int z) { return 1; }
        default double delay(int x,int y,int z) { return 0; } // ticks on entering this cell
        default long revision() { return 0; }
    }

    /** A run on one surface. Any mandatory delay is spent at its endpoint. */
    public record Segment(Position from, Position to, Surface surface, double length,
                          double ticks, double delay, double endTick) {}
    public record Section(int chunkX,int chunkZ,long revision) {}
    public record Route(Status status, Failure failure, Position start, List<Segment> segments,
                        double length, double ticks, long revision, long conditionsRevision, double clearance) {
        public Route { segments=List.copyOf(segments); }
        /** Conservative swept chunk set for visibility-filtered previews. The revision is global:
         * opening a shortcut outside this set must invalidate a slower active route too. */
        public List<Section> sections() {
            var result=new LinkedHashSet<Section>();
            double r=clearance-1e-8;
            for (var edge:segments) {
                int x1=(int)Math.floor(Math.min(edge.from.x,edge.to.x)-r)>>4;
                int x2=(int)Math.floor(Math.max(edge.from.x,edge.to.x)+r)>>4;
                int z1=(int)Math.floor(Math.min(edge.from.z,edge.to.z)-r)>>4;
                int z2=(int)Math.floor(Math.max(edge.from.z,edge.to.z)+r)>>4;
                for (int z=z1;z<=z2;z++) for (int x=x1;x<=x2;x++)
                    result.add(new Section(x,z,revision));
            }
            return List.copyOf(result);
        }
        /** Absolute elapsed time along the route, carrying all sub-tick remainders over boundaries. */
        public Position at(double elapsed) {
            if (!Double.isFinite(elapsed) || elapsed<0) throw new IllegalArgumentException("Elapsed ticks");
            if (segments.isEmpty() || elapsed==0) return start;
            if (elapsed>=ticks) return segments.getLast().to;
            int lo=0, hi=segments.size()-1;
            while (lo<hi) {
                int mid=(lo+hi)>>>1;
                if (segments.get(mid).endTick<elapsed) lo=mid+1;
                else hi=mid;
            }
            Segment s=segments.get(lo);
            if (s.ticks==s.delay) return s.to;
            return s.from.between(s.to,(elapsed-(s.endTick-s.ticks))/(s.ticks-s.delay));
        }
    }

    /** Optional immutable-map adapter for callers outside the movement simulation. */
    public interface Terrain {
        int width();
        int length();
        long revision();
        int floor(int x,int previousY,int z);
        Surface surface(int x,int feet,int z);
        boolean clear(Position a, Position b, Profile profile);
        default void checkAhead(Position a, Position b, Profile profile) {}
    }

    private record Request(Position start, Position end, double radius, Profile profile, Conditions conditions) {
        Request {
            Objects.requireNonNull(start);
            Objects.requireNonNull(end);
            Objects.requireNonNull(profile);
            Objects.requireNonNull(conditions);
            if (!(radius>=0 && Double.isFinite(radius))) throw new IllegalArgumentException("Stop radius");
        }
    }
    private record Cached(Route route,long conditionsRevision) {}
    public record Stats(long searches,long cacheHits,long expanded,int queued,long peakQueue,long nanos) {}
    private final Terrain terrain;
    private final Map<Request,Cached> cache=new LinkedHashMap<>(16,.75f,true);
    private final Map<Long,Journey> moving=new HashMap<>();
    private long searches,cacheHits,expanded,peakQueue,nanos;
    private long cachedRevision=Long.MIN_VALUE;
    private static final long FRAME_NANOS=6_000_000L;
    private long frame,remaining=FRAME_NANOS;

    /** Called once by Navigation.advance. Stale dispatches must not retain entire search frontiers. */
    public void advance() {
        frame++;
        remaining=FRAME_NANOS;
        if ((frame&63)==0) moving.values().removeIf(j->frame-j.used>200);
    }

    public Routing(BattleMap map) { this(new Navigation(map)); }
    public Routing(Navigation nav) { this(new MapTerrain(nav)); }
    public Routing(Terrain terrain) { this.terrain=Objects.requireNonNull(terrain); }
    private MapTerrain world() {
        if (terrain instanceof MapTerrain world) return world;
        throw new UnsupportedOperationException("Not a map terrain");
    }
    public void bridge(boolean intact) { world().bridge(intact); }
    public void road(int x,int z,boolean paved) { world().road(x,z,paved); }
    public void change(MapPlan.Change change) { world().change(change); }
    public void changes(Collection<MapPlan.Change> cells) { cells.forEach(this::change); }
    public long revision() { return terrain.revision(); }
    public Stats stats() {
        int queued=0;
        for (Journey j:moving.values()) queued+=j.search.queued();
        return new Stats(searches,cacheHits,expanded,queued,peakQueue,nanos);
    }

    /** Blocking convenience for tools and tests. During a match use search().advance or step. */
    public Route route(Point from,Point to,Profile profile) {
        return search(from,to,profile).advance(Integer.MAX_VALUE,Long.MAX_VALUE);
    }
    public Search search(Point from,Point to,Profile profile) {
        return search(Position.centre(from),Position.centre(to),0,profile,Conditions.OPEN);
    }
    public Search search(Position from,Position to,double stopRadius,Profile profile,Conditions conditions) {
        return new Search(new Request(from,to,stopRadius,profile,conditions));
    }

    public final class Search {
        private final Request request;
        private long revision,conditionsRevision;
        private TimeSearch engine;
        private Route result;
        private Search(Request request) { this.request=request; }
        private void restart(long current) {
            if (cachedRevision!=current) { cache.clear(); cachedRevision=current; }
            revision=current;
            conditionsRevision=request.conditions.revision();
            var hit=cache.get(request);
            if (hit!=null && hit.conditionsRevision==conditionsRevision) {
                cacheHits++;
                result=hit.route;
                engine=null;
                return;
            }
            searches++;
            engine=new TimeSearch(terrain,request.start,request.end,request.radius,request.profile,
                    request.conditions,revision);
            result=engine.result();
        }
        public int queued() { return engine==null?0:engine.queued(); }
        public Route advance(int maxNodes,long maxNanos) {
            if (maxNodes<=0 || maxNanos<=0) throw new IllegalArgumentException("Search budget");
            long begin=System.nanoTime();
            long current=terrain.revision();
            if (result==null || current!=revision || request.conditions.revision()!=conditionsRevision)
                restart(current);
            if (engine!=null) {
                expanded+=engine.expand(maxNodes,maxNanos,begin);
                peakQueue=Math.max(peakQueue,engine.peakQueue());
                result=engine.result();
                if (result.status!=Status.CALCULATING) {
                    if (cache.size()>=48) cache.remove(cache.keySet().iterator().next());
                    cache.put(request,new Cached(result,conditionsRevision));
                    engine=null;
                }
            }
            nanos+=System.nanoTime()-begin;
            return result;
        }
    }

    private final class Journey {
        final Search search;
        Position last;
        double elapsed;
        long used;
        Journey(Request request) { search=new Search(request); last=request.start; }
        boolean continues(Request r) {
            var old=search.request;
            return last.equals(r.start) && old.end.equals(r.end) && r.profile.equals(old.profile)
                    && r.conditions==old.conditions && old.radius==r.radius;
        }
    }

    /** Keep one cursor per dispatch, independent of cargo, passengers and treasury state. */
    public Position step(long id,double x,double z,double tx,double tz,Profile profile) {
        Journey j=moving.get(id);
        Position from=j!=null && j.last.x==x && j.last.z==z && j.search.revision==revision()
                && j.search.request.profile.equals(profile) ? j.last : world().standing(x,z);
        return step(id,from,world().standing(tx,tz),0,profile,Conditions.OPEN);
    }
    public Position step(long id,Position from,Position to,double radius,Profile profile,Conditions conditions) {
        var request=new Request(from,to,radius,profile,conditions);
        Journey j=moving.get(id);
        if (j==null || !j.continues(request) || j.search.revision!=revision()
                || j.search.conditionsRevision!=conditions.revision()) {
            j=new Journey(request);
            moving.put(id,j);
        }
        j.used=frame;
        Route route=j.search.result;
        if (route==null || route.status==Status.CALCULATING) {
            if (frame>0 && remaining<=0 && !cache.containsKey(request)) return from;
            long begin=System.nanoTime();
            long slice=Math.min(4_000_000L,FRAME_NANOS/Math.max(1,moving.size()));
            route=j.search.advance(4096,Math.max(1,frame==0?slice:Math.min(remaining,slice)));
            remaining-=System.nanoTime()-begin;
        }
        if (route.status!=Status.READY || j.elapsed>=route.ticks) return from;
        double nextTick=Math.min(j.elapsed+1,route.ticks);
        Position next=route.at(nextTick);
        terrain.checkAhead(from,next,profile);
        if (route.revision!=revision()) {
            moving.remove(id);
            return from;
        }
        j.elapsed=nextTick;
        j.last=next;
        return next;
    }
    public void forget(long id) { moving.remove(id); }
    public Status status(long id) {
        var j=moving.get(id);
        if (j==null || j.search.result==null || j.search.revision!=revision() ||
                j.search.conditionsRevision!=j.search.request.conditions.revision()) return Status.CALCULATING;
        var r=j.search.result;
        return r.status==Status.READY && j.elapsed>=r.ticks?Status.ARRIVED:r.status;
    }
    public double cartTicks(long id) {
        return switch(status(id)) {
            case ARRIVED -> 0;
            case READY -> moving.get(id).search.result.ticks-moving.get(id).elapsed;
            case CALCULATING,NO_PATH -> Double.POSITIVE_INFINITY;
        };
    }
}
