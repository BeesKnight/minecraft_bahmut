package ru.lastbahmut.simulation;

import ru.lastbahmut.maps.Grid;
import ru.lastbahmut.campaign.Winter;
import ru.lastbahmut.maps.MapPlan;
import ru.lastbahmut.maps.TerrainText;
import ru.lastbahmut.maps.routing.Routing;
import ru.lastbahmut.siege.BattleDamage;
import ru.lastbahmut.military.Army.Fighter;
import java.util.Collection;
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

    /** Block state at a loaded coordinate: -1 unknown, 0 passable, 1 collision, 2 solid support, 3 ladder. */
    @FunctionalInterface public interface Probe3D { int block(int x,int y,int z); }
    public record Hit(double x,double y,double z,double fraction) {}
    private record Point(double x,int y,double z) {
        double distance(double px,double pz) { return Math.hypot(x-px,z-pz); }
    }
    private record Node(int x,int y,int z,int cost,int remaining,Node parent) {}
    private record Body(double radius,int height) {}
    // Match entity half-widths. An extra clearance margin would strand actors pushed against a wall.
    private static final Body WALKER=new Body(.30,2), SPIDER=new Body(.70,2), RAVAGER=new Body(.975,3);
    private static final int SEARCH_LIMIT=6000, FRAME_LIMIT=18000, LONG_PLANS=16;

    private static final class Path {
        final List<Point> steps=new ArrayList<>();
        final double tx,tz;
        final int version,ty;
        final Body body;
        int cursor,used;
        boolean complete;
        double lastX,lastZ;
        int lastY;
        Path(double tx,int ty,double tz,int version,Body body) {
            this.ty=ty;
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
    private int expanded,planned,deferred,longPlans;
    private long searchNanos;
    public record Stats(int plans,int expanded,int deferred,long searchNanos) {}
    /** Per-tick counters, reset by advance. Waiting on the budget is not an obstacle. */
    public Stats stats() {return new Stats(planned,expanded,deferred,searchNanos);}
    private final Map<Long,Integer> waitingSince=new LinkedHashMap<>();
    private final Set<Long> reserved=new java.util.HashSet<>();

    /** The army owns serialised heights. The platform updates them directly while a mob is live. */
    public interface Elevation {
        double feet(Fighter fighter);
        double target(Fighter fighter);
        void moved(Fighter fighter,double feet);
    }
    private Elevation elevation;
    private final Map<Fighter,Double> progressY=new java.util.WeakHashMap<>();
    public void elevation(Elevation source) { elevation=source; }
    double feet(Fighter fighter) {
        return elevation==null?floor(fighter.x,fighter.z):elevation.feet(fighter);
    }
    double target(Fighter fighter) {
        return elevation==null?0:elevation.target(fighter);
    }
    void moved(Fighter fighter,double y) {
        if(elevation!=null)elevation.moved(fighter,y);
    }
    /** Also update a stationary fighter after a collapse. A live actor falls in Minecraft. */
    void settle(Fighter f) {
        if(elevation==null || f.local)return;
        double feet=feet(f);
        int y=(int)Math.round(feet);
        Body body=shape(f.role);
        if(grid.fits(f.x,y,f.z,body.radius,body.height)) {
            // Actors adds the thin carpet offset on projection. Do not retain it a second time.
            if(feet!=y && Math.abs(feet-y)<=.125
                    && !grid.climb((int)f.x,(int)Math.floor(feet),(int)f.z,(int)Math.ceil(feet),body.height))
                moved(f,y);
            return;
        }
        int next=adjustFloor(f.x,y,f.z,body);
        if(next!=0) {
            paths.remove(f.id);
            moved(f,next);
        }
    }

    private int adjustFloor(double x,int y,double z,Body body) {
        int near=grid.near((int)x,y,(int)z,body.height);
        if(near!=0 && near!=y && grid.fits(x,near,z,body.radius,body.height))return near;
        return grid.canDrop(x,y,z,body.radius,body.height)?y-1:0;
    }

    private List<BattleDamage.Cloud> clouds;
    public void clouds(List<BattleDamage.Cloud> current) { clouds=List.copyOf(current); }
    List<BattleDamage.Cloud> clouds() { return clouds; }
    private final Routing routing;
    public Navigation(BattleMap map) {
        grid=new WalkGrid(map);
        routing=new Routing(this);
    }
    public Routing routing() { return routing; }
    public BattleMap map() { return grid.map; }
    public int revision() { return grid.version(); }
    /** Changed persistent columns since the previous supply update, indexed by z * width + x. */
    public java.util.BitSet takeChangedColumns() { return grid.takeChangedColumns(); }
    private Winter.Mode weather=Winter.Mode.DYNAMIC;
    void weather(Winter.Mode mode) {
        if(weather==mode)return;
        weather=java.util.Objects.requireNonNull(mode);
        grid.invalidate();
    }
    public Winter.Mode weatherMode() { return weather; }
    /** Replace a complete source, e.g. roads, without discarding changes from other systems. */
    public void changes(String source,Collection<MapPlan.Change> cells) { grid.changes(source,cells); }
    public MapPlan.Tile tileAt(int x,int y,int z) { return grid.tileAt(x,y,z); }
    public int floor(double x,double y,double z) {
        return grid.near((int)Math.floor(x),(int)Math.round(y),(int)Math.floor(z),2);
    }
    public enum Blockage { NONE, BOUNDS, MISSING_BRIDGE, WATER, ICE, NO_SUPPORT, STEP, SLOPE, CLEARANCE }
    public record Support(int feet,MapPlan.Tile surface,Blockage blockage,int revision) {
        public boolean passable(){return blockage==Blockage.NONE;}
    }

    /** Explain one adjacent step to an order preview. Uses the same footprint and slope as Routing.
     * Coordinates describe the previous foot position and the requested XZ on the next column. */
    public Support support(double x,double y,double z,double tx,double tz,Routing.Profile profile) {
        int u=(int)Math.floor(tx),v=(int)Math.floor(tz);
        if(!(x>0 && x<grid.width && z>0 && z<grid.length && tx>0 && tx<grid.width
                && tz>0 && tz<grid.length && y>0 && y<104 && Math.abs(x-tx)<=1 && Math.abs(z-tz)<=1))
            return new Support(0,MapPlan.Tile.BARRIER,Blockage.BOUNDS,revision());
        if(grid.closed(u,v)) {
            MapPlan.Tile tile=tileAt(u,map().point("bridge").y()-2,v);
            Blockage reason=!grid.open() && Math.abs(u-grid.bridge)<=grid.deck?Blockage.MISSING_BRIDGE:
                    tile==MapPlan.Tile.WATER?Blockage.WATER:tile==MapPlan.Tile.PACKED_ICE?Blockage.ICE:Blockage.CLEARANCE;
            return new Support(0,tile,reason,revision());
        }
        int feet=floor(tx,y,tz);
        if(feet==0) {
            int ground=grid.floor(u,v);
            return new Support(0,tileAt(u,(ground==0?map().feet(u,v):ground)-1,v),
                    ground==0?Blockage.NO_SUPPORT:Blockage.STEP,revision());
        }
        double rise=Math.abs(feet-y),radius=Math.max(profile.width(),profile.length())/2;
        Blockage reason=rise>profile.step()?Blockage.STEP:
                rise>profile.slope()*Math.hypot(tx-x,tz-z)?Blockage.SLOPE:
                !clear(x,y,z,tx,feet,tz,radius,profile.height())?Blockage.CLEARANCE:Blockage.NONE;
        return new Support(feet,tileAt(u,feet-1,v),reason,revision());
    }
    public boolean fits(double x,double y,double z,double radius,int height) {
        return y==Math.rint(y) && grid.fits(x,(int)y,z,radius,height);
    }
    public boolean clear(double x,double y,double z,double tx,double ty,double tz,double radius,int height) {
        return ty>0 && y==Math.rint(y) && grid.clear(x,(int)y,z,tx,ty,tz,radius,height);
    }
    public void checkAhead(double x,double z,double tx,double tz,double radius) {
        grid.checkAhead(x,z,tx,tz,radius);
    }
    /** Both endpoints are absolute eye/impact coordinates, not ground positions. Null means unobstructed. */
    public Hit hit(double x,double y,double z,double tx,double ty,double tz) {
        return grid.hit(x,y,z,tx,ty,tz);
    }
    public boolean visible(double x,double y,double z,double tx,double ty,double tz) {
        return hit(x,y,z,tx,ty,tz)==null;
    }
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
    public void yardGunRemoved(boolean removed) {
        changes("yardGun", removed ? MapPlan.yardGunChanges(map()).stream()
                .map(c -> new MapPlan.Change(c.x(), c.y(), c.z(), c.after())).toList() : List.of());
    }
    public boolean bridgeOpen() { return grid.open(); }
    public void cityGate(boolean open) { grid.cityGate(open); }
    public void probe(Probe probe) { grid.probe(probe,null); }
    public void probe3d(Probe3D probe) { grid.probe(null,probe); }
    public void advance() {
        routing.advance();
        expanded=planned=deferred=longPlans=0;
        searchNanos=0;
        // Oldest deferred journeys get first choice even if the whole front changes every tick.
        reserved.clear();
        if(!waitingSince.isEmpty()) {
            waitingSince.values().removeIf(t->t<grid.tick());
            for(long id:waitingSince.keySet()) {
                reserved.add(id);
                if(reserved.size()==LONG_PLANS)break;
            }
        }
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
        String key=haltKey(f);
        return key.isEmpty()?key:TerrainText.ru(key);
    }
    public String haltKey(ru.lastbahmut.military.Army.Fighter f) {
        if(f.stationary<60 || atTarget(f)) return "";
        if(waitingSince.containsKey(f.id))return "";
        Body b=shape(f.role);
        int y=(int)Math.round(feet(f));
        if(grid.besideWall(f.x,y,f.z)) return "lastbahmut.01.halt.wall";
        var path=paths.get(f.id);
        if(path!=null && !path.complete && path.cursor>=path.steps.size()
                || !grid.fits(f.x,y,f.z,b.radius,b.height)
                || !grid.fits(f.targetX,(int)(target(f)==0?floor(f.targetX,f.targetZ):target(f)),f.targetZ,b.radius,b.height))
            return "lastbahmut.01.halt.path";
        return "lastbahmut.01.halt.stalled";
    }

    private boolean atTarget(Fighter f) {
        return f.distance2(f.targetX,f.targetZ)<=2.25 && (target(f)==0 || Math.abs(target(f)-feet(f))<1);
    }
    void observe(Fighter f) {
        double y=feet(f);
        Double previous=progressY.get(f);
        if(previous==null || atTarget(f) || f.distance2(f.progressX,f.progressZ)+(y-previous)*(y-previous)>.36) {
            progressY.put(f,y);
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
            waypoint(lead.id,lead.role,lead.x,feet(lead),lead.z,lead.targetX,target(lead),lead.targetZ);
            path=paths.get(lead.id);
        }
        // A frame budget exhausted by another squad is not evidence that the route is blocked.
        return path==null || path.version!=grid.version() || expanded>=FRAME_LIMIT || waitingSince.containsKey(lead.id)
                || path.complete && path.cursor<path.steps.size();
    }

    public boolean intersects(List<Blueprint.Cell> cells,String role,double x,double z) {
        int y=grid.floor((int)x,(int)z);
        if (y==0 && grid.inside((int)x,(int)z)) y=grid.map.feet((int)x,(int)z);
        return intersects(cells,role,x,y,z);
    }
    public boolean intersects(List<Blueprint.Cell> cells,String role,double x,double y,double z) {
        Body body=shape(role);
        for (var c:cells) {
            if (c.y()+1<=y || c.y()>=y+body.height || c.tile().passable()) continue;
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
        return canProject("ravager",x,z);
    }
    public Step cartBay(double x,double z) {
        grid.checkAhead(x,z,x,z,5);
        var p=nearest(x,z,RAVAGER);
        return p==null || !cartFits(p.x,p.z)?null:new Step(p.x,p.y,p.z,true);
    }
    public Step cartStep(long id,double x,double z,double tx,double tz,double speed) {
        if(!(speed>0 && Double.isFinite(speed)))return waitAt(x,z);
        var p=routing.step(id,x,z,tx,tz,Routing.Profile.wagon(speed,speed/2));
        return new Step(p.x(),p.y(),p.z(),routing.cartTicks(id)==0);
    }
    public double cartTicks(long id) { return routing.cartTicks(id); }
    public Step step(long id,double x,double y,double z,double tx,double ty,double tz,double speed,String role) {
        if(!Double.isFinite(ty) || !Double.isFinite(y))return new Step(x,y,z,false);
        return travel(id,x,y,z,tx,(int)Math.round(ty),tz,speed,shape(role),false);
    }
    public Step waypoint(long id,String role,double x,double y,double z,double tx,double ty,double tz) {
        if(!Double.isFinite(ty) || !Double.isFinite(y))return new Step(x,y,z,false);
        return travel(id,x,y,z,tx,(int)Math.round(ty),tz,12,shape(role),true);
    }
    public boolean canProject(String role,double x,double y,double z) {
        Body b=shape(role);
        grid.checkAhead(x,z,x,z,b.radius,(int)y);
        if(y==Math.rint(y))return fits(x,y,z,b.radius,b.height);
        // A saved ladder pose can be between rungs. Do not accept arbitrary
        // fractional Y on a roof, in the air or inside a low ceiling.
        int lower=(int)Math.floor(y);
        return b.radius<=.5 && grid.climb((int)x,lower,(int)z,lower+1,b.height)
                && grid.fits(x,lower,z,b.radius,b.height) && grid.fits(x,lower+1,z,b.radius,b.height);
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
        return travel(id,x,floor(x,z),z,tx,0,tz,speed,b,local);
    }
    private Step travel(long id,double x,double feet,double z,double tx,int ty,double tz,double speed,Body b,boolean local) {
        int y=(int)Math.round(feet);
        Step waiting=new Step(x,feet,z,false);
        if (!(speed>0) || !Double.isFinite(speed) || !Double.isFinite(tx) || !Double.isFinite(tz)
                || !(x>0 && z>0 && x<grid.width && z<grid.length)) return waiting;
        tx=Math.clamp(tx,1,grid.width-1);
        tz=Math.clamp(tz,1,grid.length-1);
        grid.checkAhead(x,z,x,z,b.radius,y);
        if (!grid.fits(x,y,z,b.radius,b.height)) {
            paths.remove(id);
            int support=adjustFloor(x,y,z,b);
            if(support!=0)return new Step(x,support,z,false);
            // Backing away from a thin object at street level cannot take a unit
            // from a gallery or a destroyed bridge to a different layer.
            if(ty!=0 || grid.closed((int)x,(int)z))return waiting;
            Step escape=backOut(x,z,speed,b);
            return y!=0 && Math.abs(escape.y-y)>1?waiting:escape;
        }
        Path path=paths.get(id);
        // A leader running several sectors away can move every tick. Retain the current corner
        // for sub-block target drift until the mover is close enough to require the exact destination.
        boolean retarget=path!=null && (path.tx!=tx || path.tz!=tz)
                && (Math.hypot(path.tx-tx,path.tz-tz)>1.5 || Math.hypot(tx-x,tz-z)<speed+3
                || path.cursor>=path.steps.size());
        if (path==null || path.body!=b || path.version!=grid.version() || path.ty!=ty || retarget
                || Math.abs(path.lastX-x)>5 || Math.abs(path.lastZ-z)>5 || Math.abs(path.lastY-y)>1) {
            boolean distant=Math.max(Math.abs(x-tx),Math.abs(z-tz))>32;
            reserved.remove(id);
            if(grid.tick()>0 && (expanded>=FRAME_LIMIT || distant && longPlans+reserved.size()>=LONG_PLANS)) {
                deferred++;
                waitingSince.put(id,grid.tick());
                return waiting;
            }
            if(distant)longPlans++;
            long start=System.nanoTime();
            path=plan(id,x,y,z,tx,ty,tz,b);
            searchNanos+=System.nanoTime()-start;
            planned++;
            paths.put(id,path);
        }
        if(!waitingSince.isEmpty())waitingSince.remove(id);
        path.used=grid.tick();
        path.lastX=x;
        path.lastY=y;
        path.lastZ=z;
        while (path.cursor<path.steps.size()) {
            Point next=path.steps.get(path.cursor);
            double distance=next.distance(x,z);
            if (distance<1e-6) {
                if(Math.abs(next.y-feet)<1e-6){path.cursor++;continue;}
                int from=next.y>feet?(int)Math.floor(feet):(int)Math.ceil(feet);
                // Replanning from a saved 64.7 can produce a path starting at 65
                // with waypoint 66. Finish the current rung before moving on.
                int rung=from+Integer.signum(next.y-from);
                if(b.radius>.5 || !grid.climb((int)x,from,(int)z,rung,b.height)
                        || !grid.fits(x,rung,z,b.radius,b.height)) {
                    paths.remove(id);
                    return waiting;
                }
                double dy=Math.clamp(rung-feet,-speed,speed);
                return new Step(x,feet+dy,z,path.complete && path.cursor+1==path.steps.size() && feet+dy==next.y);
            }
            if (local && distance<=1.15 && path.cursor+1<path.steps.size()) {
                Point after=path.steps.get(path.cursor+1);
                if (grid.walk(x,y,z,after.x,after.z,b.radius,b.height)==after.y) {path.cursor++;continue;}
                // Vanilla steering may stop a few centimetres shy of an apex.
                // Aim a short distance along the next leg only if that entire sweep
                // is collision-free. This does not allow skipping a narrow turn.
                if(distance<.10) {
                    double span=next.distance(after.x,after.z);
                    for(double look=.7;look>.1 && span>look;look*=.5) {
                        double px=next.x+(after.x-next.x)*look/span,pz=next.z+(after.z-next.z)*look/span;
                        int h=grid.walk(x,y,z,px,pz,b.radius,b.height);
                        if(h!=0) {
                            next=new Point(px,h,pz);
                            path.steps.set(path.cursor,next);
                            distance=next.distance(x,z);
                            break;
                        }
                    }
                }
            }
            double fraction=Math.min(1,speed/distance);
            double nx=x+(next.x-x)*fraction,nz=z+(next.z-z)*fraction;
            grid.checkAhead(x,z,nx,nz,b.radius,y);
            int ny=grid.walk(x,y,z,nx,nz,b.radius,b.height);
            if (path.version!=grid.version() || ny==0 || fraction==1 && ny!=next.y) {
                paths.remove(id);
                return waiting;
            }
            boolean arrived=path.complete && path.cursor+1==path.steps.size() && distance<=speed;
            return new Step(nx,ny,nz,arrived);
        }
        if ((!path.steps.isEmpty() && path.steps.getLast().distance(x,z)>.25)
                || !path.complete && Math.floorMod(id+grid.tick(),100)==0) paths.remove(id);
        return new Step(x,feet,z,path.complete && (ty==0 || feet==ty));
    }

    private Point ground(double x,double z) { return new Point(x,(int)floor(x,z),z); }
    private Path plan(long id,double x,int y,double z,double tx,int ty,double tz,Body b) {
        Path path=new Path(tx,ty,tz,grid.version(),b);
        Point start=new Point(x,y,z);
        Point goal=ty==0?nearest(tx,tz,b):grid.fits(tx,ty,tz,b.radius,b.height)?new Point(tx,ty,tz):null;
        if (goal==null) return path;
        double lane=Math.floorMod(id,5)-2+.5;
        int side=Double.compare(z,grid.river+.5);
        var legs=new ArrayList<Point>();
        if (side*(tz-grid.river-.5)<0) {
            int gate=grid.open()?grid.bridge:grid.ford;
            int distance=grid.open()?grid.bank+4:Math.abs(grid.river-grid.map.point(side>0?"westB":"westA").z());
            double entry=grid.river+.5+side*distance;
            double exit=grid.river+.5-side*distance;
            // A replan inside the approach must not turn a unit back towards a waypoint
            // it has already passed, for example on the first tick after a reload.
            boolean onApproach=side*(z-entry)<=0 && Math.abs(x-gate-lane)<.5;
            if (!onApproach && Math.abs(z-grid.river-.5)>grid.bank+1) {
                if (!grid.open() && Math.abs(z-grid.river-.5)>distance+40 && Grid.lane((int)x,grid.width)>0)
                    legs.add(ground(grid.bridge+lane,entry));
                legs.add(ground(gate+lane,entry));
            }
            if (Math.abs(tz-grid.river-.5)>grid.bank+1) {
                legs.add(ground(gate+lane,exit));
                if (!grid.open() && Math.abs(tz-grid.river-.5)>distance+40 && Grid.lane((int)tx,grid.width)>0)
                    legs.add(ground(grid.bridge+lane,exit));
            }
        }
        // Aim at the open gate before entering a fortress from a flank. This also keeps
        // a search starting far outside from spending its budget on the solid side wall.
        for (String idOfFort : List.of("fort","citadel","arsenal")) {
            var fort=grid.map.points().get(idOfFort);
            if (fort==null || Math.abs(tx-fort.x())>=40 || Math.abs(tz-fort.z())>=34) continue;
            if (Math.abs(x-fort.x())<40 && Math.abs(z-fort.z())<34) continue;
            double approach=z>=fort.z()?1:-1;
            legs.add(ground(fort.x()+lane,fort.z()+.5+approach*40));
            legs.add(ground(fort.x()+lane,fort.z()+.5+approach*28));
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
                    Point guide=ground(corridor+lane,v);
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
        if (grid.fits(x,z,b.radius,b.height)) return ground(x,z);
        Point chosen=null;
        double best=Double.POSITIVE_INFINITY;
        for (int v=(int)z-4;v<=(int)z+4;v++) for (int u=(int)x-4;u<=(int)x+4;u++) {
            double dist=Math.hypot(u+.5-x,v+.5-z);
            if (dist<best && grid.fits(u+.5,v+.5,b.radius,b.height)) {
                chosen=ground(u+.5,v+.5);
                best=dist;
            }
        }
        return chosen;
    }

    private static final Comparator<Node> ORDER=Comparator
        .comparingInt((Node n) -> n.cost*5+n.remaining*6)
        .thenComparingInt(Node::remaining).thenComparingInt(Node::z).thenComparingInt(Node::x)
        .thenComparingInt(Node::y);
    private static int estimate(int x,int y,int z,Point end) {
        int dx=Math.abs((int)end.x-x),dz=Math.abs((int)end.z-z);
        return Math.max(10*Math.abs(end.y-y),10*Math.max(dx,dz)+4*Math.min(dx,dz));
    }

    private int key(int x,int y,int z) { return (z*grid.width+x)*64+(y&63); }
    private boolean connected(Point a,Point b,Body body) {
        if(b.y==0)return false;
        if(a.x==b.x && a.z==b.z && a.y!=b.y)
            return body.radius<=.5 && grid.climb((int)a.x,a.y,(int)a.z,b.y,body.height);
        return grid.walk(a.x,a.y,a.z,b.x,b.z,body.radius,body.height)==b.y;
    }

    /** Bounded weighted A*. Layers sharing XZ are distinct nodes, including ladder rungs. */
    private boolean segment(Path path,Point start,Point end) {
        Body b=path.body;
        if(connected(start,end,b)) {
            path.steps.add(end);
            return true;
        }
        int x=(int)start.x,z=(int)start.z;
        var open=new PriorityQueue<Node>(ORDER);
        var costs=new HashMap<Integer,Integer>();
        Node best=new Node(x,start.y,z,0,estimate(x,start.y,z,end),null);
        open.add(best);
        costs.put(key(x,start.y,z),0);
        int limit=grid.tick()==0 ? expanded+SEARCH_LIMIT : Math.min(FRAME_LIMIT,expanded+SEARCH_LIMIT);
        while(!open.isEmpty() && expanded<limit) {
            Node n=open.remove();
            if(costs.get(key(n.x,n.y,n.z))<n.cost)continue;
            expanded++;
            if(n.remaining<best.remaining)best=n;
            if(n.remaining==0)break;
            for(int dz=-1;dz<=1;dz++)for(int dx=-1;dx<=1;dx++) {
                if(dx==0 && dz==0)continue;
                int u=n.x+dx,v=n.z+dz;
                int proposed=n.cost+(dx!=0 && dz!=0 ? 14 : 10);
                int y=grid.neighbour(n.x,n.y,n.z,u,v,b.radius,b.height);
                if(y==0)continue;
                int index=key(u,y,v);
                proposed+=Math.abs(n.y-y)*4;
                if(costs.getOrDefault(index,Integer.MAX_VALUE)<=proposed)continue;
                costs.put(index,proposed);
                open.add(new Node(u,y,v,proposed,estimate(u,y,v,end),n));
            }
            if(b.radius<=.5)for(int y=n.y-1;y<=n.y+1;y+=2) {
                if(!grid.climb(n.x,n.y,n.z,y,b.height))continue;
                int index=key(n.x,y,n.z),proposed=n.cost+10;
                if(costs.getOrDefault(index,Integer.MAX_VALUE)<=proposed)continue;
                costs.put(index,proposed);
                open.add(new Node(n.x,y,n.z,proposed,estimate(n.x,y,n.z,end),n));
            }
        }
        var reverse=new ArrayList<Point>();
        for(Node n=best;n!=null;n=n.parent)reverse.add(new Point(n.x+.5,n.y,n.z+.5));
        Collections.reverse(reverse);
        if(best.remaining==0)reverse.add(end);
        // Bound smoothing lookahead. Testing every prefix of a long straight road is quadratic.
        Point anchor=start;
        for(int i=0;i<reverse.size();) {
            int until=i-1;
            int horizon=Math.min(reverse.size(),i+24);
            for(int j=i;j<horizon;j++) {
                Point q=reverse.get(j);
                if(!connected(anchor,q,b))break;
                until=j;
            }
            if(until<i)return false;
            anchor=reverse.get(until);
            path.steps.add(anchor);
            i=until+1;
        }
        return best.remaining==0;
    }
}
