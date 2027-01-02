package ru.lastbahmut.client;

import ru.lastbahmut.maps.Grid;
import net.minecraft.client.gui.GuiGraphics;
import ru.lastbahmut.api.Board;
import ru.lastbahmut.engineering.Blueprint;
import ru.lastbahmut.engineering.Blueprint.Kind;
import ru.lastbahmut.engineering.Planner;
import static ru.lastbahmut.client.Ink.*;
import static ru.lastbahmut.client.FrontClient.board;

/** Unsigned strokes stay on this client until the player explicitly submits one. */
final class Drafting {
    private final TacticalMap map;
    private Planner.Stroke stroke;
    private boolean drawing;
    private int turn=2;
    Kind tool;
    int store, priority=3;
    boolean active;
    boolean aiming;
    private int gunId;
    Planner.Quote quote;
    private static final String[] FACING={"Север","Восток","Юг","Запад"};
    Drafting(TacticalMap map) {this.map=map;}

    void choose(Kind kind) {
        clear();
        tool=kind;
        if(map.lens.scale()<3)map.lens.near(map.lens.x(),map.lens.z(),100);
    }
    void clear(){drawing=false;stroke=null;quote=null;}
    void stop(){clear();tool=null;}
    boolean placed(){return stroke!=null;}
    String facing(){return FACING[turn];}
    String dimensions(){return stroke==null?"":stroke.x()+" / "+stroke.z()+(tool.line()?"   ·   "+stroke.blocks()+" бл.":"");}
    void rotate() {
        turn=(turn+1)%4;
        if(stroke!=null)stroke=stroke.rotate();
    }
    Board.Storage stock() {
        var list=board.field().workshop().stores();
        for(var s:list)if(s.id()==store)return s;
        store=0;
        return list.getFirst();
    }
    void cycle() {
        var list=board.field().workshop().stores();
        store=list.get((list.indexOf(stock())+1)%list.size()).id();
    }
    String command() {return stroke.command(priority)+" "+store;}
    String estimate() {
        var source=stock();
        var work=quote.estimate(board.field().workshop().crew(),source.x(),source.z());
        return (work.workers()==0?"Вручную":"Бригада "+work.workers()+" · рейсов "+work.trips())
                +" · ≈ "+Board.time(work.seconds()*20L);
    }
    boolean press(double u,double v,int key) {
        if(!active || tool==null || key==2 || !map.inside(u,v) || map.overOverview(u,v)
                || !map.lens.contains(u-map.x,v-map.y))return false;
        int x=map.wx(u),z=map.wz(v);
        if(key==1) {
            if(stroke!=null) {
                int i=0;
                for(var b:stroke.plans()) {
                    if(b.covers(x,z)) {stroke=stroke.toggle(i);return true;}
                    i++;
                }
            }
            clear();
            return true;
        }
        stroke=new Planner.Stroke(tool,x,z,turn,tool.line()?4:1,0);
        map.tx=map.tz=-1;
        drawing=true;
        return true;
    }
    boolean drag(double u,double v) {
        if(!drawing || !active || stroke==null)return false;
        if(tool.line() && map.lens.contains(u-map.x,v-map.y)) {
            stroke=stroke.extend(map.wx(u),map.wz(v));
            turn=stroke.turn();
        }
        return true;
    }
    boolean release(){
        boolean was=drawing;
        drawing=false;
        return was;
    }
    private String check(Blueprint p) {
        for(var mark:board.marks())if(mark.kind().equals("loft")
                && p.intersects(new Blueprint(Kind.GUN,mark.x(),mark.z(),0,1)))return "На участке штаб";
        var info=board.field().workshop();
        if(info.preparation() && p.maxZ()>=Grid.depth(map.chart.map.length()))return "Закрыто до наступления";
        int sector=Grid.slot(p.x(),p.z(),map.chart.map);
        if((info.control()&(1<<sector))==0)return "Нет контроля или снабжения";
        if(p.kind()==Kind.ROOF)return null;
        var atlas=map.chart.atlas;
        for(int x=p.minX();x<=p.maxX();x++)
            for(int z=p.minZ();z<=p.maxZ();z++)
                if(!atlas.clear(x,z))return "На плане есть препятствие";
        return null;
    }

    Board.Gun gun() {
        var guns=board.field().workshop().guns();
        if(guns.isEmpty())return null;
        for(var gun:guns)if(gun.id()==gunId)return gun;
        // A vanished explicit choice cannot transfer its target to the next cannon.
        if(gunId!=0) {
            map.tx=map.tz=-1;
            return null;
        }
        gunId=guns.getFirst().id();
        return guns.getFirst();
    }
    void focusGun(Board.Gun selected) {
        gunId=selected.id();
        var p=selected.plan();
        map.tx=map.tz=-1;
        map.lens.near(p.x()+110*p.forwardX(),p.z()+110*p.forwardZ(),460);
    }
    void nextGun() {
        var guns=board.field().workshop().guns();
        if(guns.isEmpty())return;
        var current=gun();
        focusGun(guns.get(current==null?0:(guns.indexOf(current)+1)%guns.size()));
    }
    String range(Board.Gun gun,int x,int z) {
        try {
            ru.lastbahmut.engineering.Shell.fire(gun.plan(),x,z,0);
            return "";
        } catch(IllegalArgumentException ex) {return ex.getMessage();}
    }
    private void fireArc(GuiGraphics g,Board.Gun gun,int mx,int my) {
        var p=gun.plan();
        double angle=Math.atan2(p.forwardZ(),p.forwardX());
        int cx=map.sx(p.x()),cz=map.sy(p.z());
        for(int i=-60;i<=60;i++) {
            double a=angle+Math.toRadians(i);
            boolean edge=Math.abs(i)==60;
            for(double r=40;r<=240;r+=edge?4:200) {
                int x=map.sx(p.x()+Math.cos(a)*r),z=map.sy(p.z()+Math.sin(a)*r);
                box(g,x-1,z-1,3,3,0x990c161b);
                box(g,x,z,2,2,r<=40?RED:GOLD);
            }
        }
        int tx=map.tx,tz=map.tz;
        if(tx<0 && map.inside(mx,my) && !map.overOverview(mx,my)){tx=map.wx(mx);tz=map.wz(my);}
        if(tx<0)return;
        int targetX=map.sx(tx),targetZ=map.sy(tz);
        if(map.inside(targetX,targetZ)){
            int col=range(gun,tx,tz).isEmpty()?GOLD:RED;
            for(int sign:new int[]{-1,1}){
                box(g,targetX+(sign>0?6:-12),targetZ,7,1,col);
                box(g,targetX,targetZ+(sign>0?6:-12),1,7,col);
            }
        }
        int dx=map.sx(tx)-cx,dz=map.sy(tz)-cz;
        double length=Math.hypot(dx,dz);
        int color=range(gun,tx,tz).isEmpty()?GOLD:RED;
        for(double k=4;k<length;k+=5)box(g,cx+(int)(dx*k/length),cz+(int)(dz*k/length),2,2,color);
    }
    private void outline(GuiGraphics g,Blueprint b,int tint,boolean arrow) {
        int l=map.x+map.lens.u(b.minX()),t=map.y+map.lens.v(b.minZ());
        int r=map.x+map.lens.u(b.maxX()+1),d=map.y+map.lens.v(b.maxZ()+1);
        int w=Math.max(2,r-l),h=Math.max(2,d-t);
        if(l>map.x+map.w || t>map.y+map.h || r<map.x || d<map.y)return;
        box(g,l,t,w,h,0x88000000|(tint&0xffffff));
        frame(g,l-1,t-1,w+2,h+2,0xd4162830);
        frame(g,l,t,w,h,tint);
        if(b.kind().cut() && map.lens.scale()>=3 && tint!=RED && tint!=SOFT) {
            int u=b.x()+b.forwardZ()*b.firingSide();
            int v=b.z()-b.forwardX()*b.firingSide();
            int px=map.sx(u),pz=map.sy(v);
            box(g,px-2,pz-2,5,5,INK);
            box(g,px-1,pz-1,3,3,GOLD);
        }
        if(!arrow)return;
        int fx=b.forwardX(),fz=b.forwardZ();
        int a=(l+r)/2+fx*(w/2+6),c=(t+d)/2+fz*(h/2+6);
        for(int i=0;i<5;i++) {
            int side=i/2;
            box(g,a+fx*(3-i)-Math.abs(fz)*side,c+fz*(3-i)-Math.abs(fx)*side,
                    1+Math.abs(fz)*side*2,1+Math.abs(fx)*side*2,INK);
        }
    }
    void paint(GuiGraphics g,int mx,int my) {
        var info=board.field().workshop();
        if(aiming && gun()!=null)fireArc(g,gun(),mx,my);
        if(map.lens.scale()>=1.2)for(var site:info.plots()) {
            int tint=site.ready()?site.health()>0?BLUE:RED:GOLD;
            outline(g,site.plan(),tint,false);
        }
        if(!active || tool==null)return;
        if(stroke==null && (!map.inside(mx,my) || map.overOverview(mx,my) || !map.lens.contains(mx-map.x,my-map.y))){
            quote=null;
            return;
        }
        var preview=stroke==null?new Planner.Stroke(tool,map.wx(mx),map.wz(my),turn,tool.line()?4:1,0):stroke;
        var supply=stock();
        quote=Planner.quote(preview,map.chart.map,info.plots(),supply.basic(),supply.steel(),this::check);
        int index=0;
        for(var part:quote.parts()) {
            var b=part.plan();
            boolean skip=part.error().equals("Пропуск");
            int tint=skip?SOFT:part.allowed()?SEA:part.missing()?GOLD:RED;
            outline(g,b,tint,!skip && (!tool.line() || index==0));
            if(map.lens.scale()>=3 && preview.blocks()>4) {
                int cx=(map.sx(b.minX())+map.sx(b.maxX()))/2;
                int cz=(map.sy(b.minZ())+map.sy(b.maxZ()))/2;
                int sign=index%2==0?1:-1;
                int a=cx+(b.forwardX()!=0?sign*17:0), c=cz+(b.forwardZ()!=0?sign*17:0);
                box(g,Math.min(a,cx),Math.min(c,cz),Math.abs(a-cx)+1,Math.abs(c-cz)+1,INK);
                badge(g,a,c,7,INK,tint);
                mid(g,skip?"×":""+(index+1),a,c-4,tint);
            }
            if(b.covers(map.wx(mx),map.wz(my)))map.hint="№"+(index+1)+"  "+(part.allowed()?
                    b.kind().title+" · "+part.ticks()/20+" с":part.error());
            index++;
        }
    }
}
