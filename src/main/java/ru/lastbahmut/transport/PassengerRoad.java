package ru.lastbahmut.transport;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.IntPredicate;
import ru.lastbahmut.campaign.Campaign;
import ru.lastbahmut.maps.BattleMap;
import ru.lastbahmut.maps.CityCourtyard;
import ru.lastbahmut.maps.Grid;
import ru.lastbahmut.transport.PassengerTrip.Stop;

/** Reachable road junctions, calculated from the passenger's position, not a global front line. */
public final class PassengerRoad {
    public record Route(List<Stop> path, int metres, boolean ford, int delay) {
        public int seconds() {return (int)Math.ceil((metres/PassengerTrip.SPEED+delay)/20);}
    }

    private final BattleMap map;
    private final long departure;
    private final int depth,river,origin;
    private final double x,z;
    private final boolean bridge,preparing;
    private final int[] previous;
    private final boolean[] own;
    private final IntPredicate neutral;

    public PassengerRoad(BattleMap map,double x,double z,boolean bridge,boolean preparing,
                         IntPredicate supplied,IntPredicate neutral) {
        this(map,x,z,bridge,preparing,supplied,neutral,0);
    }

    public PassengerRoad(BattleMap map,double x,double z,boolean bridge,boolean preparing,
                         IntPredicate supplied,IntPredicate neutral,long departure) {
        this.map=map;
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
        origin=Grid.slot((int)x,(int)z,map);
        if(!inside(x,z) || !own[origin] && !approach(origin))return;
        previous[origin]=origin;
        var queue=new ArrayDeque<Integer>();
        queue.add(origin);
        while(!queue.isEmpty()) {
            int current=queue.remove();
            for(int next:new int[]{current+3,current-3,current-1,current+1}) {
                if(next<0 || next>=previous.length || previous[next]!=-1 || !edge(current,next))continue;
                if(!own[next] && !approach(next))continue;
                previous[next]=current;
                if(own[next])queue.add(next);
            }
        }
    }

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
        return a%3==0 || bridge && a%3==1;
    }

    private int rear(int lane,int sector) {
        if(lane<0 || lane>2)return -1;
        for(int i=Math.min(sector,own.length/3-1)*3+lane;i>=3;i-=3)
            if(previous[i]>=0)return i;
        return -1;
    }

    private int nearest(int slot) {
        int best=-1;
        double distance=Double.POSITIVE_INFINITY;
        for(int i=3;i<previous.length;i++)if(previous[i]>=0 && own[i]) {
            double d=Math.hypot(road(i)-road(slot),row(i)-row(slot));
            if(d<distance) {distance=d;best=i;}
        }
        return best;
    }

    /** Prefer the squad lane, then the operation. If that lane has fallen, stop near
     * its objective. With no orders or after securing the map, use the furthest supplied line. */
    public int front(Campaign.Assignment squad,int operation) {
        if(preparing)return -1;
        int requested=-1;
        if(squad!=null) {
            boolean follow=squad.action().equals("follow");
            int px=follow?squad.x():squad.targetX(),pz=follow?squad.z():squad.targetZ();
            int target=rear(Grid.lane(px,map.width()),Grid.sector(pz,map.length()));
            if(target>=0)return target;
            if(inside(px,pz))requested=Grid.slot(px,pz,map);
        }
        boolean complete=true;
        for(boolean supplied:own)if(!supplied){complete=false;break;}
        if(operation>=3 && operation<own.length && !complete) {
            int target=rear(operation%3,operation/3);
            if(target>=0)return target;
            requested=operation;
        }
        if(requested>=3 && !complete) {
            int target=nearest(requested);
            if(target>=0)return target;
        }
        int best=-1;
        for(int i=3;i<previous.length;i++)if(previous[i]>=0 && own[i] && (best<0 || i/3>best/3
                || i/3==best/3 && Math.abs(road(i)-x)<Math.abs(road(best)-x)))best=i;
        if(best<0)for(int lane:new int[]{1,0,2})if(previous[lane+3]>=0)return lane+3;
        return best;
    }

    private double road(int index) {return Grid.laneX(index%3,map.width())+.5;}
    private double row(int index) {return (index/3)*depth+depth/2+.5;}
    public Stop stop(int index) {
        if(index<0)return preparing?new Stop(map.point("bridge").x()+.5,410.5):
                PassengerTrip.destination(map,0,0,false,true);
        return new Stop(road(index),row(index)-55);
    }

    public Stop hospitalStop(boolean raised) {
        int street=raised?map.point("cityHospital").x():CityCourtyard.WEST;
        return new Stop(street+.5,CityCourtyard.GATE.z()+.5);
    }

    /** The western approach turns into the courtyards at the first open cross street.
     * The short route only becomes available when the grille has actually moved. */
    public Route hospitalRoute(boolean raised) {
        var end=hospitalStop(raised);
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
        if(!inside(end.x(),end.z()))return null;
        int goal=Grid.slot((int)end.x(),(int)end.z(),map);
        if(previous[goal]<0 || !own[goal] && end.z()>row(goal)-55)return null;
        var slots=new ArrayDeque<Integer>();
        for(int i=goal;i!=origin;i=previous[i])slots.addFirst(i);
        int current=origin;
        boolean ford=false;
        var path=new ArrayList<Stop>();
        double u=x,v=z;
        for(int next:slots) {
            boolean across=current/3==next/3;
            if(across && Math.abs(v-row(current))>1)path.add(new Stop(road(current),row(current)));
            if(!across && Math.abs(u-road(current))>1)path.add(new Stop(road(current),v));
            if(!across && Math.max(current,next)/3==river && current%3==0)ford=true;
            u=road(next);
            v=row(next);
            if(next!=goal || across)path.add(new Stop(u,v));
            current=next;
        }
        // Enter the fortress by its gate. Cutting diagonally towards the hospital
        // would drive the ambulance straight into the outside wall.
        if(Math.abs(end.x()-road(goal))>8 && Math.abs(end.z()-v)>8)
            path.add(new Stop(road(goal),end.z()));
        path.add(end);
        return itinerary(path,ford);
    }

    private Route itinerary(List<Stop> path,boolean ford) {
        double distance=0,u=x,v=z;
        for(Stop p:path) {
            distance+=Math.hypot(u-p.x(),v-p.z());
            u=p.x();v=p.z();
        }
        return new Route(List.copyOf(path),(int)Math.ceil(distance),ford,PassWeather.delay(departure,x,z,path,0));
    }
}
