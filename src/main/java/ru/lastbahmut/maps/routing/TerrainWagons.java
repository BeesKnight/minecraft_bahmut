package ru.lastbahmut.maps.routing;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiPredicate;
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

    // Equal total length does not imply the same overhang at the front of a turning coach.
    private record Query(Routing.Position start, Routing.Position target, Profile profile, boolean storm) {}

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
                profile,storm(departure));
        var cached = finished.get(query);
        if (cached!=null) {
            status = Routing.Status.READY;
            return cached;
        }
        var search = pending.get(query);
        if (search == null) {
            if (pending.size()>=16) pending.remove(pending.keySet().iterator().next());
            search = routes.search(query.start(),query.target(),0,movement(query.profile()),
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
        Routing.Position before = null;
        // Sample the continuous cursor at tick boundaries. Short surface changes carry
        // their fractional time into the next tick instead of adding one tick per cell.
        int ticks = (int)Math.ceil(result.ticks());
        for (int tick=1;tick<=ticks;tick++) {
            var next = result.at(tick);
            double distance = Math.hypot(next.x()-previous.x(),next.z()-previous.z());
            if (distance>profile.speed()+1e-6 || !clear(previous,next,profile)
                    || before!=null && !turn(before.x(),before.z(),previous,next.x(),next.z(),profile)) {
                status = Routing.Status.NO_PATH;
                return List.of();
            }
            var end = new Point(next.x(),Math.rint(next.y()),next.z());
            segments.add(new Segment(end,1));
            if (distance>0) before=previous;
            previous = next;
        }
        var plan = List.copyOf(segments);
        if (finished.size()>=16) finished.remove(finished.keySet().iterator().next());
        finished.put(query,plan);
        return plan;
    }

    /** Mandatory stops split an itinerary into independently cached legs. Their common
     * axle position is the only turn that neither leg could check on its own. */
    @Override public Plan plan(Stop from,List<Stop> via,long departure,BiPredicate<Stop,Stop> clear) {
        if (via.size()<2) return WagonRoute.super.plan(from,via,departure,clear);
        var junctions=new HashSet<>(via);
        class Junctions implements BiPredicate<Stop,Stop> {
            private Stop previous;
            @Override public boolean test(Stop pivot,Stop next) {
                if (previous!=null && junctions.contains(pivot)
                        && !turn(previous.x(),previous.z(),surface.standing(pivot.x(),pivot.z()),
                                 next.x(),next.z(),COACH)) {
                    status=Routing.Status.NO_PATH;
                    return false;
                }
                if (!pivot.equals(next)) previous=pivot;
                return clear.test(pivot,next);
            }
        }
        return WagonRoute.super.plan(from,via,departure,new Junctions());
    }

    private boolean turn(double x,double z,Routing.Position pivot,double tx,double tz,Profile p) {
        double ax=pivot.x()-x, az=pivot.z()-z, bx=tx-pivot.x(), bz=tz-pivot.z();
        double dot=ax*bx+az*bz, cross=ax*bz-az*bx;
        if (dot>=0 && Math.abs(cross)<=1e-9*dot) return true;
        double start=Math.atan2(az,ax), angle=Math.atan2(cross,dot);
        if (arc(pivot,p,start,angle)) return true;
        // A reversal can turn either way. A normal corner follows the shorter arc.
        return Math.abs(Math.abs(angle)-Math.PI)<1e-9 && arc(pivot,p,start,-angle);
    }

    private boolean arc(Routing.Position pivot,Profile p,double start,double angle) {
        double reach=Math.max(p.front(),p.rear());
        int count=Math.max(1,(int)Math.ceil(reach*Math.abs(angle)/.5));
        double step=angle/count;
        // Inflate each swept chord by the maximum distance between it and the true arc.
        double radius=p.width()/2+reach*(1-Math.cos(step/2));
        double ux=Math.cos(start),uz=Math.sin(start);
        for (int i=1;i<=count;i++) {
            double vx=Math.cos(start+i*step),vz=Math.sin(start+i*step);
            if (!sweep(pivot,pivot,p,ux,uz,vx,vz,radius)) return false;
            ux=vx;
            uz=vz;
        }
        return true;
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
        return sweep(from,to,p,ux,uz,ux,uz,p.width()/2);
    }

    private boolean sweep(Routing.Position from,Routing.Position to,Profile p,
                          double ux,double uz,double vx,double vz,double radius) {
        int height = (int)Math.ceil(p.height());
        int samples = (int)Math.ceil((p.front()+p.rear())/.5);
        for (int i=0;i<=samples;i++) {
            double at = -p.rear()+(p.front()+p.rear())*i/samples;
            double ax = from.x()+at*ux, az = from.z()+at*uz;
            double bx = to.x()+at*vx, bz = to.z()+at*vz;
            int ay = navigation.floor(ax,from.y(),az), by = navigation.floor(bx,to.y(),bz);
            if (ay==0 || by==0 || Math.abs(ay-from.y())>1 || Math.abs(by-to.y())>1
                    || !navigation.clear(ax,ay,az,bx,by,bz,radius,height)) return false;
        }
        return true;
    }
}
