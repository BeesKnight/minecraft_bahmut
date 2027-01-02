package ru.lastbahmut.engineering;

import static ru.lastbahmut.maps.TerrainText.ru;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.function.Predicate;
import ru.lastbahmut.maps.BattleMap;
import ru.lastbahmut.maps.routing.Routing;
import ru.lastbahmut.maps.relief.Relief;
import ru.lastbahmut.simulation.Navigation;

/** One shuttle per brigade. The ledger contains portions of already paid orders, never stock. */
public final class ConstructionWagon {
    public static final int CAPACITY=40;
    private static final long ROUTE_ID=Long.MIN_VALUE+12;
    private static final Routing.Profile PROFILE=Routing.Profile.wagon(.49,.245);
    private enum Phase { IDLE, PICKUP, LOADING, OUTBOUND, UNLOADING }
    private Phase phase=Phase.IDLE;
    private final Map<Integer,Integer> cargo=new LinkedHashMap<>();
    private int anchor,depot,timer,riders;
    private long serial;
    public ru.lastbahmut.transport.PassengerTrip.Vehicle passengerVehicle(){
        if(!running())return null;
        boolean pickup=phase==Phase.PICKUP;
        return new ru.lastbahmut.transport.PassengerTrip.Vehicle(-serial,ru("lastbahmut.01.crew.wagon"),status(),x,y,z,
                pickup?bayX:dropX,pickup?bayZ:dropZ,yaw,load(),.49);
    }
    private double x,y,z,bayX,bayY,bayZ,dropX,dropY,dropZ;
    private float yaw;
    private boolean placed;
    private transient int stalled;
    private transient boolean paused;
    private transient double ticksLeft;

    public double y(){return y;}
    public double ticksLeft(){return ticksLeft;}
    private String estimate(){
        return ticksLeft>0 && Double.isFinite(ticksLeft)?ru("lastbahmut.01.crew.estimate", (int)Math.ceil(ticksLeft/20)):"≈ …";
    }

    public double x(){return x;}
    public double z(){return z;}
    public float yaw(){return yaw;}
    public boolean running(){return phase!=Phase.IDLE;}
    public boolean loading(){return phase==Phase.LOADING;}
    public boolean aboard(int i){return (riders & (1<<i))!=0;}
    public void resize(int size){riders&=(1<<size)-1;}
    public int passengers(){return Integer.bitCount(riders);}
    public boolean carries(int id){return cargo.containsKey(id);}
    public int amount(int id){return cargo.getOrDefault(id,0);}
    public void stop(){park();}
    public int load(){return cargo.values().stream().mapToInt(Integer::intValue).sum();}
    public boolean board(Navigation nav,int i,double bx,double by,double bz) {
        if(!loading() || i<0 || i>=6 || Math.hypot(bx-x,bz-z)>7 || Math.abs(by-y)>1
                || !nav.clear(bx,by,bz,x,y,z,.30,2))return false;
        riders|=1<<i;
        return true;
    }

    private record Bay(int x,int z,int minX,int maxX,int minZ,int maxZ) {
        static Bay of(WorkOrder job,Function<WorkOrder,Blueprint> plans) {
            if(job.road!=null) {
                int x=job.road.x(),z=job.road.z();
                return new Bay(x,z,x-2,x+2,z-2,z+2);
            }
            var plan=plans.apply(job);
            return new Bay(plan.x(),plan.z(),plan.minX(),plan.maxX(),plan.minZ(),plan.maxZ());
        }
    }

    public static boolean needed(WorkOrder job,Blueprint site) {
        if(job.delivery==null)return false;
        return neededAt(job,Bay.of(job,ignored->site));
    }
    private static boolean neededAt(WorkOrder job,Bay site) {
        var d=job.delivery;
        return d!=null && !d.picked() && job.paid &&
                (job.unloaded>0 || Math.hypot(d.x()-site.x(),d.z()-site.z())>48);
    }

    public String status() {
        if(paused)return ru("lastbahmut.01.crew.safe");
        if(stalled>=40)return ru("lastbahmut.01.crew.blocked");
        return switch(phase) {
            case IDLE -> ru("lastbahmut.01.crew.idle");
            case PICKUP -> ru("lastbahmut.01.crew.pickup", distance(bayX,bayZ));
            case LOADING -> ru("lastbahmut.01.crew.loading", depot);
            case OUTBOUND -> ru("lastbahmut.01.crew.outbound", load(),CAPACITY,estimate());
            case UNLOADING -> ru("lastbahmut.01.crew.unloading", load());
        };
    }
    public String deliveryStatus() {
        if(!paused && stalled<40 && phase==Phase.OUTBOUND)
            return ru("lastbahmut.01.crew.eta", estimate());
        return status();
    }
    private int distance(double tx,double tz) {return (int)Math.ceil(Math.hypot(tx-x,tz-z));}
    public String progress(WorkOrder job) {
        if(!running())return ru("lastbahmut.01.crew.no_road");
        if(cargo.containsKey(job.id) || job.id==anchor)return status();
        return ru("lastbahmut.01.crew.wait", job.unloaded,job.cost+job.steel);
    }
    public void cancel(int id) {
        cargo.remove(id);
        if(anchor==id)anchor=cargo.isEmpty()?0:cargo.keySet().iterator().next();
        if(anchor==0)park();
    }
    private void park() {
        cargo.clear();
        paused=false;
        ticksLeft=0;
        riders=timer=anchor=stalled=0;
        phase=Phase.IDLE;
    }

    /** Pick an open service bay outside the footprint, on the side facing the source. */
    private boolean destination(Navigation nav,Bay site) {
        double best=Double.POSITIVE_INFINITY;
        double previousX=dropX,previousZ=dropZ;
        int siteY=nav.map().feet(site.x,site.z);
        for(int edge=0;edge<4;edge++)for(int margin=5;margin<=10;margin++) {
            double u=(edge==0?site.minX()-margin:edge==1?site.maxX()+margin:site.x())+.5;
            double v=(edge==2?site.minZ()-margin:edge==3?site.maxZ()+margin:site.z())+.5;
            // Try another side after a confirmed obstruction, never while a route is still being calculated.
            double penalty=stalled>=60 && Math.hypot(u-previousX,v-previousZ)<6?100:0;
            double score=Math.hypot(bayX-u,bayZ-v)+2*margin+penalty;
            if(score>=best || !inside(nav.map(),u,v))continue;
            int feet=nav.floor(u,nav.map().feet((int)u,(int)v),v);
            // The rim above a cutting can be closer to the depot than the road
            // below. Prefer an approach on the same level, even on the far side.
            int rise=Math.abs(feet-siteY);
            score+=rise*6;
            if(rise<=2 && score<best && nav.canProject("ravager",u,feet,v)) {
                best=score;dropX=u;dropY=feet;dropZ=v;
            }
        }
        return Double.isFinite(best);
    }
    private boolean at(double tx,double ty,double tz) {
        return Math.hypot(tx-x,tz-z)<.05 && y==ty;
    }
    private boolean move(Navigation nav,double tx,double ty,double tz) {
        // After reload or a crater the same column can have several walkable levels.
        // Preserve the interpolated position while a route is in progress.
        var routing=nav.routing();
        if(routing.status(ROUTE_ID)!=Routing.Status.READY) {
            int feet=nav.floor(x,y,z);
            if(feet>0 && feet!=Math.round(y) && nav.canProject("ravager",x,feet,z))y=feet;
        }
        var next=routing.step(ROUTE_ID,new Routing.Position(x,y,z),new Routing.Position(tx,ty,tz),
                0,PROFILE,Routing.Conditions.OPEN);
        ticksLeft=nav.cartTicks(ROUTE_ID);
        y=next.y();
        double dx=next.x()-x,dz=next.z()-z;
        if(Math.hypot(dx,dz)>.0001) {
            yaw=(float)Math.toDegrees(Math.atan2(-dx,dz));
            x=next.x();z=next.z();stalled=0;
        } else if(nav.routing().status(ROUTE_ID)==Routing.Status.NO_PATH)stalled++;
        else stalled=0;
        return ticksLeft==0 && at(tx,ty,tz) && nav.canProject("ravager",x,y,z);
    }

    /** Called with the priority-sorted queue. A cancelled site never transfers its share to another. */
    public void tick(Navigation nav,List<WorkOrder> jobs,Function<WorkOrder,Blueprint> site,
                     Predicate<WorkOrder> supplied,Predicate<WorkOrder> safe,boolean hasCrew) {
        if(!hasCrew || jobs.isEmpty()){park();return;}
        if(!running()) {
            for(var job:jobs) {
                if(job.delivery==null || !neededAt(job,Bay.of(job,site)) || !supplied.test(job) || !safe.test(job))continue;
                var pickup=nav.cartBay(job.delivery.x(),job.delivery.z());
                if(pickup==null || Math.abs(pickup.y()-nav.map().feet((int)pickup.x(),(int)pickup.z()))>1)continue;
                bayX=pickup.x();bayY=pickup.y();bayZ=pickup.z();
                if(!destination(nav,Bay.of(job,site)))continue;
                // A finished wall may have occupied the idle wagon's previous parking spot.
                if(!placed || !nav.canProject("ravager",x,y,z)){x=bayX;y=bayY;z=bayZ;placed=true;}
                serial++;
                anchor=job.id;depot=job.delivery.depot();
                phase=Phase.PICKUP;
                break;
            }
            if(!running())return;
        }
        WorkOrder first=null;
        for(var j:jobs)if(j.id==anchor && j.delivery!=null){first=j;break;}
        if(first==null){park();return;}
        if((phase==Phase.PICKUP || loading()) && !supplied.test(first)){park();return;}
        paused=!safe.test(first);
        if(paused)return;
        if((phase==Phase.PICKUP || loading()) && !nav.canProject("ravager",bayX,bayY,bayZ)) {
            park(); // no materials have been issued
            return;
        }
        if(phase==Phase.UNLOADING && !nav.canProject("ravager",dropX,dropY,dropZ)) {
            // The bay changed while unloading. Keep the reservation aboard, then
            // restart the entire handling interval at a fresh, supported bay.
            timer=0;
            phase=Phase.OUTBOUND;
            destination(nav,Bay.of(first,site));
        }
        switch(phase) {
            case PICKUP -> {
                if(move(nav,bayX,bayY,bayZ)){phase=Phase.LOADING;timer=50;}
            }
            case LOADING -> {
                if(--timer>0)return;
                var target=Bay.of(first,site);
                int room=CAPACITY;
                for(var j:jobs) {
                    if(j.delivery==null || j.delivery.depot()!=depot || !neededAt(j,Bay.of(j,site)))continue;
                    var b=Bay.of(j,site);
                    if(Math.hypot(b.x()-target.x(),b.z()-target.z())>48 || !safe.test(j))continue;
                    int amount=Math.min(room,j.cost+j.steel-j.unloaded);
                    cargo.put(j.id,amount);
                    room-=amount;
                    if(room==0)break;
                }
                if(cargo.isEmpty()){park();return;}
                anchor=cargo.keySet().iterator().next();
                phase=Phase.OUTBOUND;
                ticksLeft=0;
            }
            case OUTBOUND -> {
                if(move(nav,dropX,dropY,dropZ)){phase=Phase.UNLOADING;timer=16;}
                else if(stalled>0 && stalled%60==0)destination(nav,Bay.of(first,site));
            }
            case UNLOADING -> {
                if(jobs.stream().anyMatch(j->cargo.containsKey(j.id) && !safe.test(j))) {
                    paused=true;
                    return;
                }
                if(--timer>0)return;
                for(var j:jobs) {
                    var amount=cargo.get(j.id);
                    if(amount==null || j.delivery==null || !safe.test(j))continue;
                    j.unload(amount,x,y,z);
                }
                park();
            }
            default -> {}
        }
    }

    public void validate(BattleMap map,List<WorkOrder> jobs,int count) {
        boolean loaded=phase==Phase.OUTBOUND || phase==Phase.UNLOADING;
        if(phase==null || cargo==null || cargo.size()>CAPACITY || riders<0 || riders>=(1<<count)
                || timer<0 || timer>50 || (loading() || phase==Phase.UNLOADING)!=(timer>0)
                || loading() && !at(bayX,bayY,bayZ)
                || phase==Phase.UNLOADING && (timer>16 || !at(dropX,dropY,dropZ))
                || placed && (!inside(map,x,z) || !(y>0 && y<=Relief.MAX_Y_EXCLUSIVE-PROFILE.height()))
                || !Float.isFinite(yaw)
                || running() && (!placed || !validBay(map,bayX,bayY,bayZ) || !validBay(map,dropX,dropY,dropZ)
                    || count==0 || jobs.stream().noneMatch(j->j.id==anchor && j.delivery!=null
                        && j.paid && !j.delivery.picked() && j.delivery.depot()==depot))
                || (!running() && (anchor!=0 || riders!=0))
                || (loaded ? !cargo.containsKey(anchor) : !cargo.isEmpty()))
            throw new IllegalStateException(ru("lastbahmut.01.crew.invalid_wagon"));
        int used=0;
        for(var item:cargo.entrySet()) {
            var job=jobs.stream().filter(j->j.id==item.getKey()).findFirst().orElseThrow();
            int amount=item.getValue();
            if(job.delivery==null || job.delivery.picked() || job.delivery.depot()!=depot
                    || amount<=0 || amount>CAPACITY || amount>job.cost+job.steel-job.unloaded || (used+=amount)>CAPACITY)
                throw new IllegalStateException(ru("lastbahmut.01.crew.invalid_cargo"));
        }
    }
    private static boolean validBay(BattleMap map,double x,double y,double z) {
        return inside(map,x,z) && y==Math.rint(y) && Math.abs(y-map.feet((int)x,(int)z))<=1;
    }
    private static boolean inside(BattleMap map,double x,double z) {
        return x>0 && z>0 && x<map.width() && z<map.length();
    }
}
