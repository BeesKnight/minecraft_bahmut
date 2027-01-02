package ru.lastbahmut.transport;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.function.BiPredicate;
import ru.lastbahmut.maps.BattleMap;
import ru.lastbahmut.maps.Grid;
import ru.lastbahmut.simulation.Navigation;

/** A passenger has a seat, never ownership of the vehicle or its manifest.
 * Positive ids belong to Convoys, negative ids to construction departures, zero to a personal ride. */
public final class PassengerTrip {
    public record Vehicle(long id,String title,String status,double x,double y,double z,double endX,double endZ,
                          float yaw,int boxes,double speed) {}
    public record Stop(double x,double z) {}
    public enum Result { MOVING, ARRIVED, MISSING, BLOCKED, BRIDGE, EXIT, THREAT }
    public static final double SPEED=.83;
    private static final double[] TAIL = {-1.9};
    private static final double[] FULL_LENGTH = {-1.9, 2.7, 4.3};
    private PassengerSeats seats;
    private WagonRoute.Plan plan;
    private int progress,elapsed;
    private boolean movedLastTick;
    private boolean calculating;

    public boolean calculating() { return calculating; }
    private long vehicle,pathId;
    private String title;
    private String service = "";
    private double x,y,z,safeX,safeY,safeZ,speed;
    private float yaw;
    private List<Stop> path;
    private int leg,stalled;
    private boolean leaving,detour;
    private List<Long> guards;
    private PassengerTrip() {}

    public static PassengerTrip board(Vehicle v,List<Long> escort,long pathId) {
        var r=new PassengerTrip();
        r.vehicle=v.id;
        r.seats=new PassengerSeats(v.id);
        r.pathId=pathId;
        r.title=v.title;
        r.safeX=r.x=v.x;
        r.safeY=r.y=v.y;
        r.safeZ=r.z=v.z;
        r.yaw=v.yaw;
        r.speed=v.speed;
        r.path=List.of(new Stop(v.endX,v.endZ));
        r.guards=new ArrayList<>(escort);
        return r;
    }

    /** Put the passenger on the near side of a flag, in reach of the cross-road.
     * For home and village runs use the actual gate or porch instead of the building centre. */
    public static Stop destination(BattleMap map,int x,int z,boolean battle,boolean home) {
        if(home)return new Stop(map.spawn(true).x()+.5,map.spawn(true).z()+9.5);
        int middle=map.point("bridge").x();
        if(battle) {
            if(Math.abs(x-middle)>80) x+=Integer.signum(middle-x)*55;
            else {x=middle;z-=55;}
        } else z+=10;
        return new Stop(x+.5,z+.5);
    }

    public static PassengerTrip express(BattleMap map,Navigation nav,double x,double z,Stop stop,
                                        String title,List<Long> guards,long pathId) {
        var start=nav.cartBay(x,z);
        var end=nav.cartBay(stop.x,stop.z);
        if(start==null || end==null || Math.hypot(start.x()-x,start.z()-z)>5
                || !nav.clear(x,z,start.x(),start.z()) || crossing(map,start.x(),start.z())
                || crossing(map,end.x(),end.z()))return null;
        var r=board(new Vehicle(0,title,"",start.x(),start.y(),start.z(),end.x(),end.z(),0,0,SPEED),guards,pathId);
        r.path=new ArrayList<>();
        int depth=Grid.depth(map.length());
        double road=map.point("bridge").x()+.5;
        int line=(int)(r.z/depth)*depth+depth/2;
        if(Math.abs(r.x-road)>15 && Math.abs(end.z()-r.z)>100) {
            if(Math.abs(line-r.z)>70 || Math.abs(r.x-road)<95)line=(int)r.z;
            if(Math.abs(line-r.z)>2)r.path.add(new Stop(r.x,line+.5));
            r.path.add(new Stop(road,line+.5));
        }
        if(Math.abs(end.x()-road)>25 && Math.abs(end.z()-r.z)>120)
            r.path.add(new Stop(road,end.z()));
        r.path.add(new Stop(end.x(),end.z()));
        return r;
    }

    public static PassengerTrip scheduled(BattleMap map,Navigation nav,double x,double z,PassengerRoad.Route route,
                                          String title,List<Long> guards,long pathId) {
        if(route==null)return null;
        var r=express(map,nav,x,z,route.path().getLast(),title,guards,pathId);
        if(r==null)return null;
        var destination=r.destination();
        r.path=new ArrayList<>(route.path());
        r.path.set(r.path.size()-1,destination);
        r.detour=route.ford();
        if(route.plan()!=null) {
            if(Math.hypot(x-r.x,z-r.z)>1e-5 || !destination.equals(route.path().getLast()))return null;
            r.install(route.plan());
            // The coach is already facing the first stretch when passengers climb aboard.
            for (var point : r.path) {
                if (Math.hypot(point.x - x, point.z - z) <= .0001) continue;
                r.yaw = heading(x, z, point.x, point.z);
                break;
            }
        }
        return r;
    }

    public static boolean crossing(BattleMap map,double x,double z) {
        return Math.abs(z-map.point("bridge").z()-.5)<=map.riverRadius()+4;
    }
    static List<Stop> bypass(BattleMap map,boolean southbound) {
        var first=map.point(southbound?"westA":"westB");
        var second=map.point(southbound?"westB":"westA");
        double road=map.point("bridge").x()+.5;
        return List.of(new Stop(road,first.z()+.5),new Stop(first.x()+.5,first.z()+.5),
                new Stop(second.x()+.5,second.z()+.5),new Stop(road,second.z()+.5));
    }
    public long id(){return pathId;}
    public PassengerSeats seats(){return seats;}
    public boolean occupied(int slot){return seats.occupied(slot);}
    /** The coach seats seven plus the driver. An escort retains its physical seats. */
    public int freeSeats() {
        return vehicle == 0 && !ambulance() ? Math.min(seats.free(), Math.max(0, 7 - guards.size() - seats.size()))
                : seats.free();
    }

    public boolean canBoard() {
        return !leaving && freeSeats() > 0 && (vehicle != 0 || !ambulance());
    }
    public int occupants(){return seats.size();}
    public boolean ambulance(){return seats.owner()==PassengerSeats.Owner.MEDICAL;}
    public boolean stopped(){return !movedLastTick;}
    public boolean stopped(long tick) {
        return stopped() && (!seats.manual() || seats.throttle(tick) == 0 && seats.turn(tick) == 0);
    }
    public long vehicle(){return vehicle;}
    private void install(WagonRoute.Plan route) {
        calculating=false;
        plan=route;
        path=route.path();
        elapsed=progress=leg=0;
    }
    public boolean reroute(WagonRoute.Plan replacement) {
        if(vehicle!=0 || replacement==null || !replacement.legs().getLast().end().stop().equals(destination()))
            return false;
        double u=x,v=z;
        for(var segment:replacement.legs()) {
            if(Math.hypot(segment.end().x()-u,segment.end().z()-v)>segment.ticks()*SPEED+1e-6)return false;
            u=segment.end().x();
            v=segment.end().z();
        }
        install(replacement);
        return true;
    }
    public boolean outdated(WagonRoute terrain) {
        return terrain!=null && !seats.manual() && vehicle==0 && (plan==null || plan.revision()!=terrain.revision());
    }
    private void invalidateRoute() {
        var end=destination();
        plan=null;
        path=new ArrayList<>(List.of(end));
        leg=progress=elapsed=0;
        detour=false;
    }
    public int remainingTicks(long tick) {
        if(calculating)return -1;
        if(plan!=null)return plan.ticks()-elapsed;
        int delay=vehicle==0?PassWeather.delay(tick,x,z,path,leg):0;
        return (int)Math.ceil(distanceLeft()/speed)+delay;
    }
    private double distanceLeft() {
        double distance=0,u=x,v=z;
        for(int i=leg;i<path.size();i++) {
            var next=path.get(i);
            distance+=Math.hypot(next.x-u,next.z-v);
            u=next.x;v=next.z;
        }
        return distance;
    }
    public String title(){return title;}
    public String service(){return service;}
    public void service(String action){
        if(!action.matches("ride (home|front -?[0-9]+|return [0-9]+|squad [0-9]+ -?[0-9]+|aid [A-Za-z0-9_]+ [A-Za-z0-9-]+( court| gate)?)"))
            throw new IllegalArgumentException("Invalid ride service");
        service=action;
    }
    public double x(){return x;}
    public double y(){return y;}
    public double z(){return z;}
    public double safeX(){return safeX;}
    public double safeY(){return safeY;}
    public double safeZ(){return safeZ;}
    public float yaw(){return yaw;}
    private static float heading(double x, double z, double nextX, double nextZ) {
        return (float)Math.toDegrees(Math.atan2(x - nextX, nextZ - z));
    }
    public Stop bench(){return bench(x,z,yaw);}
    private static Stop bench(double x,double z,float yaw) {
        double angle=Math.toRadians(yaw);
        return new Stop(x-Math.sin(angle)*1.24,z+Math.cos(angle)*1.24);
    }
    public Stop destination(){return path.getLast();}
    public List<Long> guards(){return guards;}
    public boolean leaving(){return leaving;}
    public boolean detour(){return detour;}
    public void leave(){leaving=true;}
    public int remaining() {
        return (int)Math.ceil(distanceLeft());
    }
    public int seconds(){return seconds(0);}
    public int seconds(long tick) {
        int remaining = remainingTicks(tick);
        return remaining < 0 ? -1 : Math.ceilDiv(remaining,20);
    }
    public boolean slowed(long tick) {return vehicle==0 && PassWeather.slow(z,tick);}
    public String status(BattleMap map,boolean open) {
        if(leaving)return crossing(map,x,z)?"on_bank":"waiting";
        if(calculating)return "calculating";
        if(stalled>=10)return "stuck";
        double bridge=map.point("bridge").z()+.5;
        return (z-bridge)*(destination().z-bridge)<0?(open && !detour?"via_bridge":"via_ford"):
                vehicle==0?"coach":"lift";
    }

    /** Follow each particular dispatch without altering its timing, even on a manual exit. */
    public Result advance(BattleMap map,Navigation nav,boolean open,Vehicle live) {
        return advance(map,nav,open,live,(x,z)->true);
    }

    public Result advance(BattleMap map,Navigation nav,boolean open,Vehicle live,BiPredicate<Double,Double> passable) {
        return advance(map,nav,open,live,passable,(x,z)->true);
    }

    public Result advance(BattleMap map,Navigation nav,boolean open,Vehicle live,BiPredicate<Double,Double> passable,
                          BiPredicate<Double,Double> safeRoad) {
        return advance(map,nav,open,live,passable,safeRoad,0);
    }

    public Result advance(BattleMap map,Navigation nav,boolean open,Vehicle live,BiPredicate<Double,Double> passable,
                          BiPredicate<Double,Double> safeRoad,long tick) {
        return advance(map,nav,open,live,passable,safeRoad,tick,null);
    }

    public Result advance(BattleMap map,Navigation nav,boolean open,Vehicle live,BiPredicate<Double,Double> passable,
                          BiPredicate<Double,Double> safeRoad,long tick,WagonRoute terrain) {
        movedLastTick=false;
        var b=map.point("bridge");
        if(!open && crossing(map,x,z) && Math.abs(x-b.x()-.5)<map.bridgeRadius()+3)return Result.BRIDGE;
        if(leaving && !crossing(map,x,z))return Result.EXIT;
        var current=bench();
        if(!safeRoad.test(x,z) || !safeRoad.test(current.x,current.z))return Result.THREAT;
        double nx,nz;
        calculating = false;
        if(plan!=null && terrain==null)return ++stalled>60?Result.BLOCKED:Result.MOVING;
        if(outdated(terrain)) {
            var route = terrain.plan(new Stop(x,z), List.of(destination()), tick,
                    (a,end) -> safeSegment(a.x,a.z,end.x,end.z,safeRoad) && safeRoad.test(end.x,end.z));
            if (route == null && terrain.calculating()) {
                calculating = true;
                return Result.MOVING;
            }
            if(!reroute(route))return ++stalled>60?Result.BLOCKED:Result.MOVING;
        }
        Stop nextDestination = null;
        if(vehicle!=0) {
            if(live==null || live.id!=vehicle || Math.hypot(live.x-x,live.z-z)>3
                    || !Double.isFinite(live.y) || Math.abs(live.y-y)>1)return Result.MISSING;
            nx=live.x;nz=live.z;
            // Do not be taken on a return leg when the driver unloads and turns around.
            if(Math.hypot(x-destination().x,z-destination().z)<5 &&
                    Math.hypot(live.endX-destination().x,live.endZ-destination().z)>6)return Result.ARRIVED;
            nextDestination = new Stop(live.endX, live.endZ);
        } else if(seats.manual()) {
            double throttle=seats.throttle(tick);
            if(throttle==0)return Result.MOVING;
            float facing=yaw+seats.turn(tick)*6;
            double limit=terrain==null?(slowed(tick)?SPEED*.5:SPEED):
                    terrain.speed(new Stop(x,z),facing,tick,WagonRoute.COACH);
            if(!(limit>0 && limit<=SPEED))return Result.MOVING;
            nx=x-Math.sin(Math.toRadians(facing))*throttle*limit;
            nz=z+Math.cos(Math.toRadians(facing))*throttle*limit;
            if(!inside(map,nx,nz) || !nav.cartFits(nx,nz) || !nav.clear(x,z,nx,nz))return Result.MOVING;
        } else if(plan!=null) {
            var segment=plan.legs().get(leg);
            double fraction=1.0/(segment.ticks()-progress);
            nx=x+(segment.end().x()-x)*fraction;
            nz=z+(segment.end().z()-z)*fraction;
            if(Math.hypot(nx-x,nz-z)>SPEED+1e-6 || !inside(map,nx,nz)
                    || !nav.cartFits(nx,nz) || !nav.clear(x,z,nx,nz)
                    || progress+1==segment.ticks() && Math.abs(nav.floor(nx,nz)-segment.end().y())>.51)
                return ++stalled>60?Result.BLOCKED:Result.MOVING;
        } else {
            double river=b.z()+.5;
            if(!open && !detour && (z-river)*(path.get(leg).z-river)<0) {
                path.addAll(leg,bypass(map,z<river));
                detour=true;
            }
            var goal=path.get(leg);
            var step=nav.cartStep(pathId,x,z,goal.x,goal.z,slowed(tick)?SPEED*.5:SPEED);
            nx=step.x();nz=step.z();
        }
        double ny = vehicle==0 ? nav.floor(nx,y,nz) : live.y;
        if (ny<=0 || Math.abs(ny-y)>1) return Result.BLOCKED;
        // The front bench reaches the boundary before the wagon centre.
        boolean moved=Math.hypot(nx-x,nz-z)>.0001;
        float heading=moved?heading(x,z,nx,nz):yaw;
        var seat=bench(nx,nz,heading);
        if(!safeRoad.test(nx,nz) || !safeRoad.test(seat.x,seat.z))return Result.THREAT;
        // A passenger service may wait for a loaded, clear road. A freight wagon has its own timetable.
        if(!passable.test(nx,nz) || !passable.test(seat.x,seat.z))
            return vehicle==0 && ++stalled<=60?Result.MOVING:Result.BLOCKED;
        double cos=Math.cos(Math.toRadians(heading)),sin=Math.sin(Math.toRadians(heading));
        // Two axle tracks and the rear corners cannot clip a wall while the centre clears it.
        for(int side=-1;side<=1;side+=2)for(int axle=-1;axle<=1;axle+=2) {
            double a=nx+cos*side*.90-sin*axle*1.1,bz=nz+sin*side*.90+cos*axle*1.1;
            if(!safeRoad.test(a,bz))return Result.THREAT;
            if(!passable.test(a,bz) || Math.abs(nav.floor(a,bz)-nav.floor(nx,nz))>1)
                return vehicle==0 && ++stalled<=60?Result.MOVING:Result.BLOCKED;
        }
        // Include the tail and the harness in the sweep. A rejected frame must
        // leave the previous dispatch and all its passengers at the same point.
        // Older map junctions describe a stopping point for the front bench.
        // On a graded route the complete vehicle must fit beyond that point.
        double[] limits = terrain == null ? TAIL : FULL_LENGTH;
        for (double offset : limits) {
            double a = nx - sin * offset, bz = nz + cos * offset;
            if (!safeRoad.test(a, bz)) return Result.THREAT;
            if (!passable.test(a, bz) || Math.abs(nav.floor(a,bz) - nav.floor(nx,nz)) > 1)
                return vehicle == 0 && ++stalled <= 60 ? Result.MOVING : Result.BLOCKED;
        }
        if (nextDestination != null) path = List.of(nextDestination);
        movedLastTick=moved;
        if(moved) {
            yaw=heading;
            stalled=0;
        } else stalled++;
        x=nx;y=ny;z=nz;
        if(!crossing(map,x,z) && nav.fits(x,y,z,.3,2) && safeRoad.test(x,z)) {
            safeX=x;safeY=y;safeZ=z;
        }
        if(seats.manual()) {
            if(plan!=null || path.size()>1)invalidateRoute();
            return Math.hypot(x-destination().x,z-destination().z)<.95?Result.ARRIVED:Result.MOVING;
        }
        if(plan!=null) {
            elapsed++;
            if(++progress==plan.legs().get(leg).ticks()) {
                progress=0;
                if(leg+1==path.size()) {
                    boolean ford=detour;
                    invalidateRoute();
                    detour=ford;
                    return Result.ARRIVED;
                }
                leg++;
            }
            return Result.MOVING;
        }
        var p=path.get(leg);
        if(Math.hypot(x-p.x,z-p.z)<.95) {
            if(leg+1==path.size())return Result.ARRIVED;
            leg++;
        }
        if(stalled>180)return Result.BLOCKED;
        return Result.MOVING;
    }

    /** Candidates are checked against the map and again against the actual loaded level.
     * Try the right shoulder, then the left, before allowing a stop on the road itself. */
    public List<Stop> exits(BattleMap map,Navigation nav,BiPredicate<Double,Double> clear) {
        return exits(map,nav,clear,(x,z)->true);
    }

    public List<Stop> exits(BattleMap map,Navigation nav,BiPredicate<Double,Double> clear,
                            BiPredicate<Double,Double> safeRoad) {
        boolean back=crossing(map,x,z) || !nav.fits(x,y,z,.3,2);
        double u=back?safeX:x,v=back?safeZ:z,deck=back?safeY:y;
        double angle=Math.toRadians(yaw),dx=Math.cos(angle),dz=Math.sin(angle);
        List<Stop> stops=new ArrayList<>();
        for(int radius:new int[]{4,3,5,2,6,1,0})for(int along:new int[]{0,1,-1,2,-2,3,-3})
            for(int sign:new int[]{1,-1}) {
                double a=Math.floor(u+dx*radius*sign-dz*along)+.5;
                double b=Math.floor(v+dz*radius*sign+dx*along)+.5;
                if(crossing(map,a,b) || a<2 || a>map.width()-2 || b<2 || b>map.length()-2
                        || Math.abs(nav.floor(a,deck,b)-deck)>1 || !nav.clear(u,deck,v,a,nav.floor(a,deck,b),b,.3,2)
                        || !clear.test(a,b) || !safeRoad.test(a,b)
                        || !safeSegment(u,v,a,b,safeRoad))continue;
                var point=new Stop(a,b);
                if(!stops.contains(point)) stops.add(point);
                if(stops.size()>=guards.size()+1)return stops;
            }
        if(!stops.isEmpty())return stops;
        // A cordon that closes around a vehicle must not grant invulnerability.
        // Only the exact last bank may be used, never a point beyond that line.
        if (!safeRoad.test(safeX, safeZ)) {
            var last = new Stop(Math.floor(safeX)+.5, Math.floor(safeZ)+.5);
            if (inside(map,last.x,last.z) && !crossing(map,last.x,last.z) && nav.free(last.x,last.z)
                    && clear.test(last.x,last.z)) return List.of(last);
            return List.of();
        }
        // Even a completely blocked berth must never put the party in a wall, river or crater.
        // Widen the search only around the last bank which the moving wagon actually traversed.
        for(int radius=0;radius<=16;radius++)for(int dx2=-radius;dx2<=radius;dx2++)
            for(int dz2=-radius;dz2<=radius;dz2++) {
                if(Math.max(Math.abs(dx2),Math.abs(dz2))!=radius)continue;
                double a=Math.floor(safeX)+dx2+.5,b=Math.floor(safeZ)+dz2+.5;
                if(!inside(map,a,b) || crossing(map,a,b) || Math.abs(nav.floor(a,safeY,b)-safeY)>1
                        || !clear.test(a,b) || !safeRoad.test(a,b))continue;
                if(!nav.clear(safeX,safeY,safeZ,a,nav.floor(a,safeY,b),b,.3,2) || !safeSegment(safeX,safeZ,a,b,safeRoad))continue;
                stops.add(new Stop(a,b));
                if(stops.size()>=guards.size()+1)return stops;
            }
        return stops;
    }

    private static boolean safeSegment(double x,double z,double a,double b,BiPredicate<Double,Double> safeRoad) {
        int n=(int)Math.ceil(Math.hypot(x-a,z-b)*2);
        for(int i=1;i<n;i++)if(!safeRoad.test(x+(a-x)*i/n,z+(b-z)*i/n))return false;
        return true;
    }

    public void validate(BattleMap map) {
        seats.validate(vehicle);
        if(path==null || path.isEmpty() || path.size()>16384 || leg<0 || leg>=path.size()
                || plan!=null && (vehicle!=0 || !path.equals(plan.path()) || progress<0
                    || progress>=plan.legs().get(leg).ticks() || elapsed!=progress+
                    plan.legs().subList(0,leg).stream().mapToInt(WagonRoute.Segment::ticks).sum())
                || !inside(map,x,z) || !inside(map,safeX,safeZ) || !(y>0 && y<320 && safeY>0 && safeY<320)
                || title==null || !Float.isFinite(yaw)
                || !(speed>0 && speed<=1) || guards==null || guards.size()>16
                || new HashSet<>(guards).size()!=guards.size() || guards.stream().anyMatch(id->id==null || id<=0)
                || path.stream().anyMatch(p->p==null || !inside(map,p.x,p.z)))
            throw new IllegalStateException("Повреждён маршрут пассажира");
    }
    private static boolean inside(BattleMap m,double x,double z) {return x>0 && z>0 && x<m.width() && z<m.length();}
}
