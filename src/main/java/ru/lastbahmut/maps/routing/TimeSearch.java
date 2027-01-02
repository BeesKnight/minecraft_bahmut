package ru.lastbahmut.maps.routing;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.PriorityQueue;

import static ru.lastbahmut.maps.routing.Routing.*;

/** Exact, resumable A* over reachable floors. Each move consumes half of each neighbouring
 * cell's travel time. The optimistic heuristic excludes slopes, weather and all delays. */
final class TimeSearch {
    private static final double DIAGONAL=Math.sqrt(2);
    private static final Surface[] SURFACES=Surface.values();
    private record Node(int x,int y,int z,double spent,double left) {}
    private static final Comparator<Node> ORDER=Comparator
            .comparingDouble((Node n)->n.spent+n.left)
            .thenComparingDouble(Node::left)
            .thenComparingInt(Node::z).thenComparingInt(Node::x).thenComparingInt(Node::y);

    // Allocate primitive pages only where reached, not a graph for the entire winter map.
    private static final class Page {
        final double[] cost=new double[1024];
        final byte[] back=new byte[1024], cover=new byte[1024], floor=new byte[1024];
        Page() { Arrays.fill(cost,Double.POSITIVE_INFINITY); }
    }
    private final HashMap<Long,Page> pages=new HashMap<>();
    private Page page(int x,int y,int z) {
        long key=((long)y<<40)|((long)(z>>5)<<20)|(x>>5);
        return pages.computeIfAbsent(key,k->new Page());
    }
    private static int cell(int x,int z) { return (z&31)*32+(x&31); }
    private final PriorityQueue<Node> open=new PriorityQueue<>(ORDER);
    private final Terrain map;
    private final Position start,end;
    private final double radius,maximum;
    private final Profile profile;
    private final Conditions conditions;
    private final long revision;
    private final boolean centreGoal;
    private int peak;
    private Route result;

    TimeSearch(Terrain map,Position start,Position end,double radius,Profile profile,
               Conditions conditions,long revision) {
        this.map=map;
        this.start=start;
        this.end=end;
        this.radius=radius;
        this.profile=profile;
        this.conditions=conditions;
        this.revision=revision;
        maximum=profile.maxSpeed();
        centreGoal=radius==0 && centred(end);
        int x=start.u(), y=(int)Math.round(start.y()), z=start.v();
        if (!inside(x,z) || map.floor(x,y,z)!=y || !map.clear(start,start,profile)) {
            fail(Failure.START);
        } else if (radius==0 && (!inside(end.u(),end.v()) || map.floor(end.u(),(int)end.y(),end.v())!=end.y()
                || !map.clear(end,end,profile))) {
            fail(Failure.DESTINATION);
        } else if (!access(start) || radius==0 && !access(end)) {
            fail(Failure.ACCESS);
        } else if (arrived(start)) {
            result=new Route(Status.ARRIVED,Failure.NONE,start,List.of(),0,0,revision,conditions.revision(),profile.radius());
        } else if (radius==0 && x==end.u() && z==end.v() && y==end.y()) {
            if (map.clear(start,end,profile)) finish(List.of(start,end));
            else fail(Failure.DISCONNECTED);
        } else {
            page(x,y,z).cost[cell(x,z)]=0;
            open.add(new Node(x,y,z,0,estimate(start)));
            result=new Route(Status.CALCULATING,Failure.NONE,start,List.of(),0,Double.POSITIVE_INFINITY,revision,conditions.revision(),profile.radius());
        }
    }

    private boolean inside(int x,int z) { return x>=0 && x<map.width() && z>=0 && z<map.length(); }
    private boolean arrived(Position p) {
        return p.y()==end.y() && Math.hypot(p.x()-end.x(),p.z()-end.z())<=radius;
    }
    private boolean access(Position p) {
        if (conditions==Conditions.OPEN) return true;
        double r=profile.radius()-1e-8;
        for (int z=(int)Math.floor(p.z()-r);z<=p.z()+r;z++)
            for (int x=(int)Math.floor(p.x()-r);x<=p.x()+r;x++)
                if (!inside(x,z) || !conditions.allows(x,(int)Math.round(p.y()),z)) return false;
        return true;
    }
    private static boolean centred(Position p) {
        return p.x()==p.u()+.5 && p.z()==p.v()+.5;
    }
    private double estimate(Position p) {
        // A saved axle may be between centres. Only its first edge is fractional:
        // after that an eight-connected path cannot beat the octile distance.
        // The start itself has zero cost and cannot be revisited by a cheaper route.
        boolean lattice=centreGoal && (p!=start || centred(p));
        double dx=Math.abs(end.x()-p.x()),dz=Math.abs(end.z()-p.z());
        double length=lattice?Math.max(dx,dz)+(DIAGONAL-1)*Math.min(dx,dz):Math.max(0,Math.hypot(dx,dz)-radius);
        if (radius==0 && map instanceof MapTerrain field)
            length=Math.max(length,field.fordBound(p,end,lattice));
        return length/maximum;
    }
    private Position position(int x,int y,int z) {
        if (x==start.u() && z==start.v() && y==Math.round(start.y())) return start;
        if (radius==0 && x==end.u() && z==end.v() && y==end.y()) return end;
        return new Position(x+.5,y,z+.5);
    }
    // Neighbours at the same elevation ask for the same support. Scope the cache
    // to this search and to the incoming level: bridges and underpasses stay distinct.
    private int floor(Page page,int cell,int x,int previous,int z) {
        int code=page.floor[cell];
        if (code==0) {
            int feet=map.floor(x,previous,z);
            int rise=feet-previous;
            code=feet==0 || Math.abs(rise)>profile.step() ? -1 : rise+2;
            page.floor[cell]=(byte)code;
        }
        return code<0?0:previous+code-2;
    }
    private Surface surface(Position p) {
        int x=p.u(),y=(int)Math.round(p.y()),z=p.v();
        var page=page(x,y,z);
        int cell=cell(x,z);
        if (page.cover[cell]==0) page.cover[cell]=(byte)(1+map.surface(x,y,z).ordinal());
        return SURFACES[page.cover[cell]-1];
    }
    private double speed(Position p) {
        double factor=conditions.factor(p.u(),(int)Math.round(p.y()),p.v());
        if (!(factor>0 && factor<=1)) throw new IllegalArgumentException("Weather multiplier");
        return profile.speed(surface(p))*factor;
    }
    private double delay(Position p) {
        double wait=conditions.delay(p.u(),(int)Math.round(p.y()),p.v());
        if (!(wait>=0 && Double.isFinite(wait))) throw new IllegalArgumentException("Movement delay");
        return wait;
    }
    private void fail(Failure failure) {
        result=new Route(Status.NO_PATH,failure,start,List.of(),0,Double.POSITIVE_INFINITY,revision,conditions.revision(),profile.radius());
    }
    Route result() { return result; }
    int queued() { return open.size(); }
    int peakQueue() { return peak; }

    int expand(int maxNodes,long maxNanos,long begin) {
        int work=0;
        while (!open.isEmpty() && work<maxNodes && (work==0 || System.nanoTime()-begin<maxNanos)) {
            var n=open.remove();
            work++;
            if (n.spent>page(n.x,n.y,n.z).cost[cell(n.x,n.z)]) continue;
            var a=position(n.x,n.y,n.z);
            if (arrived(a)) {
                backtrack(n);
                return work;
            }
            double speed=speed(a);
            for (int dz=-1;dz<=1;dz++) for (int dx=-1;dx<=1;dx++) {
                if (dx==0 && dz==0) continue;
                int x=n.x+dx,z=n.z+dz;
                if (!inside(x,z)) continue;
                int cell=cell(x,z);
                var page=page(x,n.y,z);
                int y=floor(page,cell,x,n.y,z);
                if (y==0) continue;
                int rise=y-n.y;
                if (rise!=0) page=page(x,y,z);
                if (page.cost[cell]<=n.spent) continue;
                var b=position(x,y,z);
                double horizontal=centred(a) && centred(b)?(dx*dz==0?1:DIAGONAL):Math.hypot(a.x()-b.x(),a.z()-b.z());
                if (Math.abs(rise)>profile.slope()*horizontal || n.spent+horizontal/maximum>=page.cost[cell]) continue;
                double length=Math.hypot(horizontal,a.y()-b.y());
                double spent=edge(a,b,length,speed,n.spent,null);
                // Equivalent permutations of road and diagonal steps can differ by a few
                // rounding units. Keep the existing deterministic parent in that case.
                if (spent>=page.cost[cell] || page.cost[cell]-spent<=8*Math.ulp(spent) || !access(b)) continue;
                if (conditions!=Conditions.OPEN && dx!=0 && dz!=0 &&
                        (!access(new Position(x+.5,y,n.z+.5)) || !access(new Position(n.x+.5,y,z+.5)))) continue;
                if (!map.clear(a,b,profile)) continue;
                page.cost[cell]=spent;
                page.back[cell]=(byte)(13+dx+3*dz+9*rise);
                open.add(new Node(x,y,z,spent,estimate(b)));
            }
            peak=Math.max(peak,open.size());
        }
        if (open.isEmpty() && result.status()==Status.CALCULATING) fail(Failure.DISCONNECTED);
        return work;
    }

    /** One integration rule for both the search and its replay. A resumed diagonal may
     * cross x and z boundaries at different instants, visiting three different surfaces. */
    private double edge(Position a,Position b,double length,double firstSpeed,double time,List<Segment> out) {
        double left=.5,right=.5;
        if (!centred(a) || !centred(b)) {
            double u=a.u()==b.u()?Double.NaN:(Math.max(a.u(),b.u())-a.x())/(b.x()-a.x());
            double v=a.v()==b.v()?Double.NaN:(Math.max(a.v(),b.v())-a.z())/(b.z()-a.z());
            if (Double.isNaN(u) && Double.isNaN(v)) left=right=1;
            else if (Double.isNaN(u)) left=right=v;
            else if (Double.isNaN(v)) left=right=u;
            else { left=Math.min(u,v); right=Math.max(u,v); }
        }
        double initial=length*left/firstSpeed;
        time+=initial;
        if (out!=null && left>0)
            out.add(new Segment(a,a.between(b,left),surface(a),length*left,initial,0,time));
        if (right>left) {
            var p=a.between(b,(left+right)*.5);
            int y=map.floor(p.u(),(int)Math.round(p.y()),p.v());
            if (y==0) return Double.POSITIVE_INFINITY;
            var middle=new Position(p.x(),y,p.z());
            double wait=delay(middle),distance=length*(right-left);
            double duration=distance/speed(middle)+wait;
            time+=duration;
            if (out!=null) out.add(new Segment(a.between(b,left),a.between(b,right),surface(middle),
                    distance,duration,wait,time));
        }
        double wait=a.u()==b.u() && a.v()==b.v()?0:delay(b);
        double distance=length*(1-right),duration=distance/speed(b)+wait;
        time+=duration;
        if (out!=null && duration>0) out.add(new Segment(a.between(b,right),b,surface(b),distance,duration,wait,time));
        return time;
    }

    private void backtrack(Node n) {
        var path=new ArrayList<Position>();
        int x=n.x,y=n.y,z=n.z;
        while (true) {
            path.add(position(x,y,z));
            int dir=page(x,y,z).back[cell(x,z)];
            if (dir==0 && x==start.u() && y==Math.round(start.y()) && z==start.v()) break;
            x-=dir%3-1;
            z-=dir/3%3-1;
            y-=dir/9-1;
        }
        Collections.reverse(path);
        finish(path);
    }

    private void finish(List<Position> path) {
        var runs=new ArrayList<Segment>();
        double ticks=0,total=0;
        for (int i=1;i<path.size();i++) {
            var a=path.get(i-1);
            var b=path.get(i);
            double distance=Math.hypot(Math.hypot(a.x()-b.x(),a.z()-b.z()),a.y()-b.y());
            total+=distance;
            ticks=edge(a,b,distance,speed(a),ticks,runs);
        }
        result=new Route(Status.READY,Failure.NONE,start,runs,total,ticks,revision,conditions.revision(),profile.radius());
    }
}
