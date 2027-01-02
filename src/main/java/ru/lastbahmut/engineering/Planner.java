package ru.lastbahmut.engineering;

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
    private static final String DUPLICATE="Уже в плане";
    public record Stroke(Kind kind,int x,int z,int turn,int blocks,int removed) {
        public Stroke {
            if(kind==null || turn<0 || turn>3 || blocks<1 || blocks>MAX || (!kind.line() && blocks!=1)
                    || removed<0 || removed>=(1<<((blocks+3)/4)) || x<0 || z<0 || x>=Grid.LONG_WIDTH || z>=Grid.LONG_LENGTH)
                throw new IllegalArgumentException("Чертёж вне поля или слишком длинный.");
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
            if(i<0 || i>=(blocks+3)/4)throw new IllegalArgumentException("Нет такой секции.");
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
        if(args.length!=8 && args.length!=9)throw new IllegalArgumentException("Укажите вид, X, Z, поворот, длину, пропуски и приоритет.");
        try {
            WorkOrder.checkedPriority(Integer.parseInt(args[7]));
            return new Stroke(Kind.valueOf(args[1].toUpperCase(Locale.ROOT)),Integer.parseInt(args[2]),
                    Integer.parseInt(args[3]),Integer.parseInt(args[4]),Integer.parseInt(args[5]),Integer.parseInt(args[6]));
        } catch(IllegalArgumentException ex) {throw new IllegalArgumentException("Проверьте параметры чертежа.");}
    }
    public record Plot(Blueprint plan,int id,int health,int progress,boolean ready,String garrison) {
        public Plot(Blueprint plan,int id,int health,int progress,boolean ready) {
            this(plan,id,health,progress,ready,"");
        }
    }
    public record Stake(int x,int z,long expires) {
        public String hint(int endX,int endZ,boolean designer,int builders) {
            int dx=Math.abs(endX-x),dz=Math.abs(endZ-z);
            if(dx+dz==0)return "Выкопать укрытие · 2 блока";
            if(dx!=0 && dz!=0 || Math.max(dx,dz)>=MAX)return "От "+x+" / "+z+" · нужна прямая до 64 блоков";
            if(!designer)return "Нужен командир, офицер или инженер";
            if(builders==0)return "Назначьте строителя в штабе";
            return "Поручить бригаде · от "+x+" / "+z+" · "+(dx+dz+1)+" м";
        }
    }
    public record Part(Blueprint plan,int cost,int reinforced,int ticks,String error) {
        public boolean allowed() {return error.isEmpty();}
        public boolean missing() {return error.equals("Нет материалов");}
    }
    public record Quote(List<Part> parts,int basic,int steel,int missingBasic,int missingSteel,int ticks,int accepted) {
        /** Field stakes request one continuous line, with no gaps except cells already covered. */
        public String fieldError() {
            return parts.stream().map(Part::error).filter(s->!s.isEmpty() && !s.equals(DUPLICATE)).findFirst().orElse("");
        }
        public String refusal(boolean field) {
            String error=field?fieldError():"";
            if(error.isEmpty() && accepted>0)return "";
            if(error.isEmpty())error=reason();
            return error+(error.endsWith(".")?" ":". ")+(field?"Линия не принята.":"Секции не приняты.");
        }
        public String reason() {
            return parts.stream().map(Part::error).filter(s->!s.isEmpty() && !s.equals("Пропуск"))
                    .findFirst().orElse(accepted==0?"Все секции сняты":"");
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
        if(dx!=0 && dz!=0 || Math.max(dx,dz)>=MAX)throw new IllegalArgumentException("Нужна прямая линия до 64 блоков.");
        var shortCut=new Stroke(Kind.TRENCH,x,z,turn,2,0);
        return dx+dz==0?shortCut:shortCut.extend(endX,endZ);
    }
    private static Part deny(Blueprint b,String reason) {return new Part(b,0,0,0,reason);}
    private static Part estimate(Blueprint b,BattleMap map,List<Plot> existing,Function<Blueprint,String> check) {
        if(b.protects(map))return deny(b,"Дорога, граница или объект");
        var common=new java.util.HashSet<Integer>();
        for(var site:existing) {
            var other=site.plan;
            if(!b.intersects(other))continue;
            boolean roof=b.kind()==Kind.ROOF && other.kind()==Kind.DITCH && site.ready && site.health>0;
            if(!roof && !(b.kind().cut() && other.kind().cut()))return deny(b,"Занято сооружением");
            for(int x=b.minX();x<=b.maxX();x++)for(int z=b.minZ();z<=b.maxZ();z++)
                if(other.covers(x,z))common.add(x*Grid.LONG_LENGTH+z);
        }
        int full=b.size()*b.depth(), units=full;
        if(b.kind()==Kind.ROOF && common.size()!=full)return deny(b,"Нужна готовая траншея");
        if(b.kind().cut())units-=common.size();
        if(units==0)return deny(b,DUPLICATE);
        String blocked=check.apply(b);
        if(blocked!=null && !blocked.isEmpty())return deny(b,blocked);
        int per=b.kind().line()?4*b.depth():full;
        return new Part(b,Math.ceilDiv(b.kind().cost*units,per),Math.ceilDiv(b.kind().reinforced()*units,per),
                Math.ceilDiv(b.kind().duration*units,per),"");
    }
    public static Quote quote(Stroke stroke,BattleMap map,List<Plot> existing,int basic,int steel,Function<Blueprint,String> check) {
        var parts=new ArrayList<Part>();
        int available=basic,strong=steel,need=0,metal=0,time=0,count=0,index=0;
        for(var plan:stroke.plans()) {
            Part p=(stroke.removed&(1<<index++))==0 ? estimate(plan,map,existing,check):deny(plan,"Пропуск");
            if(p.allowed()) {
                need+=p.cost;metal+=p.reinforced;
                if(p.cost>available || p.reinforced>strong)p=new Part(plan,p.cost,p.reinforced,p.ticks,"Нет материалов");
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
