package ru.lastbahmut.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import ru.lastbahmut.api.Board;
import ru.lastbahmut.api.Board.Mark;
import ru.lastbahmut.maps.*;
import java.util.*;
import org.lwjgl.glfw.GLFW;
import ru.lastbahmut.client.cartography.MapEvents;
import ru.lastbahmut.client.cartography.MapMenu;
import ru.lastbahmut.client.cartography.MapSurvey;
import ru.lastbahmut.client.cartography.SquadFrame;
import static ru.lastbahmut.client.ui.Texts.get;
import static ru.lastbahmut.client.Ink.*;

final class TacticalMap {
    static boolean sites=true, forces=true, intel=true, routes=true, grid=false;
    static final List<Mark> pins=new ArrayList<>();
    static String campaign="";
    private static MapPosition saved;
    // 0 is the surface, positive numbers are server sections. A negative value is a printed Y slice.
    private static int floor;
    private static MapEvents events=new MapEvents();
    static void clear() {
        pins.clear();campaign="";saved=null;
        events=new MapEvents();
        MapSurvey.reset();floor=0;
        sites=forces=intel=routes=true;grid=false;
    }
    static void observe(Board b) {
        if(!b.member() || !b.phase().equals("ACTIVE") || !campaign.equals(b.campaignId())) {
            MapSurvey.reset();floor=0;events=new MapEvents();return;
        }
        MapSurvey.bind(campaign,b.profile(),b.width(),b.length(),b.revision());
        var bridge=Chart.get(b.profile()).map.point("bridge");
        events.observe(b.marks(),b.field().broken() || b.field().closed(),bridge.x(),bridge.z(),b.ticks());
    }
    private final List<int[]> labels=new ArrayList<>();
    private final List<Mark> shown=new ArrayList<>();
    private final boolean mini;
    final Drafting draft=new Drafting(this);
    MapLens lens;
    Chart chart;
    int x,y,w,h,tx=-1,tz=-1;
    long selected;
    CommandPanel panel;
    private record View(int x,int y,int w,int h,double centerX,double centerZ,double scale) {}
    private record Target(Mark mark,int x,int y,int w,int h) {}
    private static final Set<String> FRONT_SITES=Set.of("bridge","base","hospital","mill");
    private final List<Target> targets=new ArrayList<>();
    private MapMenu menu;
    private View painted,view;
    private Mark pressed;
    private long pressedSquad;
    private List<Long> routeSelection=List.of();
    private final List<Chart.Ladder> visibleLadders=new ArrayList<>();
    private Board source;
    private int button=-1,choice;
    private double px,py,dx,dy,clickX,clickY;
    private long clickTime=-1000;
    private boolean append,shift,ctrl,panning,moved,overviewDrag;
    private int ox,oy,ow,oh;
    String hint="";
    private boolean fresh,drawnRoute,drawnIntent;
    TacticalMap(boolean mini) { this.mini=mini; }

    void remember(Board board) {
        if(!mini && lens!=null && chart!=null && board!=null && board.member() && board.phase().equals("ACTIVE")
                && board.campaignId().equals(campaign) && board.profile().equals(chart.map.id()))
            saved=MapPosition.capture(campaign,board.profile(),lens,tx,tz);
    }

    void bounds(String id,int x,int y,int w,int h) {
        if(this.x!=x || this.y!=y || this.w!=w || this.h!=h)cancelGesture();
        this.x=x;this.y=y;this.w=w;this.h=h;
        if(chart==null || !chart.map.id().equals(id)) {
            chart=Chart.get(id);lens=new MapLens(chart.map.width(),chart.map.length());
            tx=tz=-1;fresh=true;draft.stop();
            cancelGesture();ow=0;
        }
        lens.resize(w,h);
        if(!mini && fresh && saved!=null && saved.restore(campaign,id,lens,w,h)) {
            tx=saved.tx();tz=saved.tz();
            fresh=false;
        }
    }
    void focus(Board b) {
        if(!mini)surface();
        var spawn=chart.map.spawn(true);
        var player=Minecraft.getInstance().player;
        boolean self=b.member() && player!=null;
        double cx=self?player.getX():spawn.x(), cz=self?player.getZ():spawn.z();
        if(mini) lens.near(cx,cz,128);
        else lens.near(cx,cz,Math.min(190,chart.map.width()));
    }
    void region(Board b) {
        if(!mini)surface();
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
    void zoom(double mx,double my,double factor) {
        menu=null;
        lens.zoom(mx-x,my-y,factor);
        if(lens.scale()<1)surface();
    }
    void overviewPoint(double mx,double my) {
        lens.center((mx-ox)*chart.map.width()/ow,(my-oy)*chart.map.length()/oh);
    }
    String help() {
        if(menu!=null)return get("map.help.menu");
        if(floor<0)return get("map.help.plan");
        if(floor!=0)return get("map.help.upper");
        if(boxing())return get("map.help.box",boxed().size());
        if(panel!=null && panel.routeMode())return get("map.help.route");
        return get(canSelect()?"map.help.command":"map.help.target");
    }

    private boolean canSelect() {
        return floor==0 && forces && panel!=null && panel.selectionAllowed() && !draft.active && !draft.aiming;
    }

    void focusSquad(Board b) {
        Board.Arrow first=null;
        for(var a:b.field().arrows()) {
            if(!b.squads().contains(a.id()))continue;
            if(first==null)first=a;
            if(chosen(a.id())) {first=a;break;}
        }
        if(first==null)panel.screen.feedback(get("map.no_squad"));
        else {surface();forces=true;lens.near(first.x()+.5,first.z()+.5,104);}
    }

    void focusEvent(Board b) {
        var e=events.last();
        if(e==null)panel.screen.feedback(get("map.unknown"));
        else {surface();if(e.danger())intel=true;lens.near(e.x()+.5,e.z()+.5,152);}
    }

    void clearSelection() {
        cancelGesture();
        tx=tz=-1;
        if(panel!=null)panel.selectSquads(List.of());
    }

    void cancelGesture() {
        button=-1;
        menu=null;
        pressed=null;
        pressedSquad=0;
        routeSelection=List.of();
        source=null;
        draft.release();
        moved=panning=overviewDrag=false;
    }

    private boolean boxing() {return moved && button==0 && !panning && !overviewDrag && pressed==null && canSelect();}
    private List<SquadFrame.Dot> dots(Board b) {
        if(!canSelect())return List.of();
        return SquadFrame.visible(b,lens,w,h).stream().filter(d->!overOverview(x+d.u(),y+d.v())).toList();
    }

    private List<Long> boxed() {
        var b=FrontClient.board;
        var ids=SquadFrame.boxed(dots(b),id->false,px-x,py-y,dx-x,dy-y);
        if(!shift)return ids;
        return b.squads().stream().filter(id->ids.contains(id) || panel.explicitSquad(id)
                && b.field().commands().containsKey(id) && b.field().commands().get(id).mobile()).toList();
    }

    private long squadAt(Board b,Mark mark,double mx,double my) {
        if(!canSelect())return 0;
        if(mark!=null) {
            if(!mark.kind().equals("squad"))return 0;
            // A displaced label selects only an unambiguous unit at its anchor.
            long match=0;
            for(var a:b.field().arrows()) {
                if(mark.x()!=a.x() || mark.z()!=a.z() || !b.squads().contains(a.id()))continue;
                var plan=b.field().commands().get(a.id());
                if(match!=0 || plan==null || !plan.mobile() || plan.demobilizing())return 0;
                match=a.id();
            }
            return match;
        }
        var dots=dots(b);
        long id=SquadFrame.nearest(dots,mx-x,my-y);
        return id!=0 && dots.stream().anyMatch(d->d.id()==id && d.mobile())?id:0;
    }

    private Mark at(double mx,double my) {
        if(!transform().equals(painted))return null;
        for(var a:targets)if(hit(mx,my,a.x,a.y,a.w,a.h))return a.mark;
        return null;
    }
    private View transform(){return new View(x,y,w,h,lens.x(),lens.z(),lens.scale());}

    boolean press(double mx,double my,int key) {
        if(!inside(mx,my) || key<0 || key>2)return false;
        if(menu!=null) {
            var popup=menu;
            menu=null;
            if(key==0)apply(popup,popup.row(mx,my));
            return true;
        }
        if(button!=-1){cancelGesture();return true;}
        if(key==0 && lens.overview() && mx<x+lens.u(0) && lens.u(0)>=58 && sy(0)<=my && my<sy(chart.map.length())) {
            int slice=chart.map.length()/Math.max(3,chart.map.sectors());
            double center=(wz(my)/slice+.5)*slice;
            lens.near(chart.map.width()/2.,center,Math.min(chart.map.width(),Math.max(260,220.*w/h)));
            return true;
        }
        if(overOverview(mx,my)) {
            if(key!=1){button=key;overviewDrag=true;overviewPoint(mx,my);}
            return true;
        }
        boolean pan=key==2 || key==0 && Screen.hasAltDown();
        if(!pan && floor==0 && draft.press(mx,my,key)) {
            if(key==0)button=0;
            return true;
        }
        if(!pan && !lens.contains(mx-x,my-y))return true;
        var mark=floor!=0?null:at(mx,my);
        if(key==1) {
            if(!FrontClient.board.member() || !exists(mark,FrontClient.board))return true;
            int u=mark==null?wx(mx):mark.x(), v=mark==null?wz(my):mark.z();
            int planY=0;
            if(transform().equals(painted))for(var ladder:visibleLadders) {
                if(!hit(mx,my,sx(ladder.x())-4,sy(ladder.z())-5,9,11))continue;
                u=ladder.x();v=ladder.z();
                planY=-floor==ladder.high()?ladder.low():ladder.high();
                break;
            }
            if(floor==0 && mark==null && planY==0 && !pinned(u,v))addPin(u,v);
            menu=MapMenu.open(u,v,(int)mx,(int)my,x,y,w,h,mark,floor,survey(),planY);
            choice=-1;
            return true;
        }
        pressed=mark;
        source=FrontClient.board;
        view=transform();
        button=key;
        shift=Screen.hasShiftDown();
        ctrl=Screen.hasControlDown();
        append=shift && panel!=null && panel.routeMode();
        if(append)routeSelection=source.squads().stream().filter(panel::chosen).toList();
        if(!pan)pressedSquad=squadAt(source,pressed,mx,my);
        panning=pan;
        px=dx=mx;py=dy=my;
        return true;
    }

    boolean drag(double mx,double my) {return drag(mx,my,button);}
    boolean drag(double mx,double my,int key) {
        if(button<0 || button!=key)return false;
        if(draft.drag(mx,my))return true;
        if(overviewDrag){overviewPoint(mx,my);return true;}
        moved|=Math.hypot(px-mx,py-my)>3;
        if(panning)lens.pan(mx-dx,my-dy);
        dx=mx;dy=my;
        return true;
    }

    boolean release(double mx,double my) {return release(mx,my,button);}
    boolean release(double mx,double my,int key) {
        if(button<0 || key!=button)return false;
        try {
            if(draft.release() || overviewDrag || panning || source==null)return true;
            var b=FrontClient.board;
            if(b==null || !inside(mx,my) || !view.equals(transform()) || !source.campaignId().equals(b.campaignId())
                    || !source.phase().equals(b.phase()) || source.member()!=b.member()
                    || source.field().casualty()!=b.field().casualty() || !source.squads().equals(b.squads()))return true;
            dx=mx;dy=my;
            moved|=Math.hypot(px-mx,py-my)>3;
            if((append || pressedSquad!=0 || boxing()) && (!source.squadRevisions().equals(b.squadRevisions())
                    || shift!=Screen.hasShiftDown() || ctrl!=Screen.hasControlDown())) {
                panel.screen.feedback(get("map.focus"));
                return true;
            }
            if(moved) {
                if(boxing())panel.selectSquads(boxed());
                return true;
            }
            if(!lens.contains(mx-x,my-y) || overOverview(mx,my))return true;
            if(!Objects.equals(pressed,at(mx,my)) || !exists(pressed,b))return true;
            int u=pressed==null||draft.aiming?wx(px):pressed.x(), v=pressed==null||draft.aiming?wz(py):pressed.z();
            long now=net.minecraft.Util.getMillis();
            boolean repeat=now-clickTime<=300 && Math.hypot(px-clickX,py-clickY)<=4;
            if(repeat) {
                clickTime=-1;
                if(!append && !shift && !ctrl)zoom(px,py,1.8);
                return true;
            }
            clickTime=now;clickX=px;clickY=py;
            if(floor!=0)return true;
            if(append) {
                if(panel.routeMode() && source.revision()==b.revision()
                        && routeSelection.equals(b.squads().stream().filter(panel::chosen).toList())
                        && source.field().commands().equals(b.field().commands()) && !b.paused() && !b.field().casualty()) {
                    tx=u;tz=v;
                    panel.stage(u,v);
                } else panel.screen.feedback(get("map.focus"));
                return true;
            }
            if(canSelect() && (ctrl || shift || pressed==null || pressed.kind().equals("squad"))) {
                long id=squadAt(b,pressed,px,py);
                if(id!=pressedSquad){panel.screen.feedback(get("map.focus"));return true;}
                if(id!=0) {
                    if(ctrl)panel.pick(id);
                    else if(!shift)panel.selectSquads(List.of(id));
                    else panel.selectSquads(b.squads().stream().filter(k->k==id || panel.explicitSquad(k))
                            .filter(k->b.field().commands().containsKey(k) && b.field().commands().get(k).mobile()).toList());
                    return true;
                }
                if(ctrl || shift)return true;
            }
            tx=u;tz=v;
            if(pressed!=null && panel!=null && !draft.aiming && !draft.active && !pins.contains(pressed))
                panel.inspect(pressed);
            return true;
        } finally {cancelGesture();}
    }

    private boolean exists(Mark m,Board b) {
        return m==null || b.marks().contains(m) || chart.sites().contains(m) || pins.contains(m);
    }

    private boolean pinned(int u,int v){return pins.stream().anyMatch(p->p.x()==u && p.z()==v);}
    private static boolean guiding(int u,int v) {
        var p=SoloHud.waypoint();
        return p!=null && p.x()==u && p.z()==v;
    }
    private void addPin(int u,int v) {
        if(pins.size()>=8) {
            var old=pins.removeFirst();
            if(guiding(old.x(),old.z()))SoloHud.clearPoint();
        }
        pins.add(new Mark(u,v,get("map.personal"),GOLD,"pin"));
    }

    private void apply(MapMenu m,int row) {
        menu=null;
        if(row<0 || row>=m.actions().size())return;
        var b=FrontClient.board;
        if(b==null || !b.member() || m.floor()!=floor || !exists(m.mark(),b)) {
            if(panel!=null)panel.screen.feedback(get("map.focus"));
            return;
        }
        int u=m.x(),v=m.z();
        switch(m.actions().get(row)) {
            case SHOW -> {
                tx=u;tz=v;
                if(m.mark()!=null && !pins.contains(m.mark()))panel.inspect(m.mark());
                else panel.inspect(tx,tz);
            }
            case GUIDE -> {
                if(guiding(u,v))SoloHud.clearPoint();
                else SoloHud.trackPoint(u,v);
            }
            case PIN -> {
                if(pins.removeIf(p->p.x()==u && p.z()==v)) {
                    if(guiding(u,v))SoloHud.clearPoint();
                } else addPin(u,v);
            }
            case ZOOM -> lens.near(u+.5,v+.5,84);
            case SURFACE -> surface();
            case PLAN -> {
                if(m.nextY()<=0)return;
                floor=-m.nextY();
                tx=tz=-1;
                draft.clear();
                lens.near(u+.5,v+.5,Math.min(64,w/lens.scale()));
            }
            case FLOOR -> {
                var relief=survey();
                var cell=relief==null?null:relief.at(u,v,m.nextFloor());
                if(cell==null || cell.y()!=m.nextY())return;
                floor=m.nextFloor();
                tx=tz=-1;
                draft.clear();
                if(lens.scale()<2)lens.near(u+.5,v+.5,110);
            }
        }
    }

    boolean contextKey(int key) {
        if(menu==null) {
            if(key==GLFW.GLFW_KEY_ESCAPE && button>=0){cancelGesture();return true;}
            if(key==GLFW.GLFW_KEY_ESCAPE && floor!=0){surface();return true;}
            return false;
        }
        switch(key) {
            case GLFW.GLFW_KEY_ESCAPE -> cancelGesture();
            case GLFW.GLFW_KEY_DOWN,GLFW.GLFW_KEY_TAB -> choice=menu.cycle(choice,1);
            case GLFW.GLFW_KEY_UP -> choice=menu.cycle(choice,-1);
            case GLFW.GLFW_KEY_ENTER,GLFW.GLFW_KEY_KP_ENTER -> {if(choice>=0)apply(menu,choice);}
            default -> {return false;}
        }
        return true;
    }

    private void popup(GuiGraphics g,int mx,int my) {
        var m=menu;
        hint="";
        int u=m.left(),v=m.top(),width=MapMenu.WIDTH;
        panel(g,u,v,width,MapMenu.ROW*(1+m.actions().size())+1,DEEP,BRASS);
        String title=m.mark()==null?"X "+m.x()+"   Z "+m.z():caption(m.mark());
        text(g,fit(title,width-10),u+5,v+5,GOLD);
        for(int i=0;i<m.actions().size();i++) {
            String name=switch(m.actions().get(i)) {
                case SHOW -> get("map.show");
                case GUIDE -> get(guiding(m.x(),m.z())?"map.unguided":"map.guide");
                case PIN -> get(pinned(m.x(),m.z())?"map.unpin":"map.pin");
                case ZOOM -> get("map.zoom");
                case SURFACE -> get("map.surface");
                case FLOOR -> get("map.levels",m.nextY());
                case PLAN -> get("map.plan",m.nextY());
            };
            v+=MapMenu.ROW;
            boolean hot=m.row(mx,my)==i || choice==i;
            if(hot)box(g,u+1,v,width-2,MapMenu.ROW,HOVER);
            text(g,fit(name,width-10),u+5,v+5,hot?GOLD:PAPER);
        }
    }

    void paint(GuiGraphics g, Board b, int mx,int my,float scale) {
        if(fresh){if(tx<0)region(b);fresh=false;}
        if(mini)focus(b);
        else if(lens.overview() || lens.scale()<1 || floor>0 && (survey()==null || survey().empty()))surface();
        if(menu!=null && (!b.member() || menu.floor()!=floor || !exists(menu.mark(),b)))menu=null;
        var map=chart.map;
        hint="";labels.clear();shown.clear();targets.clear();visibleLadders.clear();
        drawnRoute=drawnIntent=false;
        if(!mini)painted=transform();
        clip(g,x,y,w,h,scale);
        box(g,x,y,w,h,DEEP);
        int l=x+lens.u(0), t=y+lens.v(0), r=x+lens.u(map.width()), d=y+lens.v(map.length());
        if(!mini && (l>x || t>y)) {
            for(int i=0;i<w;i+=12) box(g,x+i,y,1,h,0x151f817b);
            for(int i=0;i<h;i+=12) box(g,x,y+i,w,1,0x151f817b);
        }
        if(!chart.ready()) {
            if(!mini)mid(g,get("map.loading"),x+w/2,y+h/2,SOFT);
            unclip(g);return;
        }
        if(mini || floor>=0)chart.draw(g,l,t,r-l,d-t);
        // Printed routes go under observed works and damage, never on top of them.
        if(!mini && routes && floor==0 && !lens.overview())roads(g,b);
        terrain(g,mx,my);
        box(g,l,t,r-l,d-t,0x15111e22);
        if(mini) {
            miniature(g,b);
            unclip(g);
            frame(g,x,y,w,h,EDGE);
            return;
        }
        if(grid && !lens.overview())grid(g,l,t,r,d);
        if(floor!=0) {
            ow=0;
            hud(g);
            if(floor<0)access(g,mx,my);
            else altitudes(g);
            if(menu!=null)popup(g,mx,my);
            unclip(g);
            frame(g,x,y,w,h,EDGE);
            return;
        }
        if(lens.overview())directory(g,b,mx,my,l,t,r);
        var route=SoloHud.route(b);
        if(routes && !lens.overview() && route!=null) {
            trail(g,route);
            SoloHud.marker(g,sx(route.next().x()),sy(route.next().z()),false);
        }
        var ride=b.field().transport();
        if(routes && !lens.overview() && ride.aboard()) dotted(g,sx(ride.x()),sy(ride.z()),sx(ride.destinationX()),sy(ride.destinationZ()),GOLD);
        else if(routes && !lens.overview() && panel!=null && panel.screen.tab==8) {
            var trip=panel.tripPreview();
            if(trip!=null)journey(g,trip);
        }
        if(routes && forces && !lens.overview()) for(var a:b.field().arrows()) if(chosen(a.id())) {
            if(!a.task().equals("follow"))order(g,a);
            var detail=b.field().commands().get(a.id());
            if(detail==null) continue;
            int prevX=a.toX(), prevZ=a.toZ();
            for(var stage:detail.queue()) {
                order(g,new Board.Arrow(a.id(),prevX,prevZ,stage.x(),stage.z(),stage.action()));
                prevX=stage.x();prevZ=stage.z();
            }
        }
        if(b.field().broken() || b.field().closed()){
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
        if(sites) for(var m:chart.sites()) {
            if(m.kind().equals("bridge") && (b.field().broken() || b.field().closed()))continue;
            // Keep the live depot card instead of printing its static name a second time.
            if(m.kind().equals("crate") && b.marks().stream().anyMatch(a->a.kind().equals("crate")
                    && Math.abs(a.x()-m.x())<10 && Math.abs(a.z()-m.z())<10))continue;
            if(lens.overview() && !FRONT_SITES.contains(m.kind()))continue;
            shown.add(m);
        }
        Mark hoveredGoal=null;
        var goal=SoloHud.goal(b);
        for(var m:b.marks()) {
            if(m.kind().startsWith("straggler/") && (!forces || panel!=null && panel.commanding()
                    && b.squads().stream().noneMatch(k->chosen(k) && m.kind().equals("straggler/"+k))))continue;
            boolean on=switch(m.kind()){
                case "intel","loft","pigeon" -> intel;
                case "squad","wagon","friend" -> forces;
                case "work","crate","point","courtyard","hospital","base" -> sites;
                case "stale" -> false;
                default -> true;
            };
            if(draft.active && m.kind().equals("work") && lens.scale()>2)continue;
            if(m.kind().equals("soloStatus"))continue;
            if(m.kind().equals("stale")) {
                if(intel && grid && !lens.overview())oldReport(g,m,mx,my);
                continue;
            }
            if(m.kind().equals("mission") || m.kind().equals("duty")) {
                if((route==null || !routes || lens.overview()) && Objects.equals(goal,m)) {
                    int u=sx(m.x()),v=sy(m.z());
                    SoloHud.marker(g,u,v,false);
                    if(inside(mx,my) && !overOverview(mx,my) && hit(mx,my,u-11,v-11,23,23))hoveredGoal=m;
                }
                continue;
            }
            if(lens.overview() && !Objects.equals(goal,m) && !switch(m.kind()) {
                case "player","priority","desk","return","flag","magnet","squad","bridge","pin" -> true;
                default -> false;
            })continue;
            if(on)shown.add(m);
        }
        if(b.member())shown.addAll(pins);
        // Place the top priority symbols first, keeping a clear ring around each.
        shown.sort(Comparator.comparingInt(m->m.kind().startsWith("straggler/")?1:switch(m.kind()) {
            case "player"->-2;
            case "priority","desk","return"->-1;
            case "pin","care","intel","wagon","friend"->1;
            case "magnet","flag","hospital","bridge"->2;
            case "squad","stale","work","base","mill"->3;
            default->4;
        }));
        record Symbol(Mark mark,int x,int y){}
        List<Symbol> large=new ArrayList<>();
        for(var m:shown) {
            int a=sx(m.x()), c=sy(m.z());
            if(!hit(a,c,x,y,w,h))continue;
            if(overOverview(a,c))continue;
            if(m.kind().equals("player")) {
                labels.add(new int[]{a-9,c-9,19,19});
                continue;
            }
            int ink=m.color();
            boolean late=m.kind().startsWith("straggler/");
            int radius=7;
            boolean compact=!late && lens.scale()<.62 && !m.kind().equals("priority") && !m.kind().equals("return") && !m.kind().equals("desk") && !m.kind().equals("intel") && !m.kind().equals("pin")
                    && !m.kind().equals("care") && !m.kind().equals("wagon");
            if(!available(a-radius,c-radius,15,15) && (late || switch(m.kind()) {
                case "wagon","care","desk","priority","return" -> true;
                default -> false;
            })) {
                for(int[] offset:new int[][]{{0,20},{-21,0},{21,0},{0,-20},{-21,20},{21,20}}) {
                    int dx=offset[0],dy=offset[1];
                    if(!available(a+dx-7,c+dy-7,15,15)) continue;
                    box(g,Math.min(a,a+dx),c,Math.abs(dx)+1,1,INK);
                    box(g,a+dx,Math.min(c,c+dy),1,Math.abs(dy)+1,INK);
                    a+=dx;c+=dy;
                    break;
                }
            }
            if(compact || !available(a-radius,c-radius,15,15)) {
                if(available(a-2,c-2,5,5)) {
                    badge(g,a,c,3,ink,DEEP);
                    labels.add(new int[]{a-3,c-3,7,7});
                    targets.add(new Target(m,a-3,c-3,7,7));
                }
                continue;
            }
            if(m.kind().equals("priority") || m.kind().equals("return")) {
                int halo=10;
                frame(g,a-halo,c-halo,2*halo+1,2*halo+1,INK);
                corners(g,a-halo,c-halo,2*halo+1,2*halo+1);
            }
            targets.add(new Target(m,a-7,c-7,15,15));
            badge(g,a,c,radius,INK,ink);
            if(late){box(g,a-1,c-4,3,5,ink);box(g,a-1,c+2,3,2,ink);}
            else icon(g,m.kind().equals("return")?"flag":m.kind(),a,c,ink);
            labels.add(new int[]{a-7,c-7,15,15});large.add(new Symbol(m,a,c));
        }
        if(sites && lens.scale()>=3 && !draft.active)access(g,mx,my);
        for(var symbol:large) {
            var m=symbol.mark();
            if(lens.scale()<1 && m.kind().equals("point"))continue;
            if(lens.overview() && !m.kind().equals("priority") && !m.kind().equals("return"))continue;
            tag(g,m,abbreviated(m,b),symbol.x(),symbol.y(),m.color());
        }
        var hover=at(mx,my);
        if(hover!=null)hint=caption(hover)+"   X "+hover.x()+"   Z "+hover.z();
        if(canSelect())commandMarks(g,b,mx,my);
        altitudes(g);
        if(hoveredGoal!=null)
            hint=caption(hoveredGoal)+"   X "+hoveredGoal.x()+"   Z "+hoveredGoal.z();
        if(b.member() && Minecraft.getInstance().player!=null) {
            var p=Minecraft.getInstance().player;
            int a=sx(p.getX()-.5), c=sy(p.getZ()-.5);
            if(!overOverview(a,c)) heading(g,a,c,p.getYRot(),7);
        }

        if(boxing()) {
            int u=(int)Math.min(px,dx),v=(int)Math.min(py,dy),rw=(int)Math.abs(px-dx)+1,rh=(int)Math.abs(py-dy)+1;
            box(g,u,v,rw,rh,0x354297a2);
            frame(g,u,v,rw,rh,SEA);
            hint="";
        }
        if(menu!=null)popup(g,mx,my);
        unclip(g);
        frame(g,x,y,w,h,EDGE);
    }

    private String abbreviated(Mark m,Board board) {
        if(m.kind().equals("flag")) {
            int lane=Grid.lane(m.x(),chart.map.width());
            String key=switch(lane){case 0->"west";case 1->"center";default->"east";};
            return get("map.flag."+key,Grid.sector(m.z(),chart.map.length())+1);
        }
        if(m.kind().equals("magnet")) {
            for(boolean ally:new boolean[]{true,false}) {
                var magnets=chart.map.magnets(ally);
                for(int i=0;i<magnets.size();i++) {
                    var p=magnets.get(i);
                    if(p.x()==m.x() && p.z()==m.z())return get("map.magnet","I".repeat(i+1));
                }
            }
        }
        if(m.kind().equals("crate")) {
            for(var depot:board.field().workshop().stores()) {
                if(depot.id()!=0 && depot.x()==m.x() && depot.z()==m.z())
                    return get("map.depot",depot.id());
            }
        }
        if(m.kind().equals("squad")) {
            long id=0;
            for(var a:board.field().arrows())if(m.x()==a.x() && m.z()==a.z()){
                if(id!=0)return get("map.group","").strip();
                id=a.id();
            }
            if(id!=0)return squadName(board,id);
            return get("map.group","").strip();
        }
        var name=caption(m);
        if(m.kind().equals("pin"))return name;
        int dot=name.indexOf(" · ");
        return dot<0?name:name.substring(0,dot);
    }

    private String caption(Mark m) {
        return switch(m.kind()) {
            case "pin" -> pins.contains(m)?get("map.personal"):SoloHud.markLabel(m);
            case "squad" -> abbreviated(m,FrontClient.board);
            case "stale" -> get("map.stale")+" · "+get(m.published()?"map.published":"map.private");
            case "intel" -> report(m);
            default -> SoloHud.markLabel(m);
        };
    }

    private String report(Mark m) {
        String source=get(m.published()?"map.published":"map.private");
        var board=FrontClient.board;
        long seen=-1;
        if(board!=null)for(var fix:board.field().workshop().evidence()) {
            if(fix.x()!=m.x() || fix.z()!=m.z())continue;
            if(seen>=0 && seen!=fix.seen()) {seen=-1;break;}
            seen=fix.seen();
        }
        // Do not infer timestamps or authors by parsing the displayed text.
        if(seen>=0 && seen<=board.ticks())source+=" · "+get("map.age",Board.time(board.ticks()-seen));
        return source+" · "+SoloHud.markLabel(m);
    }

    /** Old contacts are only historical areas on the grid, with no target or exact coordinate. */
    private void oldReport(GuiGraphics g,Mark m,int mx,int my) {
        int x0=m.x()/20*20,z0=m.z()/20*20;
        int u=x+lens.u(x0),v=y+lens.v(z0);
        int right=x+lens.u(Math.min(chart.map.width(),x0+20));
        int bottom=y+lens.v(Math.min(chart.map.length(),z0+20));
        if(right<x || bottom<y || u>=x+w || v>=y+h)return;
        box(g,u,v,right-u,bottom-v,0x24352f26);
        frame(g,u,v,right-u,bottom-v,0xa48d897a);
        if(right-u>=14 && bottom-v>=14)icon(g,"clock",u+7,v+7,SOFT);
        if(hit(mx,my,u,v,right-u,bottom-v))hint=caption(m);
    }

    private void access(GuiGraphics g,int mx,int my) {
        for(var ladder:chart.ladders) {
            if(floor<0 && (-floor<ladder.low() || -floor>ladder.high()))continue;
            int u=sx(ladder.x()),v=sy(ladder.z());
            if(!available(u-4,v-5,9,11))continue;
            var live=survey();
            var cell=floor==0 && live!=null?live.at(ladder.x(),ladder.z(),0):null;
            if(cell!=null && switch(cell.feature()){
                case BLOCKED,WORK,DAMAGED,IMPASSABLE -> true;
                default -> false;
            })continue;
            labels.add(new int[]{u-4,v-5,9,11});
            visibleLadders.add(ladder);
            box(g,u-4,v-5,9,11,INK);
            box(g,u-3,v-4,1,9,GOLD);
            box(g,u+3,v-4,1,9,GOLD);
            for(int i=-3;i<=3;i+=3)box(g,u-2,v+i,5,1,PAPER);
            if(hit(mx,my,u-4,v-5,9,11))hint=get("map.up",ladder.low(),ladder.high())+" · "+get("map.section");
        }
    }

    int floor(){return floor;}
    void surface(){floor=0;}
    MapSurvey survey() {
        return MapSurvey.forMap(campaign,chart.map.id());
    }

    private void terrain(GuiGraphics g,int mx,int my) {
        int layer=mini?0:floor;
        if(!mini && lens.overview())return;
        if(layer>0)box(g,x,y,w,h,0xc617201c);
        int minX=Math.max(0,wx(x)),maxX=Math.min(chart.map.width()-1,wx(x+w));
        int minZ=Math.max(0,wz(y)),maxZ=Math.min(chart.map.length()-1,wz(y+h));
        var survey=survey();
        if(layer<0 || survey!=null && !survey.empty()) {
            var print=layer<0?chart.section(-layer):null;
            int side=print==null?MapSurvey.SIDE:16;
            for(int row=minZ/side;row<=maxZ/side;row++)for(int col=minX/side;col<=maxX/side;col++) {
                var runs=print==null?survey.runs(col,row,layer):print.runs(col,row);
                for(var run:runs) {
                    if(run.x()>maxX || run.x()+run.length()<=minX || run.z()<minZ || run.z()>maxZ)continue;
                    int u=lens.u(run.x()),v=lens.v(run.z());
                    int width=lens.u(run.x()+run.length())-u,height=lens.v(run.z()+1)-v;
                    box(g,x+u,y+v,Math.max(1,width),Math.max(1,height),run.argb());
                }
            }
        }
        if(mini)return;
        if(layer!=0) {
            var label=fit(layer<0?get("map.printed",-layer):get("map.layer",layer),w-60);
            box(g,x+6,y+6,len(label)+10,15,DEEP);
            text(g,label,x+11,y+10,layer<0?GOLD:PAPER);
            labels.add(new int[]{x+6,y+6,len(label)+10,15});
        }
        if(!inside(mx,my) || !lens.contains(mx-x,my-y) || panning || draft.active || layer<0)return;
        int u=wx(mx),v=wz(my);
        var c=survey==null?null:survey.at(u,v,layer);
        if(c==null) {
            if(layer==0 && lens.scale()>=3 && grid)hint=get("map.printed_ground",chart.atlas.feet(u,v));
            return;
        }
        var column=layer==0?survey.column(u,v):null;
        String name=get("map.terrain."+c.feature().name().toLowerCase(Locale.ROOT));
        if(column!=null && column.feet()==0) {
            hint=name+" · "+get("map.ground_height",c.y());
            return;
        }
        hint=name+" · Y "+c.y();
        if(column!=null && column.ground()!=column.feet())hint+=" · "+get("map.ground_height",column.ground());
        if(lens.scale()>=3) {
            int min=c.y(),max=c.y();
            for(int i=0;i<4;i++) {
                var n=survey.at(u+(i==0?-1:i==1?1:0),v+(i==2?-1:i==3?1:0),layer);
                if(n==null || n.feature()==MapSurvey.Feature.IMPASSABLE)continue;
                var adjacent=layer==0?survey.column(n.x(),n.z()):null;
                if(adjacent!=null && adjacent.feet()==0)continue;
                min=Math.min(min,n.y());max=Math.max(max,n.y());
            }
            if(min!=max)hint+=" · "+get("map.relief",min,max);
        }
    }

    private void altitudes(GuiGraphics g) {
        if(lens.scale()<3 || floor<0 || draft.active || draft.aiming || boxing())return;
        int step=gridStep(64);
        var live=survey();
        if(live==null && !grid)return;
        int minX=Math.max(0,wx(x)),maxX=Math.min(chart.map.width()-1,wx(x+w));
        int minZ=Math.max(0,wz(y)),maxZ=Math.min(chart.map.length()-1,wz(y+h));
        for(int i=(minX+step-1)/step*step;i<=maxX;i+=step)
            for(int j=(minZ+step-1)/step*step;j<=maxZ;j+=step) {
                var cell=live==null?null:live.at(i,j,floor);
                if(cell==null && (floor!=0 || !grid))continue;
                var column=live==null || floor!=0?null:live.column(i,j);
                if(column!=null && column.feet()==0)continue;
                String value=cell!=null?"Y "+cell.y():"~"+chart.atlas.feet(i,j);
                int u=sx(i),v=sy(j),width=len(value)+6;
                if(!available(u-2,v-5,width,11))continue;
                labels.add(new int[]{u-2,v-5,width,11});
                box(g,u-2,v-5,width,11,0xac142226);
                text(g,value,u+1,v-4,cell==null?SOFT:PAPER);
            }
    }

    private void journey(GuiGraphics g,ru.lastbahmut.api.TransportView.Option trip) {
        var s=survey();
        var path=s==null?null:s.trip(trip.booking(),trip.x(),trip.z(),trip.destinationX(),trip.destinationZ());
        if(path==null) {
            dotted(g,sx(trip.x()),sy(trip.z()),sx(trip.destinationX()),sy(trip.destinationZ()),GOLD);
            estimate(g,get("map.intent"));
            return;
        }
        if(path.status()!=MapSurvey.Status.READY) {
            estimate(g,get("map.route."+path.status().name().toLowerCase(Locale.ROOT)));
            return;
        }
        for(int i=1;i<path.points().size();i++) {
            var a=path.points().get(i-1);
            var b=path.points().get(i);
            segment(g,sx(a.x()),sy(a.z()),sx(b.x()),sy(b.z()));
        }
        estimate(g,path.detourTicks()<0?get("map.eta",Board.time(path.ticks()+19)):
                get("map.detour",Board.time(path.ticks()+19),Board.time(path.detourTicks()+19)));
    }

    private void estimate(GuiGraphics g,String value) {
        String line=fit(value,w-80);
        int size=len(line)+14,u=x+(w-size)/2;
        box(g,u,y+6,size,16,DEEP);
        text(g,line,u+7,y+10,GOLD);
        labels.add(new int[]{u,y+6,size,16});
    }

    /** Continuous ink is reserved for a supplied polyline, dots for intention. */
    private void segment(GuiGraphics g,int x1,int y1,int x2,int y2) {
        if(Math.max(x1,x2)<x || Math.min(x1,x2)>x+w || Math.max(y1,y2)<y || Math.min(y1,y2)>y+h)return;
        int steps=Math.max(Math.abs(x2-x1),Math.abs(y2-y1));
        if(steps==0)return;
        double vx=(x2-x1)/(double)steps,vy=(y2-y1)/(double)steps;
        int start=Math.max(Math.abs(x1-Math.clamp(x1,x,x+w)),Math.abs(y1-Math.clamp(y1,y,y+h)));
        for(int k=start;k<=Math.min(steps,start+Math.max(w,h)+2);k+=2) {
            int u=(int)Math.round(x1+k*vx),v=(int)Math.round(y1+k*vy);
            if(!inside(u,v))continue;
            drawnRoute=true;
            box(g,u-2,v-2,5,5,INK);
            box(g,u-1,v-1,3,3,GOLD);
        }
    }

    private void trail(GuiGraphics g,HamletGuide.Guide route) {
        var points=route.path();
        for(int i=1;i<points.size();i++) {
            var a=points.get(i-1);
            var c=points.get(i);
            segment(g,sx(a.x()),sy(a.z()),sx(c.x()),sy(c.z()));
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
        if(route!=null && !b.field().casualty() && SoloHud.waypoint()==null && !ride.aboard()) {
            trail(g,route);
            waypoint(signs,px,py,route.next().x(),route.next().z());
        } else if(ride.aboard() && !b.field().casualty()) {
            dotted(g,sx(ride.x()),sy(ride.z()),sx(ride.destinationX()),sy(ride.destinationZ()),GOLD);
            waypoint(signs,px,py,ride.destinationX(),ride.destinationZ());
        } else {
            var goal=SoloHud.goal(b);
            if(goal!=null)waypoint(signs,px,py,goal.x(),goal.z());
            else roads(g,b);
        }
        if(b.field().broken() || b.field().closed()) {
            var bridge=chart.map.point("bridge");
            badge(g,sx(bridge.x()),sy(bridge.z()),5,0xff842d28,RED);
            icon(g,"close",sx(bridge.x()),sy(bridge.z()),PAPER);
        }
        var flash=events.flash(b.ticks());
        if(flash!=null) {
            var edge=MiniMap.destination(px,py,sx(flash.x())-x,sy(flash.z())-y,w,h);
            var sign=flash.danger()?MiniMap.Sign.DANGER:events.reopened()?MiniMap.Sign.OPEN:MiniMap.Sign.CHANGE;
            signs.add(new MiniMap.Pin(sign,edge.x(),edge.y()));
        }
        for(var site:chart.sites())if(site.kind().equals("hospital"))plot(signs,site);
        for(var mark:b.marks())if(!mark.kind().equals("stale"))plot(signs,mark);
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
        return panel!=null && panel.selectionAllowed()?panel.chosen(id):selected==id;
    }

    static String postRole(String role) {
        return switch(role) {
            case "Бойница" -> get("map.post.slit");
            case "Стрелок" -> get("map.post.rifle");
            case "Медик" -> get("map.post.medical");
            case "Вход" -> get("map.post.entrance");
            case "Щит" -> get("map.post.shield");
            case "Ремонт" -> get("map.post.repair");
            case "Укрытие" -> get("map.post.cover");
            case "Резерв" -> get("map.post.reserve");
            case "Прикрытие" -> get("map.post.support");
            case "Внешний дозор" -> get("map.post.guard");
            default -> role;
        };
    }

    private static String squadName(Board board,long id) {
        var order=board.squadOrders().get(id);
        return order==null || order.name().isBlank()?get("map.group",id):"№"+id+" · "+order.name();
    }

    private String squadHint(Board board,Board.Arrow a) {
        var plan=board.field().commands().get(a.id());
        String name=squadName(board,a.id());
        if(plan!=null && !plan.mobile())return get("map.post.garrison",name);
        var order=board.squadOrders().get(a.id());
        if(order==null)return get("map.squad",a.id(),OrderWheel.label(a.task()));
        var status=order.status();
        return get("map.squad_progress",name,OrderWheel.label(a.task()),status.arrived(),status.total());
    }

    private void commandMarks(GuiGraphics g,Board b,int mx,int my) {
        var selection=boxing()?boxed():List.<Long>of();
        for(var a:b.field().arrows()) {
            int u=sx(a.x()),v=sy(a.z());
            if(!b.squads().contains(a.id()))continue;
            if(inside(u,v) && !overOverview(u,v)) {
                if(boxing()?selection.contains(a.id()):chosen(a.id()))frame(g,u-10,v-10,21,21,SEA);
                if(available(u-6,v-6,13,13)){badge(g,u,v,6,INK,BLUE);icon(g,"squad",u,v,BLUE);}
                if(hit(mx,my,u-8,v-8,17,17)) {
                    var hovered=at(mx,my);
                    if(hovered==null || hovered.kind().equals("squad") && hovered.x()==a.x() && hovered.z()==a.z())
                        hint=squadHint(b,a);
                }
            }
            if(!chosen(a.id()))continue;
            var plan=b.field().commands().get(a.id());
            if(plan==null)continue;
            if(routes && !lens.overview()) {
                int i=0;
                for(var step:plan.queue()) {
                    i++;
                    u=sx(step.x());v=sy(step.z());
                    if(!inside(u,v)||overOverview(u,v))continue;
                    int color=step.gate()==ru.lastbahmut.military.CommandPlan.Gate.SIGNAL?GOLD:SEA;
                    badge(g,u,v,7,INK,color);
                    mid(g,""+i,u,v-4,color);
                    if(hit(mx,my,u-9,v-9,19,19))hint=get("map.stage",a.id(),i,OrderWheel.label(step.action()),
                            get("map.gate."+step.gate().name().toLowerCase(Locale.ROOT)));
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
                if(hit(mx,my,u-r-1,v-r-1,2*r+3,2*r+3))hint=get("map.post",a.id(),postRole(post.role()),post.fighter());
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
            String name=m.sectors()==0?get("map.site."+List.of("yard","ferry","hospital").get(i)):get("map.sector",i+1);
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
            String[] keys={"flag","squad","bridge","hospital","pin"};
            int[] colors={BLUE,BLUE,PAPER,SEA,GOLD};
            for(int i=0;i<keys.length;i++){
                String key=keys[i];
                if(key.equals("squad") && !forces || (key.equals("hospital") || key.equals("bridge")) && !sites
                        || key.equals("pin") && pins.isEmpty() && b.marks().stream().noneMatch(mark->mark.kind().equals("pin")))continue;
                icon(g,key,u+4,v+4,colors[i]);text(g,fit(get("map.legend."+key),margin-29),u+16,v,SOFT);v+=17;
            }
        }
        if(hit(mx,my,x,y,margin,h))hint=get("map.region");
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
            drawnIntent=true;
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
    private void tag(GuiGraphics g,Mark m,String name,int a,int c,int color) {
        name=fit(name,Math.clamp(w/4,66,156));
        int width=len(name)+8;
        int[][] options={{a+10,c-6},{a-width-10,c-6},{a-width/2,c+10},{a-width/2,c-22}};
        for(var option:options) {
            int u=option[0],v=option[1];
            if(!available(u,v,width,12))continue;
            labels.add(new int[]{u,v,width,12});
            targets.add(new Target(m,u,v,width,12));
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
    private int routeKey(GuiGraphics g,int u,int v,boolean solid) {
        String title=get(solid?"map.legend.route":"map.legend.intent");
        int width=23+len(title);
        if(u+width>x+w-Math.max(44,Math.min(h/3,120)*chart.map.width()/chart.map.length()+15))return u;
        box(g,u,v-4,width,15,0xe0122024);
        if(solid)box(g,u+4,v+3,11,2,GOLD);
        else for(int i=0;i<3;i++)box(g,u+4+i*4,v+3,2,2,SEA);
        text(g,title,u+18,v,PAPER);
        labels.add(new int[]{u,v-4,width,15});
        return u+width+3;
    }

    private void hud(GuiGraphics g) {
        int a=x+w-19,c=y+26;
        box(g,a-11,c-19,23,36,0xd9132126);
        mid(g,get("map.north"),a,c-16,GOLD);
        for(int i=0;i<11;i++) {
            int k=i/2;
            box(g,a-k,c-5+i,k+1,1,PAPER);box(g,a+1,c-5+i,k,1,GOLD);
            box(g,a-k,c+14-i,2*k+1,1,0xff839c95);
        }
        box(g,a-8,c+4,17,1,SOFT);
        labels.add(new int[]{a-12,c-19,25,37});
        int step=gridStep(32);
        int length=(int)(step*lens.scale()), v=y+h-17;
        String caption=get("map.scale",step);
        if(floor==0)caption+=" · "+get(lens.overview()?"map.view.front":lens.scale()>=3?"map.view.detail":"map.view.district");
        int width=length+len(caption)+18;
        box(g,x+7,v-4,width,15,0xe0122024);
        box(g,x+12,v+4,length,2,PAPER); box(g,x+12,v+4,length/2,2,GOLD);
        box(g,x+12,v,1,6,GOLD);box(g,x+11+length,v,1,6,PAPER);
        text(g,caption,x+length+18,v,PAPER);
        labels.add(new int[]{x+7,v-4,width,15});
        int edge=x+width+11;
        if(drawnRoute)edge=routeKey(g,edge,v,true);
        if(drawnIntent)routeKey(g,edge,v,false);
    }
}
