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
    public record Vehicle(long id,String title,String status,double x,double z,double endX,double endZ,
                          float yaw,int boxes,double speed) {}
    public record Stop(double x,double z) {}
    public enum Result { MOVING, ARRIVED, MISSING, BLOCKED, BRIDGE, EXIT, THREAT }
    public static final double SPEED=.83;
    private long vehicle,pathId;
    private String title;
    private double x,z,safeX,safeZ,speed;
    private float yaw;
    private List<Stop> path;
    private int leg,stalled;
    private boolean leaving,detour;
    private List<Long> guards;
    private PassengerTrip() {}

    public static PassengerTrip board(Vehicle v,List<Long> escort,long pathId) {
        var r=new PassengerTrip();
        r.vehicle=v.id;
        r.pathId=pathId;
        r.title=v.title;
        r.safeX=r.x=v.x;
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
        var r=board(new Vehicle(0,title,"",start.x(),start.z(),end.x(),end.z(),0,0,SPEED),guards,pathId);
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
    public long vehicle(){return vehicle;}
    public String title(){return title;}
    public double x(){return x;}
    public double z(){return z;}
    public double safeX(){return safeX;}
    public double safeZ(){return safeZ;}
    public float yaw(){return yaw;}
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
        double n=0,u=x,v=z;
        for(int i=leg;i<path.size();i++) {
            var p=path.get(i);
            n+=Math.hypot(p.x-u,p.z-v);
            u=p.x;v=p.z;
        }
        return (int)Math.ceil(n);
    }
    public int seconds(){return seconds(0);}
    public int seconds(long tick) {
        int delay=vehicle==0?PassWeather.delay(tick,x,z,path,leg):0;
        return (int)Math.ceil((remaining()/speed+delay)/20);
    }
    public boolean slowed(long tick) {return vehicle==0 && PassWeather.slow(z,tick);}
    public String status(BattleMap map,boolean open) {
        if(leaving)return crossing(map,x,z)?"Высадка на ближайшем берегу":"Ждём свободную обочину";
        if(stalled>=10)return "Путь перекрыт · ждём проезда";
        double bridge=map.point("bridge").z()+.5;
        return (z-bridge)*(destination().z-bridge)<0?(open && !detour?"Через мост":"Через западный брод"):
                vehicle==0?"Пассажирская повозка":"Попутный рейс";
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
        var b=map.point("bridge");
        if(!open && crossing(map,x,z) && Math.abs(x-b.x()-.5)<map.bridgeRadius()+3)return Result.BRIDGE;
        if(leaving && !crossing(map,x,z))return Result.EXIT;
        var current=bench();
        if(!safeRoad.test(x,z) || !safeRoad.test(current.x,current.z))return Result.THREAT;
        double nx,nz;
        if(vehicle!=0) {
            if(live==null || live.id!=vehicle || Math.hypot(live.x-x,live.z-z)>3)return Result.MISSING;
            nx=live.x;nz=live.z;
            // Do not be taken on a return leg when the driver unloads and turns around.
            if(Math.hypot(x-destination().x,z-destination().z)<5 &&
                    Math.hypot(live.endX-destination().x,live.endZ-destination().z)>6)return Result.ARRIVED;
            path=List.of(new Stop(live.endX,live.endZ));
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
        // The front bench reaches the boundary before the wagon centre.
        boolean moved=Math.hypot(nx-x,nz-z)>.0001;
        float heading=moved?(float)Math.toDegrees(Math.atan2(x-nx,nz-z)):yaw;
        var seat=bench(nx,nz,heading);
        if(!safeRoad.test(nx,nz) || !safeRoad.test(seat.x,seat.z))return Result.THREAT;
        // A passenger service may wait for a loaded, clear road. A freight wagon has its own timetable.
        if(!passable.test(nx,nz) || !passable.test(seat.x,seat.z))
            return vehicle==0 && ++stalled<=60?Result.MOVING:Result.BLOCKED;
        if(moved) {
            yaw=heading;
            stalled=0;
        } else stalled++;
        x=nx;z=nz;
        if(!crossing(map,x,z) && nav.free(x,z) && nav.floor(x,z)==64) {safeX=x;safeZ=z;}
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
        boolean back=crossing(map,x,z) || !nav.free(x,z) || nav.floor(x,z)!=64;
        double u=back?safeX:x,v=back?safeZ:z;
        double angle=Math.toRadians(yaw),dx=Math.cos(angle),dz=Math.sin(angle);
        List<Stop> stops=new ArrayList<>();
        for(int radius:new int[]{4,3,5,2,6,1,0})for(int along:new int[]{0,1,-1,2,-2,3,-3})
            for(int sign:new int[]{1,-1}) {
                double a=Math.floor(u+dx*radius*sign-dz*along)+.5;
                double b=Math.floor(v+dz*radius*sign+dx*along)+.5;
                if(crossing(map,a,b) || a<2 || a>map.width()-2 || b<2 || b>map.length()-2
                        || !nav.free(a,b) || nav.floor(a,b)!=64 || !nav.clear(u,v,a,b)
                        || !clear.test(a,b) || !safeRoad.test(a,b))continue;
                var point=new Stop(a,b);
                if(!stops.contains(point)) stops.add(point);
                if(stops.size()>=guards.size()+1)return stops;
            }
        if(!stops.isEmpty())return stops;
        // If surrounded, drop protection at the last traversed bank instead of advancing
        // through a cordon in search of a safe shoulder.
        boolean surrounded=!safeRoad.test(safeX,safeZ);
        // Even a completely blocked berth must never put the party in a wall, river or crater.
        // Widen the search only around the last bank which the moving wagon actually traversed.
        for(int radius=0;radius<=16;radius++)for(int dx2=-radius;dx2<=radius;dx2++)
            for(int dz2=-radius;dz2<=radius;dz2++) {
                if(Math.max(Math.abs(dx2),Math.abs(dz2))!=radius)continue;
                double a=Math.floor(safeX)+dx2+.5,b=Math.floor(safeZ)+dz2+.5;
                if(!inside(map,a,b) || crossing(map,a,b) || !nav.free(a,b) || nav.floor(a,b)!=64
                        || !clear.test(a,b) || !surrounded && !safeRoad.test(a,b))continue;
                if(surrounded)return List.of(new Stop(a,b));
                stops.add(new Stop(a,b));
                if(stops.size()>=guards.size()+1)return stops;
            }
        return stops;
    }

    public void validate(BattleMap map) {
        if(path==null || path.isEmpty() || path.size()>map.flags().size()*2+5 || leg<0 || leg>=path.size()
                || !inside(map,x,z) || !inside(map,safeX,safeZ) || title==null || !Float.isFinite(yaw)
                || !(speed>0 && speed<=1) || guards==null || guards.size()>16
                || new HashSet<>(guards).size()!=guards.size() || guards.stream().anyMatch(id->id==null || id<=0)
                || path.stream().anyMatch(p->p==null || !inside(map,p.x,p.z)))
            throw new IllegalStateException("Повреждён маршрут пассажира");
    }
    private static boolean inside(BattleMap m,double x,double z) {return x>0 && z>0 && x<m.width() && z<m.length();}
}
