package ru.lastbahmut.engineering;

import static ru.lastbahmut.maps.TerrainText.ru;

import ru.lastbahmut.maps.Grid;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Function;
import ru.lastbahmut.maps.BattleMap;
import static ru.lastbahmut.engineering.Blueprint.Kind;

/** Shared integer grid. The server always rebuilds and prices the stroke from its endpoints. */
public final class Planner {
    private static final int[] DX={0,1,0,-1}, DZ={-1,0,1,0};
    public static final int MAX=64;
    public enum Reason {
        NONE, SLOPE, PROTECTED, OCCUPIED, REQUIRES, DUPLICATE, SKIP, MISSING, EXTERNAL;
        public String key(){
            return this==NONE || this==EXTERNAL?"":"lastbahmut.01.plan."+name().toLowerCase(Locale.ROOT);
        }
    }
    public record Stroke(Kind kind,int x,int z,int turn,int blocks,int removed) {
        public Stroke {
            if(kind==null || turn<0 || turn>3 || blocks<1 || blocks>MAX || (!kind.line() && blocks!=1)
                    || removed<0 || removed>=(1<<((blocks+3)/4)) || x<0 || z<0 || x>=Grid.LONG_WIDTH || z>=Grid.LONG_LENGTH)
                throw new IllegalArgumentException(ru("lastbahmut.01.plan.bounds"));
        }
        public List<Blueprint> plans() {
            List<Blueprint> plans=new ArrayList<>();
            for(int offset=0;offset<blocks;offset+=4) {
                int n=Math.min(4,blocks-offset);
                int middle=offset+n/2;
                plans.add(new Blueprint(kind,x+middle*DZ[turn],z-middle*DX[turn],DX[turn],DZ[turn],kind.line()?n:0));
            }
            return List.copyOf(plans);
        }
        public boolean accessible(java.util.function.BiPredicate<Integer,Integer> open) {
            for(var part:plans())for(int u=part.minX();u<=part.maxX();u++)
                for(int v=part.minZ();v<=part.maxZ();v++)if(!open.test(u,v))return false;
            return true;
        }
        public Stroke rotate() {return new Stroke(kind,x,z,(turn+1)%4,blocks,removed);}
        public Stroke toggle(int i) {
            if(i<0 || i>=(blocks+3)/4)throw new IllegalArgumentException(ru("lastbahmut.01.plan.no_section"));
            return new Stroke(kind,x,z,turn,blocks,removed^(1<<i));
        }
        public Stroke extend(int endX,int endZ) {
            if(!kind.line())return this;
            int dx=endX-x,dz=endZ-z;
            int steps=Math.max(Math.abs(dx),Math.abs(dz));
            int next=steps==0?turn:Math.abs(dx)>=Math.abs(dz)?dx>0?2:0:dz>0?3:1;
            return new Stroke(kind,x,z,next,Math.min(MAX,steps+1),0);
        }
        public String command(int priority) {
            return "plan "+kind.name().toLowerCase(Locale.ROOT)+" "+x+" "+z+" "+turn+" "+blocks+" "+removed+" "+priority;
        }
    }
    public static Stroke parse(String[] args) {
        if(args.length!=8 && args.length!=9)throw new IllegalArgumentException(ru("lastbahmut.01.plan.usage"));
        try {
            WorkOrder.checkedPriority(Integer.parseInt(args[7]));
            return new Stroke(Kind.valueOf(args[1].toUpperCase(Locale.ROOT)),Integer.parseInt(args[2]),
                    Integer.parseInt(args[3]),Integer.parseInt(args[4]),Integer.parseInt(args[5]),Integer.parseInt(args[6]));
        } catch(IllegalArgumentException ex) {throw new IllegalArgumentException(ru("lastbahmut.01.plan.invalid"));}
    }
    public record Plot(Blueprint plan,int id,int health,int progress,boolean ready,String garrison) {
        public Plot(Blueprint plan,int id,int health,int progress,boolean ready) {
            this(plan,id,health,progress,ready,"");
        }
    }
    public record Stake(int x,int z,long expires) {
        public String hint(int endX,int endZ,boolean designer,int builders) {
            int dx=Math.abs(endX-x),dz=Math.abs(endZ-z);
            if(dx+dz==0)return ru("lastbahmut.01.plan.dig");
            if(dx!=0 && dz!=0 || Math.max(dx,dz)>=MAX)return ru("lastbahmut.01.plan.straight",x,z);
            if(!designer)return ru("lastbahmut.01.plan.authority");
            if(builders==0)return ru("lastbahmut.01.plan.hire");
            return ru("lastbahmut.01.plan.delegate",x,z,dx+dz+1);
        }
    }
    public record Part(Blueprint plan,int cost,int reinforced,int ticks,Reason reason,String error) {
        public Part(Blueprint plan,int cost,int reinforced,int ticks,String error){
            this(plan,cost,reinforced,ticks,error.isEmpty()?Reason.NONE:Reason.EXTERNAL,error);
        }
        private Part(Blueprint plan,int cost,int reinforced,int ticks,Reason why){
            this(plan,cost,reinforced,ticks,why,ru(why.key()));
        }
        public boolean allowed() {return reason==Reason.NONE;}
        public boolean missing() {return reason==Reason.MISSING;}
        public boolean skipped() {return reason==Reason.SKIP;}
    }
    public record Quote(List<Part> parts,int basic,int steel,int missingBasic,int missingSteel,int ticks,int accepted) {
        /** Field stakes request one continuous line, with no gaps except cells already covered. */
        public String fieldError() {
            return parts.stream().filter(p->!p.allowed() && p.reason()!=Reason.DUPLICATE)
                    .map(Part::error).findFirst().orElse("");
        }
        public String refusal(boolean field) {
            String error=field?fieldError():"";
            if(error.isEmpty() && accepted>0)return "";
            if(error.isEmpty())error=reason();
            return error+(error.endsWith(".")?" ":". ")+(field?ru("lastbahmut.01.plan.reject_line"):ru("lastbahmut.01.plan.reject_sections"));
        }
        public String reason() {
            return parts.stream().filter(p->!p.allowed() && !p.skipped()).map(Part::error)
                    .findFirst().orElse(accepted==0?ru("lastbahmut.01.plan.empty"):"");
        }
        /** Lower bound before terrain, extra warehouse stops and delays at the site. */
        public Estimate estimate(int workers,int depotX,int depotZ) {
            double distance=0;
            int hauled=0;
            for(var p:parts)if(p.allowed() && p.cost()+p.reinforced()>0) {
                double d=Math.hypot(p.plan().x()-depotX,p.plan().z()-depotZ);
                distance=Math.max(distance,d);
                if(d>48)hauled+=p.cost()+p.reinforced();
            }
            int trips=workers>0?Math.ceilDiv(hauled,ConstructionWagon.CAPACITY):0;
            int handling=trips>0?trips*66+(int)Math.ceil(distance*(2*trips-1)/.49):
                    workers>0?(int)Math.ceil(distance/.155):0;
            int labour=Math.ceilDiv(ticks*10,Blueprint.labor(Math.max(1,workers),0));
            return new Estimate(trips,workers,Math.ceilDiv(handling+labour,20));
        }
    }
    public record Estimate(int trips,int workers,int seconds) {}

    public static Stroke field(int x,int z,int endX,int endZ,int turn) {
        int dx=Math.abs(endX-x),dz=Math.abs(endZ-z);
        if(dx!=0 && dz!=0 || Math.max(dx,dz)>=MAX)throw new IllegalArgumentException(ru("lastbahmut.01.plan.direct"));
        var shortCut=new Stroke(Kind.TRENCH,x,z,turn,2,0);
        return dx+dz==0?shortCut:shortCut.extend(endX,endZ);
    }
    /** A depot's receiving point is two blocks outside its door. Keep that approach
     * and the gun's loading position clear, while allowing neighbours to share a lane. */
    public static boolean blocksAccess(Blueprint a,Blueprint b) {
        return blocksEntrance(a,b) || blocksEntrance(b,a);
    }
    private static boolean blocksEntrance(Blueprint site,Blueprint barrier) {
        if(!site.terraced())return false;
        int r=site.kind().radius;
        for(int d=r+1;d<=r+2;d++)for(int s=-1;s<=1;s++) {
            int x=site.x()+s*site.forwardZ(),z=site.z()-s*site.forwardX();
            if(barrier.covers(x-d*site.forwardX(),z-d*site.forwardZ())
                    || site.kind()==Kind.STORE && barrier.covers(x+d*site.forwardX(),z+d*site.forwardZ()))return true;
        }
        return false;
    }

    /** Keep the three central carriageway blocks through each grade and bend.
     * The diagonal timber track occupies just its swept strip, not the whole rectangle. */
    static boolean blocksRoute(Blueprint b,BattleMap map) {
        if(!b.terraced() || !map.id().equals("long"))return false;
        for(String route:List.of("hollowBypass","timberLink","switchbacks")) {
            var path=map.route(route);
            for(int i=1;i<path.size();i++) {
                var a=path.get(i-1);
                var end=path.get(i);
                if(Math.min(a.x(),end.x())>b.maxX()+1 || Math.max(a.x(),end.x())<b.minX()-1
                        || Math.min(a.z(),end.z())>b.maxZ()+1 || Math.max(a.z(),end.z())<b.minZ()-1)continue;
                int dx=end.x()-a.x(),dz=end.z()-a.z();
                if(dx==0 || dz==0)return true;
                for(int j=0;j<=Math.abs(dx);j++) {
                    int x=a.x()+j*Integer.signum(dx),z=a.z()+j*Integer.signum(dz);
                    if(x>=b.minX()-1 && x<=b.maxX()+1 && z>=b.minZ()-1 && z<=b.maxZ()+1)return true;
                }
            }
        }
        return false;
    }

    private static Part deny(Blueprint b,Reason reason) {return new Part(b,0,0,0,reason);}
    private static Part estimate(Blueprint b,BattleMap map,List<Plot> existing,Function<Blueprint,String> check) {
        if(b.steep(map))return deny(b,Reason.SLOPE);
        if(b.protects(map))return deny(b,Reason.PROTECTED);
        var common=new java.util.HashSet<Integer>();
        for(var site:existing) {
            var other=site.plan;
            if(blocksAccess(b,other))return deny(b,Reason.OCCUPIED);
            if(!b.intersects(other))continue;
            // A collapsed ditch has to be repaired before it can support a roof or a junction.
            if(site.ready && site.health<=0)return deny(b,Reason.OCCUPIED);
            boolean roof=b.kind()==Kind.ROOF && other.kind()==Kind.DITCH && site.ready;
            if(roof && (b.forwardX()!=other.forwardX() || b.forwardZ()!=other.forwardZ()))
                return deny(b,Reason.REQUIRES);
            if(!roof && !(b.kind().cut() && other.kind().cut()))return deny(b,Reason.OCCUPIED);
            for(int x=b.minX();x<=b.maxX();x++)for(int z=b.minZ();z<=b.maxZ();z++)
                if(other.covers(x,z))common.add(x*Grid.LONG_LENGTH+z);
        }
        int full=b.size()*b.depth(), units=full;
        if(b.kind()==Kind.ROOF && common.size()!=full)return deny(b,Reason.REQUIRES);
        if(b.kind().cut())units-=common.size();
        if(units==0)return deny(b,Reason.DUPLICATE);
        String blocked=check.apply(b);
        if(blocked!=null && !blocked.isEmpty())return new Part(b,0,0,0,blocked);
        int per=b.kind().line()?4*b.depth():full;
        return new Part(b,Math.ceilDiv(b.kind().cost*units,per),Math.ceilDiv(b.kind().reinforced()*units,per),
                Math.ceilDiv(b.kind().duration*units,per),"");
    }
    public static Quote quote(Stroke stroke,BattleMap map,List<Plot> existing,int basic,int steel,Function<Blueprint,String> check) {
        var parts=new ArrayList<Part>();
        int available=basic,strong=steel,need=0,metal=0,time=0,count=0,index=0;
        for(var footprint:stroke.plans()) {
            var plan=footprint.at(map);
            Part p=(stroke.removed&(1<<index++))==0 ? estimate(plan,map,existing,check):deny(plan,Reason.SKIP);
            if(p.allowed()) {
                need+=p.cost;metal+=p.reinforced;
                if(p.cost>available || p.reinforced>strong)p=new Part(plan,p.cost,p.reinforced,p.ticks,Reason.MISSING);
                else {
                    available-=p.cost;strong-=p.reinforced;
                    time+=p.ticks;count++;
                }
            }
            parts.add(p);
        }
        return new Quote(List.copyOf(parts),basic-available,steel-strong,Math.max(0,need-basic),Math.max(0,metal-steel),time,count);
    }
}
