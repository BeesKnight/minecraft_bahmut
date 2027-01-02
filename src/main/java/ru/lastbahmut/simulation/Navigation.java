package ru.lastbahmut.simulation;

import ru.lastbahmut.maps.Grid;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;
import ru.lastbahmut.engineering.Blueprint;
import ru.lastbahmut.maps.BattleMap;

/** Server-thread pedestrian routing. Only poses and orders belong in a save, never a path through stale terrain. */
public final class Navigation {
    public record Step(double x,double y,double z,boolean arrived) {}
    /** Bits 0..5 denote collision at Y61..66, bits 6..8 denote support at Y61..63, -1 means unloaded. */
    @FunctionalInterface public interface Probe { int column(int x,int z); }

    private record Point(double x,double z) {
        double distance(double px,double pz) { return Math.hypot(x-px,z-pz); }
    }
    private record Node(int x,int z,int cost,int remaining,Node parent) {}
    private record Body(double radius,int height) {}
    // Match entity half-widths. An extra clearance margin would strand actors pushed against a wall.
    private static final Body WALKER=new Body(.30,2), SPIDER=new Body(.70,2), RAVAGER=new Body(.975,3);
    private static final int SEARCH_LIMIT=6000, FRAME_LIMIT=18000;

    private static final class Path {
        final List<Point> steps=new ArrayList<>();
        final double tx,tz;
        final int version;
        final Body body;
        int cursor,used;
        boolean complete;
        double lastX,lastZ;
        Path(double tx,double tz,int version,Body body) {
            this.tx=tx;this.tz=tz;
            this.version=version;
            this.body=body;
        }
    }

    private final WalkGrid grid;
    private Set<Blueprint> unfinished=Set.of();
    private int workRevision;
    public void unfinished(Set<Blueprint> pending) {
        if (unfinished.equals(pending)) return;
        workRevision++;
        unfinished=Set.copyOf(pending);
    }
    int workVersion() { return workRevision+grid.worksVersion(); }
    boolean complete(Blueprint plan) { return !unfinished.contains(plan); }
    WalkGrid terrain() { return grid; }
    private final Map<Long,Path> paths=new HashMap<>();
    private record Leg(int tick,int revision,double x,double z,double tx,double tz,double dx,double dz) {}
    private final Map<Long,Leg> columns=new HashMap<>();
    private int expanded;

    public Navigation(BattleMap map) { grid=new WalkGrid(map); }
    public void bunkers(Map<String,Integer> health) { grid.bunkers(health); }
    public boolean free(double x,double z) { return canProject("worker",x,z); }
    public Step nearestFree(double x,double z) {
        grid.checkAhead(x,z,x,z,4.5);
        Point p=nearest(x,z,WALKER);
        return p==null?null:new Step(p.x,floor(p.x,p.z),p.z,true);
    }
    public void works(Map<Blueprint,Integer> plans) { grid.works(plans); }
    public void construction(Map<Blueprint,List<Blueprint.Cell>> placed) { grid.construction(placed); }
    public void works(List<Blueprint> plans) {
        var complete=new LinkedHashMap<Blueprint,Integer>();
        for (var plan : plans) complete.put(plan,plan.kind().maxHealth);
        works(complete);
    }
    public void bridge(boolean open) { grid.bridge(open); }
    public void yardGunRemoved(boolean removed) { grid.yardGunRemoved(removed); }
    public void cityGate(boolean open) { grid.cityGate(open); }
    public void probe(Probe probe) { grid.probe(probe); }
    public void advance() {
        expanded=0;
        grid.advance();
        if (grid.tick()%200==0) paths.values().removeIf(p->grid.tick()-p.used>200);
        if (grid.tick()%100==0) columns.values().removeIf(p->grid.tick()-p.tick>20);
    }

    /** Height of the standing surface. A blocked column has no standing surface. */
    public double floor(double x,double z) { return grid.floor((int)Math.floor(x),(int)Math.floor(z)); }
    public boolean visible(double x,double z,double tx,double tz) { return grid.sight(x,z,tx,tz); }
    public boolean clear(double x,double z,double tx,double tz) {
        return grid.clear(x,z,tx,tz,WALKER.radius,WALKER.height);
    }
    public int expanded() { return expanded; }

    /** A search may be deferred by the per-frame budget. Only report an obstacle
     * after the fighter has also failed to make actual progress for three seconds. */
    public String halt(ru.lastbahmut.military.Army.Fighter f) {
        if(f.stationary<60 || f.distance2(f.targetX,f.targetZ)<=2.25) return "";
        if(grid.besideWall(f.x,f.z)) return "Упёрся в стену";
        var path=paths.get(f.id);
        if(path!=null && !path.complete && path.cursor>=path.steps.size()
                || !grid.fits(f.x,f.z,WALKER.radius,WALKER.height)
                || !grid.fits(f.targetX,f.targetZ,WALKER.radius,WALKER.height))
            return "Путь перекрыт";
        return "Нет продвижения";
    }

    void observe(ru.lastbahmut.military.Army.Fighter f) {
        if(f.distance2(f.targetX,f.targetZ)<=2.25 || f.distance2(f.progressX,f.progressZ)>.36) {
            f.stationary=0;
            f.progressX=f.x;
            f.progressZ=f.z;
        } else if(++f.stationary>=60 && (f.stationary+f.id)%80==0) {
            // A local actor may be stuck at a stale shared corner despite an open
            // approach from its new position. Retry individually, staggered by ID.
            paths.remove(f.id);
            columns.remove(f.squad);
        }
    }
    /** A complete A* path trumps an apparent obstacle on the direct line to the objective. */
    boolean bypass(ru.lastbahmut.military.Army.Fighter lead) {
        var path=paths.get(lead.id);
        if(path==null || path.version!=grid.version() || grid.tick()-path.used>40
                || Math.hypot(path.tx-lead.targetX,path.tz-lead.targetZ)>1.5) {
            waypoint(lead.id,lead.role,lead.x,lead.z,lead.targetX,lead.targetZ);
            path=paths.get(lead.id);
        }
        // A frame budget exhausted by another squad is not evidence that the route is blocked.
        return path==null || path.version!=grid.version() || expanded>=FRAME_LIMIT
                || path.complete && path.cursor<path.steps.size();
    }

    public boolean intersects(List<Blueprint.Cell> cells,String role,double x,double z) {
        Body body=shape(role);
        int y=grid.floor((int)x,(int)z);
        if (y==0) y=64;
        for (var c:cells) {
            if (c.y()<y || c.y()>=y+body.height || c.tile().passable()) continue;
            if (Math.abs(x-c.x()-.5)<body.radius+.5 && Math.abs(z-c.z()-.5)<body.radius+.5) return true;
        }
        return false;
    }

    private static Body shape(String role) {
        return switch(role) {
            case "spider" -> SPIDER;
            case "ravager" -> RAVAGER;
            default -> WALKER;
        };
    }

    /** Called before creating a world actor. Do not materialise inside a wall or on a rooftop. */
    public boolean canProject(String role,double x,double z) {
        Body b=shape(role);
        grid.checkAhead(x,z,x,z,b.radius);
        return grid.fits(x,z,b.radius,b.height);
    }

    public Step step(long id,double x,double z,double tx,double tz,double speed) {
        return travel(id,x,z,tx,tz,speed,WALKER,false);
    }

    public boolean cartFits(double x,double z) {
        return canProject("ravager",x,z) && floor(x,z)==64;
    }
    public Step cartBay(double x,double z) {
        grid.checkAhead(x,z,x,z,5);
        var p=nearest(x,z,RAVAGER);
        return p==null || !cartFits(p.x,p.z)?null:new Step(p.x,64,p.z,true);
    }
    public Step cartStep(long id,double x,double z,double tx,double tz,double speed) {
        return travel(id,x,z,tx,tz,speed,RAVAGER,false);
    }

    Step step(long id,double x,double z,double tx,double tz,double speed,String role) {
        return travel(id,x,z,tx,tz,speed,shape(role),false);
    }

    /** Vanilla navigation still moves projected mobs. This only supplies their next reachable corner. */
    public Step waypoint(long id,String role,double x,double z,double tx,double tz) {
        return travel(id,x,z,tx,tz,12,shape(role),true);
    }

    /** Reuse one local road leg for a moving squad. Everyone still checks their own swept body.
     * Short approaches, doors, separate targets and every obstruction use the individual router. */
    public Step shared(long squad,long id,String role,double x,double z,double tx,double tz) {
        if (Math.hypot(tx-x,tz-z)<18) return waypoint(id,role,x,z,tx,tz);
        var lead=columns.get(squad);
        if (lead!=null && grid.tick()-lead.tick<=20 && lead.revision==grid.version()
                && Math.hypot(lead.x-x,lead.z-z)<=6 && Math.hypot(lead.tx-tx,lead.tz-tz)<=6) {
            double nx=x+lead.dx,nz=z+lead.dz;
            Body b=shape(role);
            grid.checkAhead(x,z,nx,nz,b.radius);
            if (grid.clear(x,z,nx,nz,b.radius,b.height)) return new Step(nx,floor(nx,nz),nz,false);
        }
        var next=waypoint(id,role,x,z,tx,tz);
        if (Math.hypot(next.x-x,next.z-z)>4)
            columns.put(squad,new Leg(grid.tick(),grid.version(),x,z,tx,tz,next.x-x,next.z-z));
        return next;
    }

    private Step waitAt(double x,double z) { return new Step(x,floor(x,z),z,false); }
    /** A live mob can brush a thin shutter or be pushed over a trench lip. Back out
     * towards the centre of its own tile, or through the nearest face only. Never
     * search through a wall for a free destination on the other side. */
    private Step backOut(double x,double z,double speed,Body b) {
        if(b!=WALKER)return waitAt(x,z);
        double u=Math.floor(x)+.5,v=Math.floor(z)+.5;
        if(!grid.fits(u,v,b.radius,b.height)) {
            double dx=x-u,dz=z-v;
            if(Math.max(Math.abs(dx),Math.abs(dz))<.15)return waitAt(x,z);
            if(Math.abs(dx)>Math.abs(dz))u+=Math.signum(dx);
            else v+=Math.signum(dz);
            grid.checkAhead(x,z,u,v,b.radius);
            if(!grid.fits(u,v,b.radius,b.height))return waitAt(x,z);
        }
        double fraction=Math.min(1,speed/Math.hypot(u-x,v-z));
        return new Step(x+(u-x)*fraction,floor(u,v),z+(v-z)*fraction,false);
    }
    private Step travel(long id,double x,double z,double tx,double tz,double speed,Body b,boolean local) {
        if (!(speed>0) || !Double.isFinite(speed) || !Double.isFinite(tx) || !Double.isFinite(tz)
                || !(x>0 && z>0 && x<grid.width && z<grid.length)) return waitAt(x,z);
        tx=Math.clamp(tx,1,grid.width-1);
        tz=Math.clamp(tz,1,grid.length-1);
        grid.checkAhead(x,z,x,z,b.radius);
        if (!grid.fits(x,z,b.radius,b.height)) {
            paths.remove(id);
            return backOut(x,z,speed,b);
        }
        Path path=paths.get(id);
        // A leader running several sectors away can move every tick. Retain the current corner
        // for sub-block target drift until the mover is close enough to require the exact destination.
        boolean retarget=path!=null && (path.tx!=tx || path.tz!=tz)
                && (Math.hypot(path.tx-tx,path.tz-tz)>1.5 || Math.hypot(tx-x,tz-z)<speed+3
                || path.cursor>=path.steps.size());
        if (path==null || path.body!=b || path.version!=grid.version() || retarget
                || Math.abs(path.lastX-x)>5 || Math.abs(path.lastZ-z)>5) {
            if (grid.tick()>0 && expanded>=FRAME_LIMIT) return waitAt(x,z);
            path=plan(id,x,z,tx,tz,b);
            paths.put(id,path);
        }
        path.used=grid.tick();
        path.lastX=x;
        path.lastZ=z;
        while (path.cursor<path.steps.size()) {
            Point next=path.steps.get(path.cursor);
            double distance=next.distance(x,z);
            if (distance<1e-6) { path.cursor++;continue; }
            if (local && distance<=1.15 && path.cursor+1<path.steps.size()) {
                Point after=path.steps.get(path.cursor+1);
                if (grid.clear(x,z,after.x,after.z,b.radius,b.height)) {path.cursor++;continue;}
                // Vanilla steering may stop a few centimetres shy of an apex.
                // Aim a short distance along the next leg only if that entire sweep
                // is collision-free. This does not allow skipping a narrow turn.
                if(distance<.10) {
                    double span=next.distance(after.x,after.z);
                    for(double look=.7;look>.1 && span>look;look*=.5) {
                        double px=next.x+(after.x-next.x)*look/span,pz=next.z+(after.z-next.z)*look/span;
                        if(grid.clear(x,z,px,pz,b.radius,b.height)) {
                            next=new Point(px,pz);
                            path.steps.set(path.cursor,next);
                            distance=next.distance(x,z);
                            break;
                        }
                    }
                }
            }
            double fraction=Math.min(1,speed/distance);
            double nx=x+(next.x-x)*fraction,nz=z+(next.z-z)*fraction;
            grid.checkAhead(x,z,nx,nz,b.radius);
            if (path.version!=grid.version() || !grid.clear(x,z,nx,nz,b.radius,b.height)) {
                paths.remove(id);
                return waitAt(x,z);
            }
            boolean arrived=path.complete && path.cursor+1==path.steps.size() && distance<=speed;
            return new Step(nx,floor(nx,nz),nz,arrived);
        }
        if ((!path.steps.isEmpty() && path.steps.getLast().distance(x,z)>.25)
                || !path.complete && Math.floorMod(id+grid.tick(),100)==0) paths.remove(id);
        return new Step(x,floor(x,z),z,path.complete);
    }

    private Path plan(long id,double x,double z,double tx,double tz,Body b) {
        Path path=new Path(tx,tz,grid.version(),b);
        Point start=new Point(x,z),goal=nearest(tx,tz,b);
        if (goal==null) return path;
        double lane=Math.floorMod(id,5)-2+.5;
        int side=Double.compare(z,grid.river+.5);
        var legs=new ArrayList<Point>();
        if (side*(tz-grid.river-.5)<0) {
            int gate=grid.open()?grid.bridge:grid.ford;
            int distance=grid.open()?grid.bank+4:Math.abs(grid.river-grid.map.point(side>0?"westB":"westA").z());
            double entry=grid.river+.5+side*distance;
            double exit=grid.river+.5-side*distance;
            if (Math.abs(z-grid.river-.5)>grid.bank+1) {
                if (!grid.open() && Math.abs(z-grid.river-.5)>distance+40 && Grid.lane((int)x,grid.width)>0)
                    legs.add(new Point(grid.bridge+lane,entry));
                legs.add(new Point(gate+lane,entry));
            }
            if (Math.abs(tz-grid.river-.5)>grid.bank+1) {
                legs.add(new Point(gate+lane,exit));
                if (!grid.open() && Math.abs(tz-grid.river-.5)>distance+40 && Grid.lane((int)tx,grid.width)>0)
                    legs.add(new Point(grid.bridge+lane,exit));
            }
        }
        // Aim at the open gate before entering a fortress from a flank. This also keeps
        // a search starting far outside from spending its budget on the solid side wall.
        for (String idOfFort : List.of("fort","citadel","arsenal")) {
            var fort=grid.map.points().get(idOfFort);
            if (fort==null || Math.abs(tx-fort.x())>=40 || Math.abs(tz-fort.z())>=34) continue;
            if (Math.abs(x-fort.x())<40 && Math.abs(z-fort.z())<34) continue;
            double approach=z>=fort.z()?1:-1;
            legs.add(new Point(fort.x()+lane,fort.z()+.5+approach*40));
            legs.add(new Point(fort.x()+lane,fort.z()+.5+approach*28));
        }
        legs.add(goal);
        for (Point leg : legs) {
            if (start.distance(leg.x,leg.z)>180 && Math.abs(start.z-leg.z)>160 && Math.abs(start.x-leg.x)>10) {
                // Use the reserved long road between gates, keeping A* local to buildings and junctions.
                double sign=Math.signum(leg.z-start.z);
                int startLane=Grid.lane((int)start.x,grid.width);
                boolean flank=grid.map.sectors()>0 && startLane!=1
                        && Grid.lane((int)leg.x,grid.width)==startLane
                        && (start.z-grid.river)*(leg.z-grid.river)>0;
                double corridor=flank?Grid.laneX(startLane,grid.width):grid.bridge;
                for (double v:new double[]{start.z+sign*64,leg.z-sign*64}) {
                    Point guide=new Point(corridor+lane,v);
                    if (Math.abs(v-grid.river)<grid.bank+2 || !grid.fits(guide.x,v,b.radius,b.height)) continue;
                    if (!segment(path,start,guide)) return path;
                    start=guide;
                }
            }
            if (!segment(path,start,leg)) return path;
            start=leg;
        }
        path.complete=true;
        return path;
    }

    private Point nearest(double x,double z,Body b) {
        if (grid.fits(x,z,b.radius,b.height)) return new Point(x,z);
        Point chosen=null;
        double best=Double.POSITIVE_INFINITY;
        for (int v=(int)z-4;v<=(int)z+4;v++) for (int u=(int)x-4;u<=(int)x+4;u++) {
            double dist=Math.hypot(u+.5-x,v+.5-z);
            if (dist<best && grid.fits(u+.5,v+.5,b.radius,b.height)) {
                chosen=new Point(u+.5,v+.5);
                best=dist;
            }
        }
        return chosen;
    }

    private static final Comparator<Node> ORDER=Comparator
        .comparingInt((Node n) -> n.cost*5+n.remaining*6)
        .thenComparingInt(Node::remaining).thenComparingInt(Node::z).thenComparingInt(Node::x);
    private static int estimate(int x,int z,int tx,int tz) {
        int dx=Math.abs(tx-x),dz=Math.abs(tz-z);
        return 10*Math.max(dx,dz)+4*Math.min(dx,dz);
    }

    /** Bounded weighted A*. An unreachable target leads to the nearest reached edge, never a warp. */
    private boolean segment(Path path,Point start,Point end) {
        Body b=path.body;
        if (grid.clear(start.x,start.z,end.x,end.z,b.radius,b.height)) {
            path.steps.add(end);
            return true;
        }
        int x=(int)start.x,z=(int)start.z,tx=(int)end.x,tz=(int)end.z;
        var open=new PriorityQueue<Node>(ORDER);
        var costs=new HashMap<Integer,Integer>();
        Node best=new Node(x,z,0,estimate(x,z,tx,tz),null);
        open.add(best);
        costs.put(z*grid.width+x,0);
        int limit=grid.tick()==0 ? expanded+SEARCH_LIMIT : Math.min(FRAME_LIMIT,expanded+SEARCH_LIMIT);
        while (!open.isEmpty() && expanded<limit) {
            Node n=open.remove();
            if (costs.get(n.z*grid.width+n.x)<n.cost) continue;
            expanded++;
            if (n.remaining<best.remaining) best=n;
            if (n.remaining==0) break;
            for (int dz=-1;dz<=1;dz++) for (int dx=-1;dx<=1;dx++) {
                if (dx==0 && dz==0) continue;
                int u=n.x+dx,v=n.z+dz,index=v*grid.width+u;
                int proposed=n.cost+(dx!=0 && dz!=0 ? 14 : 10);
                if (costs.getOrDefault(index,Integer.MAX_VALUE)<=proposed
                        || !grid.clear(n.x+.5,n.z+.5,u+.5,v+.5,b.radius,b.height)) continue;
                costs.put(index,proposed);
                open.add(new Node(u,v,proposed,estimate(u,v,tx,tz),n));
            }
        }
        var reverse=new ArrayList<Point>();
        for (Node n=best;n!=null;n=n.parent) reverse.add(new Point(n.x+.5,n.z+.5));
        Collections.reverse(reverse);
        if (best.remaining==0) reverse.add(end);
        // Bound smoothing lookahead. Testing every prefix of a long straight road is quadratic.
        Point anchor=start;
        for (int i=0;i<reverse.size();) {
            int until=i-1;
            int horizon=Math.min(reverse.size(),i+24);
            for (int j=i;j<horizon;j++) {
                Point q=reverse.get(j);
                if (!grid.clear(anchor.x,anchor.z,q.x,q.z,b.radius,b.height)) break;
                until=j;
            }
            if (until<i) return false;
            anchor=reverse.get(until);
            path.steps.add(anchor);
            i=until+1;
        }
        return best.remaining==0;
    }
}
