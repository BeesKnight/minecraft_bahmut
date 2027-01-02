package ru.lastbahmut.transport;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiPredicate;
import java.util.function.IntPredicate;
import ru.lastbahmut.campaign.Campaign;
import ru.lastbahmut.maps.BattleMap;
import ru.lastbahmut.maps.CityCourtyard;
import ru.lastbahmut.maps.Grid;
import ru.lastbahmut.transport.PassengerTrip.Stop;

/** Reachable road junctions, calculated from the passenger's position, not a global front line. */
public final class PassengerRoad {
    public record Route(List<Stop> path, int metres, boolean ford, int delay, WagonRoute.Plan plan) {
        public Route(List<Stop> path,int metres,boolean ford,int delay) { this(path,metres,ford,delay,null); }
        public long revision() {return plan==null?0:plan.revision();}
        public int ticks() { return plan!=null?plan.ticks():(int)Math.ceil(metres/PassengerTrip.SPEED)+delay; }
        public int seconds() {return Math.ceilDiv(ticks(),20);}
        /** The road graph alone does not distinguish an altered street, deck or timetable. */
        public int fingerprint() {
            return plan==null?path.hashCode():31*path.hashCode()+plan.legs().hashCode();
        }
        /** Medical care advances before the wagon. Equality means expiry before unloading. */
        public boolean atRisk(int deadline) {return ticks()>=deadline;}
    }

    private final BattleMap map;
    private final WagonRoute terrain;
    private boolean calculating;
    private boolean pending;
    private record Preview(Route route, boolean pending) {}
    private final Map<Stop, Preview> previews = new HashMap<>();

    /** The last requested destination can still be searching while another is ready. */
    public boolean pending() { return pending; }

    /** A search may span several board refreshes. Do not select a different stop while it runs. */
    public boolean calculating() { return calculating; }

    private WagonRoute.Plan poll(Stop origin, List<Stop> path, long tick) {
        var plan = terrain.plan(origin, path, tick, clear);
        if (plan == null && terrain.calculating()) pending = calculating = true;
        return plan;
    }
    private final long departure;
    private final int depth,river,origin;
    private final double x,z;
    private final boolean bridge,preparing;
    private final int[] previous;
    private final boolean[] own;
    private final IntPredicate neutral;
    private final BiPredicate<Stop,Stop> clear;

    public PassengerRoad(BattleMap map,double x,double z,boolean bridge,boolean preparing,
                         IntPredicate supplied,IntPredicate neutral) {
        this(map,x,z,bridge,preparing,supplied,neutral,0);
    }

    public PassengerRoad(BattleMap map,double x,double z,boolean bridge,boolean preparing,
                         IntPredicate supplied,IntPredicate neutral,long departure) {
        this(map,x,z,bridge,preparing,supplied,neutral,departure,(a,b)->true);
    }

    public PassengerRoad(BattleMap map,double x,double z,boolean bridge,boolean preparing,
                         IntPredicate supplied,IntPredicate neutral,long departure,BiPredicate<Stop,Stop> clear) {
        this(map,x,z,bridge,preparing,supplied,neutral,departure,clear,null);
    }

    public PassengerRoad(BattleMap map,double x,double z,boolean bridge,boolean preparing,
                         IntPredicate supplied,IntPredicate neutral,long departure,BiPredicate<Stop,Stop> clear,
                         WagonRoute terrain) {
        this.terrain=terrain;
        this.map=map;
        this.clear=clear;
        this.departure=departure;
        this.x=x;
        this.z=z;
        this.bridge=bridge;
        this.preparing=preparing;
        this.neutral=neutral;
        depth=Grid.depth(map.length());
        river=Grid.sector(map.point("bridge").z(),map.length());
        previous=new int[map.flags().size()];
        Arrays.fill(previous,-1);
        own=new boolean[previous.length];
        for(int i=0;i<own.length;i++)own[i]=(!preparing || i<3) && supplied.test(i);
        origin=junction(x,z);
        if(!inside(x,z) || !access(Grid.slot((int)x,(int)z,map)) || !access(origin))return;
        previous[origin]=origin;
        // A truce confines all destinations to this sector. The terrain provider
        // can plan its local streets directly without exploring distant side roads.
        if (preparing && terrain != null && origin/3 == 0) {
            for (int i = 0; i < 3; i++) if (own[i]) previous[i] = origin;
            return;
        }
        // Find potential connections without starting searches for unrelated destinations.
        // On a live surface the actual journey is checked when the stop is requested.
        network(previous, -1);
    }

    private void network(int[] links, int goal) {
        // A closed central crossing costs two extra turns of 360 m each. Count actual
        // metres, otherwise a western destination can cross the same bank three times.
        double[] distance=new double[own.length];
        Arrays.fill(distance,Double.POSITIVE_INFINITY);
        distance[origin]=0;
        var settled=new boolean[own.length];
        while(true) {
            int current=-1;
            for(int i=0;i<distance.length;i++)if(!settled[i] && links[i]>=0 && (own[i] || i==origin)
                    && (current<0 || distance[i]<distance[current]))current=i;
            if(current<0 || current==goal)break;
            settled[current]=true;
            for(int next:new int[]{current+3,current-3,current-1,current+1}) {
                if(next<0 || next>=previous.length || settled[next] || !edge(current,next))continue;
                if(!own[next] && !approach(next))continue;
                var from=current==origin?new Stop(x,z):new Stop(road(current),row(current));
                var path=new ArrayList<Stop>();
                connect(path,from,current,next,own[next]?row(next):stop(next).z());
                double candidate;
                if(goal>=0) {
                    var plan = poll(from, path, departure + (long)distance[current]);
                    if (pending) return;
                    if(plan==null)continue;
                    candidate=distance[current]+plan.ticks();
                } else {
                    double length=metres(from,path);
                    candidate=distance[current]+length/PassengerTrip.SPEED
                            +PassWeather.delay(departure+(long)distance[current],from.x(),from.z(),path,0);
                }
                if(candidate>=distance[next])continue;
                distance[next]=candidate;
                links[next]=current;
            }
        }
    }

    /** Test whole stretches, including the gaps between two otherwise safe junctions. */
    public static BiPredicate<Stop,Stop> avoid(List<Campaign.Unit> units) {
        var enemy=units.stream().filter(u->!u.human()).toList();
        return (a,b)->{
            double dx=b.x()-a.x(),dz=b.z()-a.z(),length2=dx*dx+dz*dz;
            for(var u:enemy) {
                double x=u.x()-a.x(),z=u.z()-a.z();
                double t=length2==0?0:Math.clamp((x*dx+z*dz)/length2,0,1);
                x-=t*dx;z-=t*dz;
                if(x*x+z*z<48*48)return false;
            }
            return true;
        };
    }

    private double metres(Stop from,List<Stop> path) {
        double distance=0;
        for(var next:path) {
            if(!clear.test(from,next))return Double.POSITIVE_INFINITY;
            distance+=Math.hypot(next.x()-from.x(),next.z()-from.z());
            from=next;
        }
        return distance;
    }

    // The sector boundary precedes the water. Use the actual bank for route planning,
    // while still checking possession of the sector in which the passenger stands.
    private int junction(double px,double pz) {
        int slot=Grid.slot((int)px,(int)pz,map);
        return slot/3==river && pz<map.point("bridge").z()+.5?slot-3:slot;
    }

    private boolean access(int slot) {return own[slot] || approach(slot);}

    private boolean inside(double px,double pz) {
        return px>0 && px<map.width() && pz>0 && pz<map.length();
    }

    /** The initial neutral verge is a terminal stop, never a shortcut between friendly lanes. */
    private boolean approach(int slot) {
        return !preparing && slot>=3 && slot<6 && own[slot-3] && neutral.test(slot);
    }

    private boolean edge(int a,int b) {
        if(Math.abs(a-b)==1)return a/3==b/3 && own[a] && own[b];
        if(!own[a] && b!=a-3 || !own[b] && a!=b-3)return false;
        if(Math.max(a,b)/3!=river)return true;
        return a%3==0 || a%3==1 && (bridge || own[a-1] && own[b-1]);
    }

    private boolean reachable(int i) {
        // A pending preferred stop must not be silently replaced by another destination.
        return previous[i]>=0 && (route(stop(i))!=null || pending);
    }

    private int rear(int lane,int sector) {
        if(lane<0 || lane>2)return -1;
        for(int i=Math.min(sector,own.length/3-1)*3+lane;i>=3;i-=3)
            if(reachable(i))return i;
        return -1;
    }

    private int nearest(int slot) {
        int best=-1;
        double distance=Double.POSITIVE_INFINITY;
        for(int i=3;i<previous.length;i++)if(previous[i]>=0 && own[i]) {
            double d=Math.hypot(road(i)-road(slot),row(i)-row(slot));
            if(d<distance && reachable(i)) {distance=d;best=i;}
            if (pending) break;
        }
        return best;
    }

    /** Prefer the squad lane, then the operation. If that lane has fallen, stop near
     * its objective. With no orders or after securing the map, use the furthest supplied line. */
    public int front(Campaign.Assignment squad,int operation) {
        pending = false;
        int target = preferred(squad, operation);
        return pending ? -1 : target;
    }

    private int preferred(Campaign.Assignment squad, int operation) {
        if(preparing)return -1;
        int requested=-1;
        if(squad!=null && (!squad.action().equals("follow") || Math.hypot(squad.x()-x,squad.z()-z)>24)) {
            boolean follow=squad.action().equals("follow");
            int px=follow?squad.x():squad.targetX(),pz=follow?squad.z():squad.targetZ();
            int target=rear(Grid.lane(px,map.width()),Grid.sector(pz,map.length()));
            if(target>=0)return target;
            if(inside(px,pz))requested=Grid.slot(px,pz,map);
        }
        boolean complete=true;
        for(boolean supplied:own)if(!supplied){complete=false;break;}
        if(operation>=3 && operation<own.length) {
            int target=rear(operation%3,complete?own.length/3-1:operation/3);
            if(target>=0)return target;
            requested=operation;
        }
        if(requested>=3 && !complete) {
            int target=nearest(requested);
            if(target>=0)return target;
        }
        int best=-1;
        for(int i=previous.length-1;i>=3;i--)if(own[i] && (best<0 || i/3==best/3
                && Math.abs(road(i)-x)<Math.abs(road(best)-x)) && reachable(i)) {
            best=i;
            if (pending) return -1;
        }
        if(best<0)for(int lane:new int[]{1,0,2})if(reachable(lane+3))return lane+3;
        return best;
    }

    private double road(int index) {return Grid.laneX(index%3,map.width())+.5;}
    private double row(int index) {return (index/3)*depth+depth/2+.5;}
    public Stop stop(int index) {
        if(index<0)return preparing?new Stop(map.point("bridge").x()+.5,410.5):
                PassengerTrip.destination(map,0,0,false,true);
        return new Stop(road(index),row(index)-55);
    }

    /** The narrow hospital entrance admits stretchers, but not a coach with its shafts.
     * Hold four blocks back and use the open apron for unloading. */
    public Stop wardStop(int x, int z) {
        return new Stop(x+.5, z+.5-(terrain == null ? 0 : 4));
    }

    public Stop hospitalStop(boolean raised) {
        int street=raised?map.point("cityHospital").x():CityCourtyard.WEST;
        return new Stop(street+.5,CityCourtyard.GATE.z()+.5);
    }

    /** The western approach turns into the courtyards at the first open cross street.
     * The short route only becomes available when the grille has actually moved. */
    public Route hospitalRoute(boolean raised) {
        var end=hospitalStop(raised);
        pending = false;
        if(x<CityCourtyard.GATE.x() && z>=CityCourtyard.NORTH && z<=CityCourtyard.SOUTH) {
            if(previous[Grid.slot((int)end.x(),(int)end.z(),map)]<0)return null;
            return itinerary(List.of(new Stop(end.x(),z),end),false);
        }
        if(raised)return route(end);
        int turn=z<CityCourtyard.GATE.z()?CityCourtyard.NORTH:CityCourtyard.SOUTH;
        var west=new Stop(end.x(),turn+.5);
        var approach=route(west);
        if(approach==null)return null;
        var path=new ArrayList<>(approach.path());
        path.add(end);
        return itinerary(path,approach.ford());
    }

    public Route route(Stop end) {
        var preview = previews.get(end);
        if (preview == null) {
            pending = false;
            preview = new Preview(find(end), pending);
            previews.put(end, preview);
        }
        pending = preview.pending();
        return preview.route();
    }

    private Route find(Stop end) {
        if(!inside(end.x(),end.z()))return null;
        int goal=junction(end.x(),end.z());
        if(!access(Grid.slot((int)end.x(),(int)end.z(),map)) || previous[goal]<0
                || !own[goal] && end.z()>row(goal)-55)return null;
        if (terrain != null && (goal == origin && own[origin] || preparing && goal/3 == 0 && own[goal]))
            return itinerary(List.of(end),false);
        var candidate = through(end, goal, previous);
        if (terrain == null || pending) return candidate;
        // An adjacent section is already a minimum-time search on its own surface.
        // Avoid expanding the rest of the front just to cross a single boundary.
        boolean adjacent = Math.abs(goal-origin)==3 && edge(origin,goal);
        double minimum = Math.hypot(end.x()-x, end.z()-z) / PassengerTrip.SPEED;
        if (candidate != null && (adjacent || candidate.ticks() <= Math.ceil(minimum))) return candidate;

        // Only a slower or obstructed itinerary can benefit from an alternate lane.
        var links = new int[previous.length];
        Arrays.fill(links,-1);
        links[origin] = origin;
        network(links, goal);
        if (pending) return null;
        if (links[goal] < 0) return candidate;
        var alternate=through(end,goal,links);
        if(pending)return null;
        // The last platform may be well before the junction used by the search.
        // Compare both itineraries all the way to the same actual stop.
        return alternate==null || candidate!=null && candidate.ticks()<=alternate.ticks()?candidate:alternate;
    }

    private Route through(Stop end, int goal, int[] links) {
        var slots=new ArrayDeque<Integer>();
        for(int i=goal;i!=origin;i=links[i])slots.addFirst(i);
        int current=origin;
        boolean ford=false;
        var path=new ArrayList<Stop>();
        Stop from=new Stop(x,z);
        for(int next:slots) {
            ford|=connect(path,from,current,next,next==goal?end.z():row(next));
            from=path.getLast();
            current=next;
        }
        // Enter the fortress by its gate. Cutting diagonally towards the hospital
        // would drive the ambulance straight into the outside wall.
        if(Math.abs(end.z()-from.z())>1 && Math.abs(end.x()-from.x())>1) {
            if(Math.abs(from.x()-road(goal))>1)path.add(new Stop(road(goal),from.z()));
            if(Math.abs(end.x()-road(goal))>1)path.add(new Stop(road(goal),end.z()));
        }
        if(path.isEmpty() || !end.equals(path.getLast()))path.add(end);
        return itinerary(path,ford);
    }

    private boolean connect(List<Stop> path,Stop from,int a,int b,double endZ) {
        boolean across=a/3==b/3;
        if(Math.abs(from.x()-road(a))>1 && (!across || Math.abs(from.z()-row(a))>1))
            path.add(new Stop(road(a),from.z()));
        if(across) {
            if(Math.abs(from.z()-row(a))>1)path.add(new Stop(road(a),row(a)));
            path.add(new Stop(road(b),row(b)));
            return false;
        }
        boolean ford=Math.max(a,b)/3==river && (a%3==0 || !bridge);
        if(ford && a%3==1)path.addAll(PassengerTrip.bypass(map,a<b));
        path.add(new Stop(road(b),endZ));
        return ford;
    }

    private Route itinerary(List<Stop> path,boolean ford) {
        if(terrain!=null) {
            var plan = poll(new Stop(x,z),path,departure);
            if(plan==null)return null;
            return new Route(List.copyOf(path),(int)Math.ceil(plan.metres()),ford,0,plan);
        }
        double distance=metres(new Stop(x,z),path);
        if(!Double.isFinite(distance))return null;
        return new Route(List.copyOf(path),(int)Math.ceil(distance),ford,PassWeather.delay(departure,x,z,path,0));
    }
}
