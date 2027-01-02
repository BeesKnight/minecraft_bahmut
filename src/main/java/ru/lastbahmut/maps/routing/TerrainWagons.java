package ru.lastbahmut.maps.routing;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import ru.lastbahmut.campaign.Winter;
import ru.lastbahmut.maps.Grid;
import ru.lastbahmut.simulation.Navigation;
import ru.lastbahmut.transport.PassengerTrip.Stop;
import ru.lastbahmut.transport.WagonRoute;

/** The live and scheduled passenger vehicles share the campaign's navigation and its revisions. */
public final class TerrainWagons implements WagonRoute {
    private final Navigation navigation;
    private final Routing routes;
    private final MapTerrain surface;
    private final Map<Query, Routing.Search> pending = new LinkedHashMap<>();
    private long revision = -1;
    private Routing.Status status = Routing.Status.CALCULATING;
    private final Map<Query,List<Segment>> finished = new LinkedHashMap<>();

    /** The caller can distinguish a pending preview from a physical refusal. */
    public Routing.Status status() { return status; }
    public boolean calculating() { return status()==Routing.Status.CALCULATING; }

    private record Query(Routing.Position start, Routing.Position target, Routing.Profile profile,
                         boolean storm) {}

    private TerrainWagons(Navigation navigation) {
        this.navigation = navigation;
        routes = navigation.routing();
        surface = new MapTerrain(navigation);
    }

    public static TerrainWagons provider(Navigation nav) {
        return new TerrainWagons(nav);
    }

    @Override public long revision() {
        long version = routes.revision();
        if (version != revision) {
            pending.clear();
            finished.clear();
            revision = version;
        }
        return version;
    }

    private static Routing.Profile movement(Profile p) {
        if (!(p.front()>0 && p.rear()>0 && p.height()>0 && p.speed()<=COACH.speed()))
            throw new IllegalArgumentException("coach.profile");
        return new Routing.Profile(p.width(),p.front()+p.rear(),(int)Math.ceil(p.height()),
                1,p.maxGrade(),p.speed(),p.speed()/2,p.speed(),p.speed());
    }

    private boolean storm(long tick) {
        return navigation.map().id().equals("long")
                && Winter.at(tick,navigation.weatherMode()).now()==Winter.Weather.BLIZZARD;
    }

    private static double weather(int z) {
        int depth = Grid.depth(Grid.LONG_LENGTH);
        return z>=7*depth && z<8*depth ? .5 : 1;
    }

    private static final Routing.Conditions BLIZZARD = new Routing.Conditions() {
        @Override public double factor(int x,int y,int z) { return weather(z); }
    };

    /** A bounded request may need another poll. The vehicle stays at its last confirmed position. */
    @Override public List<Segment> fastest(Stop from, Stop to, long departure, Profile profile) {
        revision();
        var query = new Query(surface.standing(from.x(),from.z()),surface.standing(to.x(),to.z()),
                movement(profile),storm(departure));
        var cached = finished.get(query);
        if (cached!=null) {
            status = Routing.Status.READY;
            return cached;
        }
        var search = pending.get(query);
        if (search == null) {
            if (pending.size()>=16) pending.remove(pending.keySet().iterator().next());
            search = routes.search(query.start(),query.target(),0,query.profile(),
                    query.storm() ? BLIZZARD : Routing.Conditions.OPEN);
            pending.put(query,search);
        }
        var result = search.advance(4096,4_000_000L);
        status = result.status();
        if (status==Routing.Status.CALCULATING) return List.of();
        pending.remove(query);
        if (status!=Routing.Status.READY) return List.of();
        if (result.ticks()>16384) {
            status = Routing.Status.NO_PATH;
            return List.of();
        }
        var segments = new ArrayList<Segment>();
        var previous = result.start();
        // Sample the continuous cursor at tick boundaries. Short surface changes carry
        // their fractional time into the next tick instead of adding one tick per cell.
        int ticks = (int)Math.ceil(result.ticks());
        for (int tick=1;tick<=ticks;tick++) {
            var next = result.at(tick);
            double distance = Math.hypot(next.x()-previous.x(),next.z()-previous.z());
            if (distance>profile.speed()+1e-6 || !clear(previous,next,profile)) {
                status = Routing.Status.NO_PATH;
                return List.of();
            }
            var end = new Point(next.x(),Math.rint(next.y()),next.z());
            segments.add(new Segment(end,1));
            previous = next;
        }
        var plan = List.copyOf(segments);
        if (finished.size()>=16) finished.remove(finished.keySet().iterator().next());
        finished.put(query,plan);
        return plan;
    }

    @Override public double speed(Stop from, float heading, long tick, Profile profile) {
        if (!Float.isFinite(heading)) return 0;
        var start = surface.standing(from.x(),from.z());
        if (start.y()<=0) return 0;
        int x = start.u(), z = start.v();
        double speed = movement(profile).speed(surface.surface(x,(int)start.y(),z));
        if (storm(tick)) speed *= weather(z);
        double angle = Math.toRadians(heading);
        var end = surface.standing(start.x()-Math.sin(angle)*speed,start.z()+Math.cos(angle)*speed);
        return clear(start,end,profile) ? speed : 0;
    }

    private boolean clear(Routing.Position from, Routing.Position to, Profile p) {
        double dx = to.x()-from.x(), dz = to.z()-from.z();
        double distance = Math.hypot(dx,dz);
        if (from.y()<=0 || to.y()<=0 || Math.abs(from.y()-to.y())>p.maxGrade()*distance+1e-6)
            return false;
        int height = (int)Math.ceil(p.height());
        if (distance==0) return navigation.fits(from.x(),Math.rint(from.y()),from.z(),p.width()/2,height);
        double ux = dx/distance, uz = dz/distance;
        // The axle does not sit at the centre of the outfit. Check both the overhang
        // and the horse's nose, including the swept area of the turn.
        int samples = (int)Math.ceil((p.front()+p.rear())/.5);
        for (int i=0;i<=samples;i++) {
            double at = -p.rear()+(p.front()+p.rear())*i/samples;
            double ax = from.x()+at*ux, az = from.z()+at*uz;
            double bx = to.x()+at*ux, bz = to.z()+at*uz;
            int ay = navigation.floor(ax,from.y(),az), by = navigation.floor(bx,to.y(),bz);
            if (ay==0 || by==0 || Math.abs(ay-from.y())>1 || Math.abs(by-to.y())>1
                    || !navigation.clear(ax,ay,az,bx,by,bz,p.width()/2,height)) return false;
        }
        return true;
    }
}
