package ru.lastbahmut.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import ru.lastbahmut.api.Board;
import ru.lastbahmut.api.Board.Mark;
import ru.lastbahmut.maps.*;
import java.util.*;
import static ru.lastbahmut.client.Ink.*;

final class TacticalMap {
    static boolean sites=true, forces=true, intel=true, routes=true, grid=true;
    static final List<Mark> pins=new ArrayList<>();
    static String campaign="";
    private static MapPosition saved;
    static void clear() { pins.clear(); campaign=""; saved=null; }
    private final List<int[]> labels=new ArrayList<>();
    private final List<Mark> shown=new ArrayList<>();
    private final boolean mini;
    final Drafting draft=new Drafting(this);
    MapLens lens;
    Chart chart;
    int x,y,w,h,tx=-1,tz=-1;
    long selected;
    CommandPanel panel;
    private boolean append,pick;
    private int ox,oy,ow,oh;
    String hint="";
    private boolean fresh;
    private boolean dragging, moved,overviewDrag;
    private double px,py;
    TacticalMap(boolean mini) { this.mini=mini; }

    void remember(Board board) {
        if(!mini && lens!=null && chart!=null && board!=null && board.member() && board.phase().equals("ACTIVE")
                && board.campaignId().equals(campaign) && board.profile().equals(chart.map.id()))
            saved=MapPosition.capture(campaign,board.profile(),lens,tx,tz);
    }

    void bounds(String id,int x,int y,int w,int h) {
        this.x=x;this.y=y;this.w=w;this.h=h;
        if(chart==null || !chart.map.id().equals(id)) {
            chart=Chart.get(id);lens=new MapLens(chart.map.width(),chart.map.length());
            tx=tz=-1;fresh=true;draft.stop();
            dragging=overviewDrag=false;ow=0;
        }
        lens.resize(w,h);
        if(!mini && fresh && saved!=null && saved.restore(campaign,id,lens,w,h)) {
            tx=saved.tx();tz=saved.tz();
            fresh=false;
        }
    }
    void focus(Board b) {
        var spawn=chart.map.spawn(true);
        var player=Minecraft.getInstance().player;
        boolean self=b.member() && player!=null;
        double cx=self?player.getX():spawn.x(), cz=self?player.getZ():spawn.z();
        if(mini) lens.near(cx,cz,128);
        else lens.near(cx,cz,Math.min(190,chart.map.width()));
    }
    void region(Board b) {
        int length=chart.map.length(), width=chart.map.width();
        var player=Minecraft.getInstance().player;
        double z=b.member() && player!=null ? player.getZ() : chart.map.spawn(true).z();
        if(length==480 && z<90) lens.near(width/2.,Math.min(133,16+width*.5*h/w),width);
        else lens.near(width/2.,z,Math.min(width,Math.max(285,225.*w/h)));
    }
    int sx(double wx) { return x+lens.u(wx+.5); }
    int sy(double wz) { return y+lens.v(wz+.5); }
    int wx(double mx) {return (int)Math.floor(lens.worldX(mx-x));}
    int wz(double my) {return (int)Math.floor(lens.worldZ(my-y));}
    boolean inside(double mx,double my) {return hit(mx,my,x,y,w,h);}
    boolean overOverview(double mx,double my) {return ow>0 && hit(mx,my,ox,oy,ow,oh);}
    void zoom(double mx,double my,double factor) {lens.zoom(mx-x,my-y,factor);}
    void overviewPoint(double mx,double my) {
        lens.center((mx-ox)*chart.map.width()/ow,(my-oy)*chart.map.length()/oh);
    }
    boolean press(double mx,double my,int key) {
        if(!inside(mx,my)) return false;
        if(key==0 && lens.overview() && mx<x+lens.u(0) && lens.u(0)>=58 && sy(0)<=my && my<sy(chart.map.length())) {
            int slice=chart.map.length()/Math.max(3,chart.map.sectors());
            double at=(wz(my)/slice+.5)*slice;
            lens.near(chart.map.width()/2.,at,Math.min(chart.map.width(),Math.max(260,220.*w/h)));
            return true;
        }
        if(overOverview(mx,my)) {overviewDrag=true;overviewPoint(mx,my);return true;}
        if(draft.press(mx,my,key))return true;
        if(key==1 && lens.contains(mx-x,my-y)) {
            if(!FrontClient.board.member())return true;
            int wx=wx(mx),wz=wz(my);
            if(!pins.removeIf(p->Math.hypot(p.x()-wx,p.z()-wz)*lens.scale()<10)) {
                if(pins.size()==8) pins.removeFirst();
                pins.add(new Mark(wx,wz,"Личная метка",GOLD,"pin"));
            }
            return true;
        }
        dragging=key==0 || key==2;moved=key!=0;
        append=key==0 && panel!=null && panel.commanding() && Screen.hasShiftDown();
        pick=key==0 && panel!=null && panel.commanding() && Screen.hasControlDown();
        px=mx;py=my;return true;
    }
    boolean drag(double mx,double my) {
        if(draft.drag(mx,my))return true;
        if(overviewDrag){overviewPoint(mx,my);return true;}
        if(!dragging)return false;
        if(moved || Math.hypot(px-mx,py-my)>2) {
            moved=true;lens.pan(mx-px,my-py);px=mx;py=my;
        }
        return true;
    }
    boolean release(double mx,double my) {
        if(draft.release())return true;
        if(!dragging && !overviewDrag) return false;
        if(dragging && !moved && inside(mx,my) && lens.contains(mx-x,my-y)) {
            if(pick && panel.commanding()) {
                double closest=12;
                long squad=0;
                for(var a:FrontClient.board.field().arrows()) {
                    double d=Math.hypot(sx(a.x())-mx,sy(a.z())-my);
                    if(d<closest) {closest=d;squad=a.id();}
                }
                if(squad!=0) panel.pick(squad);
            } else {
                tx=wx(mx);tz=wz(my);
                if(append) panel.stage(tx,tz);
            }
        }
        dragging=overviewDrag=false;
        return true;
    }
    void paint(GuiGraphics g, Board b, int mx,int my,float scale) {
        if(fresh){if(tx<0)region(b);fresh=false;}
        if(mini)focus(b);
        var map=chart.map;
        hint="";labels.clear();shown.clear();
        clip(g,x,y,w,h,scale);
        box(g,x,y,w,h,DEEP);
        int l=x+lens.u(0), t=y+lens.v(0), r=x+lens.u(map.width()), d=y+lens.v(map.length());
        if(!mini && (l>x || t>y)) {
            for(int i=0;i<w;i+=12) box(g,x+i,y,1,h,0x151f817b);
            for(int i=0;i<h;i+=12) box(g,x,y+i,w,1,0x151f817b);
        }
        if(!chart.ready()) {
            if(!mini)mid(g,"Составляем карту…",x+w/2,y+h/2,SOFT);
            unclip(g);return;
        }
        chart.draw(g,l,t,r-l,d-t);
        box(g,l,t,r-l,d-t,0x15111e22);
        if(mini) {
            miniature(g,b);
            unclip(g);
            frame(g,x,y,w,h,EDGE);
            return;
        }
        if(grid)grid(g,l,t,r,d);
        if(lens.overview())directory(g,b,mx,my,l,t,r);
        if(routes)roads(g,b);
        var route=SoloHud.route(b);
        if(route!=null) {
            if(routes)trail(g,route);
            SoloHud.marker(g,sx(route.next().x()),sy(route.next().z()),false);
        }
        var ride=b.field().transport();
        if(ride.aboard()) dotted(g,sx(ride.x()),sy(ride.z()),sx(ride.destinationX()),sy(ride.destinationZ()),GOLD);
        else if(panel!=null && panel.screen.tab==8) {
            var trip=panel.tripPreview();
            if(trip!=null)dotted(g,sx(trip.x()),sy(trip.z()),sx(trip.destinationX()),sy(trip.destinationZ()),GOLD);
        }
        if(routes && forces) for(var a:b.field().arrows()) if(chosen(a.id())) {
            if(!a.task().equals("follow"))order(g,a);
            var detail=b.field().commands().get(a.id());
            if(detail==null) continue;
            int prevX=a.toX(), prevZ=a.toZ();
            for(var stage:detail.queue()) {
                order(g,new Board.Arrow(a.id(),prevX,prevZ,stage.x(),stage.z(),stage.action()));
                prevX=stage.x();prevZ=stage.z();
            }
        }
        if(b.field().broken()){
            var p=map.point("bridge");
            badge(g,sx(p.x()),sy(p.z()),8,0xff842d28,RED);
            icon(g,"close",sx(p.x()),sy(p.z()),PAPER);
        }
        draft.paint(g,mx,my);
        if(tx>=0) {
            int a=sx(tx),c=sy(tz);
            frame(g,a-7,c-7,15,15,DEEP);frame(g,a-8,c-8,17,17,GOLD);
            box(g,a-12,c,25,1,GOLD);box(g,a,c-12,1,25,GOLD);
        }
        hud(g);
        if(!lens.overview()) overview(g); else ow=0;
        if(sites) for(var m:chart.sites) {
            if(m.kind().equals("bridge")&&b.field().broken())continue;
            shown.add(m);
        }
        for(var m:b.marks()) {
            if(m.kind().startsWith("straggler/") && (!forces || panel!=null && panel.commanding()
                    && b.squads().stream().noneMatch(k->chosen(k) && m.kind().equals("straggler/"+k))))continue;
            boolean on=switch(m.kind()){
                case "intel","stale","loft","pigeon" -> intel;
                case "squad","wagon","friend","work" -> forces;
                default -> true;
            };
            if(draft.active && m.kind().equals("work") && lens.scale()>2)continue;
            if(m.kind().equals("soloStatus"))continue;
            if(m.kind().equals("mission")) {
                if(route==null)SoloHud.marker(g,sx(m.x()),sy(m.z()),false);
                continue;
            }
            if(on)shown.add(m);
        }
        if(b.member())shown.addAll(pins);
        // Place the top priority symbols first, keeping a clear ring around each.
        shown.sort(Comparator.comparingInt(m->m.kind().startsWith("straggler/")?1:switch(m.kind()) {
            case "priority","desk","return"->-1;
            case "player"->0;
            case "pin","care","intel","wagon","friend"->1;
            case "magnet","flag","hospital","bridge"->2;
            case "squad","stale","work","base","mill"->3;
            default->4;
        }));
        double best=110;
        record Symbol(Mark mark,int x,int y){}
        List<Symbol> large=new ArrayList<>();
        for(var m:shown) {
            int a=sx(m.x()), c=sy(m.z());
            if(!hit(a,c,x,y,w,h))continue;
            if(overOverview(a,c))continue;
            double distance=Math.pow(mx-a,2)+Math.pow(my-c,2);
            if(distance<best) {best=distance;hint=m.label()+"   X "+m.x()+"   Z "+m.z();}
            if(m.kind().equals("player")) {
                labels.add(new int[]{a-9,c-9,19,19});
                continue;
            }
            int ink=m.color();
            boolean late=m.kind().startsWith("straggler/");
            if(m.kind().equals("priority") || m.kind().equals("return")) {
                int halo=12;
                frame(g,a-halo,c-halo,2*halo+1,2*halo+1,INK);
                corners(g,a-halo,c-halo,2*halo+1,2*halo+1);
            }
            int radius=7;
            boolean compact=!late && lens.scale()<.62 && !m.kind().equals("priority") && !m.kind().equals("return") && !m.kind().equals("desk") && !m.kind().equals("intel") && !m.kind().equals("pin")
                    && !m.kind().equals("care") && !m.kind().equals("wagon");
            if(!available(a-radius,c-radius,15,15) && (late||m.kind().equals("wagon")||m.kind().equals("care"))) {
                for(int[] offset:new int[][]{{0,20},{-21,0},{21,0},{0,-20},{-21,20},{21,20}}) {
                    int dx=offset[0],dy=offset[1];
                    if(!available(a+dx-7,c+dy-7,15,15)) continue;
                    box(g,Math.min(a,a+dx),c,Math.abs(dx)+1,1,INK);
                    box(g,a+dx,Math.min(c,c+dy),1,Math.abs(dy)+1,INK);
                    a+=dx;c+=dy;
                    if(hit(mx,my,a-7,c-7,15,15))hint=m.label()+"   X "+m.x()+"   Z "+m.z();
                    break;
                }
            }
            if(compact || !available(a-radius,c-radius,15,15)) {
                if(available(a-2,c-2,5,5)) {
                    badge(g,a,c,3,ink,DEEP);
                    labels.add(new int[]{a-3,c-3,7,7});
                }
                continue;
            }
            badge(g,a,c,radius,INK,ink);
            if(late){box(g,a-1,c-4,3,5,ink);box(g,a-1,c+2,3,2,ink);}
            else icon(g,m.kind().equals("return")?"flag":m.kind(),a,c,ink);
            labels.add(new int[]{a-7,c-7,15,15});large.add(new Symbol(m,a,c));
        }
        for(var symbol:large) {
            var m=symbol.mark();
            String name=m.label();
            int dot=name.indexOf(" · ");
            if(dot>=0)name=name.substring(0,dot);
            if(lens.scale()<1 && m.kind().equals("point"))continue;
            tag(g,name,symbol.x(),symbol.y(),m.color());
        }
        if(forces && panel!=null && panel.commanding())commandMarks(g,b,mx,my);
        if(b.member() && Minecraft.getInstance().player!=null) {
            var p=Minecraft.getInstance().player;
            int a=sx(p.getX()-.5), c=sy(p.getZ()-.5);
            if(!overOverview(a,c)) heading(g,a,c,p.getYRot(),7);
        }

        unclip(g);
        frame(g,x,y,w,h,EDGE);
    }
    private void trail(GuiGraphics g,HamletGuide.Guide route) {
        var points=route.path();
        for(int i=1;i<points.size();i++) {
            var a=points.get(i-1);
            var c=points.get(i);
            dotted(g,sx(a.x()),sy(a.z()),sx(c.x()),sy(c.z()),GOLD);
        }
    }

    /** HUD signs are derived afresh from this recipient's board, before any large-map filtering. */
    private void miniature(GuiGraphics g,Board b) {
        var player=Minecraft.getInstance().player;
        if(!b.member() || player==null)return;
        int px=Math.clamp(sx(player.getX()-.5)-x,7,w-8);
        int py=Math.clamp(sy(player.getZ()-.5)-y,7,h-8);
        var signs=new ArrayList<MiniMap.Pin>();
        var route=SoloHud.route(b);
        var ride=b.field().transport();
        if(route!=null) {
            trail(g,route);
            waypoint(signs,px,py,route.next().x(),route.next().z());
        } else if(ride.aboard()) {
            dotted(g,sx(ride.x()),sy(ride.z()),sx(ride.destinationX()),sy(ride.destinationZ()),GOLD);
            waypoint(signs,px,py,ride.destinationX(),ride.destinationZ());
        } else {
            var goal=MiniMap.goal(b.marks(),SoloHud::tracking,b.field().casualty());
            if(goal!=null)waypoint(signs,px,py,goal.x(),goal.z());
            else roads(g,b);
        }
        if(b.field().broken()) {
            var bridge=chart.map.point("bridge");
            badge(g,sx(bridge.x()),sy(bridge.z()),5,0xff842d28,RED);
            icon(g,"close",sx(bridge.x()),sy(bridge.z()),PAPER);
        }
        for(var site:chart.sites)if(site.kind().equals("hospital"))plot(signs,site);
        for(var mark:b.marks())plot(signs,mark);
        var layout=MiniMap.layout(signs,px,py,w,h);
        for(var placed:layout) {
            var pin=placed.pin();
            if(placed.x()==pin.x() && placed.y()==pin.y())continue;
            box(g,x+Math.min(pin.x(),placed.x()),y+pin.y(),Math.abs(pin.x()-placed.x())+1,1,DEEP);
            box(g,x+placed.x(),y+Math.min(pin.y(),placed.y()),1,Math.abs(pin.y()-placed.y())+1,DEEP);
            box(g,x+pin.x()-1,y+pin.y()-1,3,3,DEEP);
            box(g,x+pin.x(),y+pin.y(),1,1,pin.sign().color);
        }
        for(var placed:layout)symbol(g,x+placed.x(),y+placed.y(),placed.pin().sign());
        heading(g,x+px,y+py,player.getYRot(),5);
    }

    private void waypoint(List<MiniMap.Pin> signs,int px,int py,int tx,int tz) {
        var point=MiniMap.destination(px,py,sx(tx)-x,sy(tz)-y,w,h);
        signs.add(new MiniMap.Pin(MiniMap.Sign.GOAL,point.x(),point.y()));
    }

    private void plot(List<MiniMap.Pin> signs,Mark m) {
        var sign=MiniMap.sign(m);
        if(sign==null)return;
        int u=sx(m.x()),v=sy(m.z());
        if(hit(u,v,x,y,w,h))signs.add(new MiniMap.Pin(sign,u-x,v-y));
    }

    private static void symbol(GuiGraphics g,int x,int y,MiniMap.Sign sign) {
        for(int stroke=1;stroke>=0;stroke--)for(int row=0;row<7;row++) {
            int bits=sign.row(row);
            for(int col=0;col<7;) {
                if((bits & (64>>col))==0){col++;continue;}
                int first=col++;
                while(col<7 && (bits & (64>>col))!=0)col++;
                box(g,x+first-3-stroke,y+row-3-stroke,col-first+2*stroke,1+2*stroke,stroke==1?DEEP:sign.color);
            }
        }
    }

    private boolean chosen(long id) {
        return panel!=null && panel.commanding()?panel.chosen(id):selected==0||selected==id;
    }

    private void commandMarks(GuiGraphics g,Board b,int mx,int my) {
        for(var a:b.field().arrows()) if(chosen(a.id())) {
            int u=sx(a.x()),v=sy(a.z());
            if(inside(u,v) && !overOverview(u,v)) {
                frame(g,u-10,v-10,21,21,SEA);
                if(hit(mx,my,u-10,v-10,21,21)) hint="№"+a.id()+" · "+OrderWheel.label(a.task())+" · Ctrl + ЛКМ  выбор";
            }
            var plan=b.field().commands().get(a.id());
            if(plan==null)continue;
            if(routes) {
                int i=0;
                for(var step:plan.queue()) {
                    i++;
                    u=sx(step.x());v=sy(step.z());
                    if(!inside(u,v)||overOverview(u,v))continue;
                    int color=step.gate()==ru.lastbahmut.military.CommandPlan.Gate.SIGNAL?GOLD:SEA;
                    badge(g,u,v,7,INK,color);
                    mid(g,""+i,u,v-4,color);
                    if(hit(mx,my,u-9,v-9,19,19))hint="№"+a.id()+" · этап "+i+" · "+OrderWheel.label(step.action())
                            +" · "+step.gate().label;
                }
            }
            if(lens.scale()>=3) for(var post:plan.posts()) {
                u=sx(post.x());v=sy(post.z());
                if(!inside(u,v)||overOverview(u,v))continue;
                int color=switch(post.role()) {
                    case "Бойница","Стрелок" -> GOLD;
                    case "Медик" -> SEA;
                    case "Вход","Щит" -> RED;
                    default -> BLUE;
                };
                int r=lens.scale()>=6?2:1;
                box(g,u-r-1,v-r-1,2*r+3,2*r+3,INK);
                box(g,u-r,v-r,2*r+1,2*r+1,color);
                if(hit(mx,my,u-r-1,v-r-1,2*r+3,2*r+3))hint="Отряд №"+a.id()+" · "+post.role()+" №"+post.fighter();
            }
        }
    }

    /** In overview the side margins are a sector index, never valid order coordinates. */
    private void directory(GuiGraphics g,Board b,int mx,int my,int left,int top,int right) {
        int margin=left-x;
        if(margin<58)return;
        var m=chart.map;
        int count=m.sectors()>0?m.sectors():3;
        int slice=m.length()/count;
        int dx=Math.min(margin-7,112);
        int xx=left-dx-3;
        for(int i=0;i<count;i++){
            int row=top+lens.v((i+.5)*slice)-lens.v(0);
            boolean hover=mx<left && mx>=xx && Math.abs(my-row)<11;
            String name=m.sectors()==0?List.of("Погрузка","Переправа","Госпиталь").get(i):"Сектор "+(i+1);
            int color=hover?GOLD:PAPER;
            if(hover)box(g,xx,row-10,dx-3,21,SURFACE);
            if(dx>89) {
                text(g,name,xx+4,row-6,color);
                int u=xx+4;
                for(var mark:b.marks()) if(mark.kind().equals("flag") && mark.z()/slice==i){
                    box(g,u,row+4,13,3,mark.color());u+=15;
                }
                end(g,""+(i*slice+slice/2),left-10,row-5,SOFT);
                box(g,left-8,row,8,1,EDGE);
            } else end(g,fit(name,dx-6),left-6,row-4,color);
        }
        if(margin>=84 && h>190) {
            int u=right+10,v=y+50;
            String[] keys={"friend","flag","wagon","hospital","work","intel","pin"};
            String[] names={"Союзник","Рубеж","Обоз","Госпиталь","Стройка","Разведка","Метка"};
            int[] colors={SEA,BLUE,GOLD,SEA,SOFT,RED,GOLD};
            for(int i=0;i<keys.length;i++){
                icon(g,keys[i],u+4,v+4,colors[i]);text(g,names[i],u+16,v,SOFT);v+=17;
            }
        }
        if(hit(mx,my,x,y,margin,h))hint="Нажмите, чтобы приблизить участок";
    }
    /** A dashed sight line denotes an order, not a pathfinder or a reported enemy trace. */
    private void order(GuiGraphics g, Board.Arrow a) {
        dotted(g,sx(a.x()),sy(a.z()),sx(a.toX()),sy(a.toZ()),a.task().equals("assault")?RED:0xff9affed);
    }
    private void dotted(GuiGraphics g,int x0,int y0,int x1,int y1,int tint) {
        double dist=Math.hypot(x1-x0,y1-y0);
        if(dist<(mini?2:15))return;
        double vx=(x1-x0)/dist,vy=(y1-y0)/dist;
        // Skip the invisible prefixes of long arrows at high zoom.
        double start=Math.max(mini?0:6,Math.hypot(x0-Math.clamp(x0,x,x+w),y0-Math.clamp(y0,y,y+h)));
        double stop=Math.min(dist-(mini?0:9),start+Math.hypot(w,h)+8);
        for(double k=start;k<stop;k+=7) {
            int u=(int)Math.round(x0+vx*k),v=(int)Math.round(y0+vy*k);
            if(!hit(u,v,x,y,w,h))continue;
            box(g,u-2,v-2,4,4,0xc4123339);box(g,u-1,v-1,2,2,tint);
        }
        if(mini)return;
        frame(g,x1-10,y1-10,21,21,INK);
        frame(g,x1-9,y1-9,19,19,tint);
    }
    private boolean available(int x,int y,int w,int h) {
        if(x<this.x+2 || y<this.y+2 || x+w>this.x+this.w-2 || y+h>this.y+this.h-2)return false;
        for(var a:labels) if(x<a[0]+a[2]+2 && x+w+2>a[0] && y<a[1]+a[3]+2 && y+h+2>a[1])return false;
        return true;
    }
    private void tag(GuiGraphics g,String name,int a,int c,int color) {
        int width=len(name)+8;
        int[][] options={{a+10,c-6},{a-width-10,c-6},{a-width/2,c+10},{a-width/2,c-22}};
        for(var option:options) {
            int u=option[0],v=option[1];
            if(!available(u,v,width,12))continue;
            labels.add(new int[]{u,v,width,12});
            box(g,u,v,width,12,0xe2132126);
            box(g,u,v,1,12,color);text(g,name,u+4,v+2,PAPER);
            return;
        }
    }
    private static void heading(GuiGraphics g,int a,int c,float yaw,int size) {
        g.pose().pushPose();g.pose().translate(a,c,0);
        g.pose().mulPose(com.mojang.math.Axis.ZP.rotationDegrees(yaw+180));
        for(int i=-size;i<=size;i++) {
            int k=(i+size)/3;
            box(g,-k-1,i-1,k*2+3,3,DEEP);
        }
        for(int i=-size;i<=size;i++) {
            int k=(i+size)/3;
            box(g,-k,i,2*k+1,1,PAPER);
            if(i>=size-2) box(g,i-size,i,2*(size-i)+1,1,INK);
        }
        g.pose().popPose();
    }

    private void grid(GuiGraphics g,int l,int t,int r,int d) {
        int step=gridStep(48);
        int start=Math.max(0,wx(x)/step*step), end=Math.min(chart.map.width(),wx(x+w)+1);
        for(int i=start;i<=end;i+=step) {
            int a=sx(i);
            box(g,a,t,1,d-t,0x3821393c);
            if(a>x+15 && a<x+w-42) mid(g,""+i,a,Math.max(y,t)+4,0xff364544);
        }
        for(int j=Math.max(0,wz(y)/step*step);j<=Math.min(chart.map.length(),wz(y+h)+1);j+=step) {
            int b=sy(j);
            box(g,l,b,r-l,1,0x3821393c);
            if(b>y+18 && b<y+h-27)text(g,""+j,Math.max(x,l)+4,b-4,0xff364544);
        }
    }
    private int gridStep(int min) {
        for(int k:new int[]{5,10,20,25,50,100,200,250,500})if(k*lens.scale()>=min)return k;
        return 1000;
    }
    private void roads(GuiGraphics g, Board b) {
        boolean bad=b.field().broken()||b.field().closed();
        for(String route:List.of("detour","main")){
            boolean primary=route.equals("main");
            if(mini && primary==bad)continue;
            var list=chart.map.route(route);
            for(int i=1;i<list.size();i++){
                var a=list.get(i-1);var c=list.get(i);
                if(!primary && Math.min(a.z(),c.z())<chart.map.point("yard").z() ||
                        !primary && Math.max(a.z(),c.z())>chart.map.point("ward").z())continue;
                int color=primary ? (bad?RED:GOLD) : (bad?GOLD:0xffe6f4f3);
                boolean vertical=a.x()==c.x();
                int start=vertical?Math.min(sy(a.z()),sy(c.z())):Math.min(sx(a.x()),sx(c.x()));
                int stop=vertical?Math.max(sy(a.z()),sy(c.z())):Math.max(sx(a.x()),sx(c.x()));
                int edge=vertical?sx(a.x()):sy(a.z());
                if(vertical ? (edge<x || edge>=x+w) : (edge<y || edge>=y+h))continue;
                int size=primary!=bad?9:5;
                for(int v=start;v<stop;v+=13) {
                    if(v<(vertical?y:x)-13 || v>(vertical?y+h:x+w))continue;
                    int u=vertical?edge:v,t=vertical?v:edge,k=Math.min(size,stop-v);
                    box(g,u-1,t-1,vertical?4:k+2,vertical?k+2:4,0xae222f2d);
                    box(g,u,t,vertical?2:k,vertical?k:2,color);
                }
            }
        }
    }
    private void overview(GuiGraphics g) {
        oh=Math.min(h/3,120); ow=Math.max(19,oh*chart.map.width()/chart.map.length());
        ox=x+w-ow-9;oy=y+h-oh-9;
        panel(g,ox-3,oy-3,ow+6,oh+6,INK,SOFT);
        chart.draw(g,ox,oy,ow,oh);
        int a=ox+(int)Math.round(Math.max(0,lens.worldX(0))*ow/chart.map.width());
        int c=oy+(int)Math.round(Math.max(0,lens.worldZ(0))*oh/chart.map.length());
        int r=ox+(int)Math.round(Math.min(chart.map.width(),lens.worldX(w))*ow/chart.map.width());
        int d=oy+(int)Math.round(Math.min(chart.map.length(),lens.worldZ(h))*oh/chart.map.length());
        box(g,ox,oy,ow,c-oy,0x990c161b);box(g,ox,d,ow,oy+oh-d,0x990c161b);
        box(g,ox,c,a-ox,d-c,0x990c161b);box(g,r,c,ox+ow-r,d-c,0x990c161b);
        frame(g,a,c,Math.max(3,r-a),Math.max(3,d-c),GOLD);
        labels.add(new int[]{ox-4,oy-4,ow+8,oh+8});
    }
    private void hud(GuiGraphics g) {
        int a=x+w-19,c=y+26;
        box(g,a-11,c-19,23,36,0xd9132126);
        mid(g,"С",a,c-16,GOLD);
        for(int i=0;i<11;i++) {
            int k=i/2;
            box(g,a-k,c-5+i,k+1,1,PAPER);box(g,a+1,c-5+i,k,1,GOLD);
            box(g,a-k,c+14-i,2*k+1,1,0xff839c95);
        }
        box(g,a-8,c+4,17,1,SOFT);
        labels.add(new int[]{a-12,c-19,25,37});
        int step=gridStep(32);
        int length=(int)(step*lens.scale()), v=y+h-17;
        int width=length+len(step+" бл.")+18;
        box(g,x+7,v-4,width,15,0xe0122024);
        box(g,x+12,v+4,length,2,PAPER); box(g,x+12,v+4,length/2,2,GOLD);
        box(g,x+12,v,1,6,GOLD);box(g,x+11+length,v,1,6,PAPER);
        text(g,step+" бл.",x+length+18,v,PAPER);
        labels.add(new int[]{x+7,v-4,width,15});
    }
}
