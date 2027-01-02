package ru.lastbahmut.client;

import ru.lastbahmut.maps.Grid;
import ru.lastbahmut.api.FieldExchange.Cell;
import ru.lastbahmut.api.WorkOffer;
import ru.lastbahmut.client.planning.WorkPreview;
import net.minecraft.client.gui.GuiGraphics;
import ru.lastbahmut.api.Board;
import ru.lastbahmut.engineering.Blueprint;
import ru.lastbahmut.engineering.Blueprint.Kind;
import ru.lastbahmut.engineering.Planner;
import static ru.lastbahmut.client.Ink.*;
import static ru.lastbahmut.client.planning.PlanText.tr;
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
    private static final String[] FACING={"north","east","south","west"};
    private Planner.Stroke quoted;
    private long revision;
    private int quotedStore;
    Drafting(TacticalMap map) {this.map=map;}

    void choose(Kind kind) {
        stop();
        tool=kind;
        if(map.lens.scale()<3)map.lens.near(map.lens.x(),map.lens.z(),100);
    }
    void clear(){drawing=false;stroke=null;quote=null;points.clear();debrisId="";}
    void stop(){clear();tool=null;work=null;}
    boolean placed(){return stroke!=null;}
    String facing(){return tr(FACING[turn]);}
    String dimensions(){return stroke==null?"":stroke.x()+" / "+stroke.z()+(tool.line()?"   ·   "+tr("blocks",stroke.blocks()):"");}
    void rotate() {
        turn=(turn+1)%4;
        if(stroke!=null)stroke=stroke.rotate();
        quote=null;
    }
    Board.Storage stock() {
        var list=board.field().workshop().stores();
        for(var s:list)if(s.id()==store)return s;
        if(store!=0)clear();
        store=list.getFirst().id();
        return list.getFirst();
    }
    void cycle() {
        var list=board.field().workshop().stores();
        store=list.get((list.indexOf(stock())+1)%list.size()).id();
        quote=null;
    }
    boolean canSubmit() {
        return !drawing && map.floor()==0 && placed() && stroke.equals(quoted) && quotedStore==store && revision==board.revision()
                && quote!=null && quote.accepted()>0 && !board.paused() && !board.field().casualty()
                && board.field().workshop().canPlan();
    }
    String balance() {
        var source=stock();
        return tr("balance",source.basic()-quote.basic(),source.steel()-quote.steel());
    }
    private static String issue(Planner.Part part) {
        String key=part.reason().key();
        return key.isEmpty()?part.error():net.minecraft.network.chat.Component.translatable(key).getString();
    }
    String obstacle() {
        if(map.floor()!=0)return tr("upstairs");
        for(int i=0;i<quote.parts().size();i++) {
            var part=quote.parts().get(i);
            if(!part.allowed() && (quoted.removed() & (1<<i))==0)
                return tr("section",i+1,issue(part));
        }
        return quote.accepted()==0?tr("none"):"";
    }
    String command() {return stroke.command(priority)+" "+store;}
    String estimate() {
        var source=stock();
        var work=quote.estimate(board.field().workshop().crew(),source.x(),source.z());
        return (work.workers()==0?tr("hand"):tr("crew",work.workers(),work.trips()))
                +" · ≈ "+Board.time(work.seconds()*20L);
    }
    // No controls are exposed until the recipient has a server-provided capability and survey.
    private WorkOffer.Kind work;
    private final java.util.List<Cell> points=new java.util.ArrayList<>();
    private String debrisId="";
    private WorkPreview.Selection selection() {return new WorkPreview.Selection(work,points,debrisId);}
    boolean drawingWork(){return work!=null;}

    /** Open a surveyed target from its map card. Only the estimate button contacts the server. */
    boolean beginAt(WorkOffer.Kind kind,int x,int z) {
        if(kind!=WorkOffer.Kind.DEBRIS && kind!=WorkOffer.Kind.REPAIR)return false;
        var source=WorkPreview.current(board);
        var survey=map.survey();
        if(source==null || !source.supports(kind) || source.waiting() || map.floor()!=0 || survey==null)return false;
        var column=survey.column(x,z);
        if(column==null)return false;
        var target=new WorkPreview.Selection(kind,java.util.List.of(new Cell(x,column.feet(),z)),
                kind==WorkOffer.Kind.DEBRIS?column.debrisId():"");
        if(!source.visible(target) || !WorkPreview.fits(target))return false;
        stop();
        work=kind;
        active=true;
        return markPoint(x,z,false);
    }

    private void inspect(WorkPreview source,WorkPreview.Selection selected,WorkPreview.Action action) {
        if(!active || work==null || !selected.equals(selection()))return;
        source.request(board,selected,action,ru.lastbahmut.network.Link::request);
    }
    private static String time(long ticks){return ticks<0?tr("works.unknown"):Board.time(ticks);}
    void workPanel(CommandPanel p) {
        var source=WorkPreview.current(board);
        if(!active || source==null || map.survey()==null || map.survey().empty())return;
        if(work==null) {
            var current=source.offer();
            if(current!=null && current.workId()>0) {
                p.tile(0,1,tr("works.job",current.workId())+" · "+current.progress()+"%",CommandPanel.ACTIVE,()->{
                    if(source!=WorkPreview.current(board) || source.offer()!=current)return;
                    stop();
                    work=current.kind();
                    points.addAll(current.points());
                    debrisId=current.debrisId();
                });
            }
            var kinds=java.util.Arrays.stream(WorkOffer.Kind.values()).filter(source::supports).toList();
            for(int i=0;i<kinds.size();i++) {
                var kind=kinds.get(i);
                int columns=i==kinds.size()-1 && i%2==0?1:2;
                p.tile(i%2,columns,tr("works."+kind.name().toLowerCase(java.util.Locale.ROOT)),CommandPanel.DEFAULT,()->{
                    stop();
                    work=kind;
                });
            }
            return;
        }
        if(!source.supports(work))return;
        p.tile(0,1,tr("works."+work.name().toLowerCase(java.util.Locale.ROOT)),CommandPanel.ACTIVE,this::stop);
        if(work==WorkOffer.Kind.SECTOR && !points.isEmpty())
            p.label(ru.lastbahmut.client.ui.Texts.get("map.sector",points.getFirst().z()+1),GOLD);
        if(source.waiting()) {
            p.wrap(tr("works.waiting"),SOFT);
            return;
        }
        var selected=selection();
        var offer=source.offer(selected);
        if(selected.complete() && (offer==null || offer.stage()==WorkOffer.Stage.QUOTE) && !source.visible(selected)) {
            p.wrap(tr("works.changed"),GOLD);
            p.tile(0,1,tr("works.clear"),CommandPanel.DEFAULT,this::clear);
            return;
        }
        if(offer==null) {
            p.wrap(tr(switch(work) {
                case AREA -> "works.rectangle";
                case ROAD -> "works.bends";
                case DEBRIS -> "works.debrisHint";
                default -> "works.choose";
            }),SOFT);
            if(!points.isEmpty() && work!=WorkOffer.Kind.SECTOR)
                p.label(tr("works.last",points.size(),points.getLast().y()),PAPER);
            boolean fits=WorkPreview.fits(selected);
            if(!fits)p.wrap(tr("works.tooLong"),GOLD);
            p.tile(0,1,tr("works.inspect"),fits && selected.complete() && !drawing?CommandPanel.PRIMARY:CommandPanel.LOCKED,
                    ()->inspect(source,selected,WorkPreview.Action.INSPECT));
        } else {
            p.key(tr("works."+offer.stage().name().toLowerCase(java.util.Locale.ROOT)));
            if(offer.stage()==WorkOffer.Stage.QUOTE) {
                p.line(tr("works.valid"),Board.time(offer.validUntilTick()-board.ticks()+19),SOFT);
            } else {
                if(offer.workId()>0)p.line(tr("works.job",offer.workId()),offer.progress()+"%",SEA);
                p.progress(offer.progress(),100,SEA);
                if(offer.canCancel())p.label(tr("works.team",offer.crew()),SOFT);
                if(offer.kind()==WorkOffer.Kind.ROAD || offer.kind()==WorkOffer.Kind.REPAIR)
                    p.line(tr("works.reserved"),Integer.toString(offer.reserved()),PAPER);
            }
            if(!offer.reasonKey().isBlank())p.wrap(net.minecraft.network.chat.Component.translatable(
                    offer.reasonKey(),offer.reasonArgs().toArray()).getString(),RED);
            var blocked=offer.blockedAt();
            if(blocked!=null) {
                p.wrap(tr("works.obstacle",blocked.x(),blocked.y(),blocked.z()),RED);
                p.tile(0,1,tr("works.locate"),CommandPanel.DEFAULT,()->p.focus(blocked.x(),blocked.z()));
                if(work==WorkOffer.Kind.ROAD)p.wrap(tr("works.roadHint"),SOFT);
            }
            int section=WorkPreview.firstBlocked(offer);
            if(section!=0)p.wrap(tr("works.section",section),RED);
            if(offer.stage()==WorkOffer.Stage.QUOTE) {
                if(work==WorkOffer.Kind.ROAD || work==WorkOffer.Kind.REPAIR) {
                    p.wrap(tr("works.price",offer.cost(),offer.available()),PAPER);
                    int left=offer.available()-offer.cost();
                    if(left<0)p.wrap(tr("works.short",-left),RED);
                    else if(offer.canAccept())p.wrap(tr("works.held",offer.cost(),left),SOFT);
                }
                p.wrap(tr("works.crew",offer.crew(),time(offer.ticks())),PAPER);
            }
            if(offer.trip()!=null) {
                var trip=offer.trip();
                p.wrap(tr("works.length",trip.length(),offer.sections().stream().filter(WorkOffer.Section::junction).count(),
                        offer.sections().stream().filter(WorkOffer.Section::bridge).count()),SOFT);
                p.wrap(tr("works.time",time(trip.before()),time(trip.after()),time(trip.detour())),PAPER);
                if(!WorkPreview.savesTime(trip))p.wrap(tr("works.no_gain"),GOLD);
                else if(trip.before()>=0)p.wrap(tr("works.saving",time(trip.before()-trip.after())),SEA);
            } else if(!offer.sections().isEmpty()) {
                var levels=offer.sections().stream().filter(s->!s.junction()).mapToInt(s->s.at().y()).summaryStatistics();
                if(levels.getCount()>0)p.wrap(tr("works.profile",levels.getCount(),levels.getMin(),levels.getMax(),
                        offer.sections().size()-levels.getCount()),SOFT);
                if(work==WorkOffer.Kind.ROAD && offer.stage()==WorkOffer.Stage.QUOTE)p.label(tr("works.noEta"),SOFT);
            }
            if(offer.objects()>0) {
                p.wrap(tr("works.objects",offer.objects()),PAPER);
                var estimate=offer.expected();
                if(estimate!=null)p.wrap(tr("works.expected",estimate.wood(),estimate.stone(),estimate.iron()),SOFT);
                var credited=offer.credited();
                if(credited!=null && offer.workId()>0)
                    p.wrap(tr("works.credited",credited.wood(),credited.stone(),credited.iron()),SEA);
            }
            if(WorkPreview.allowed(WorkPreview.Action.ACCEPT,selected,offer,board.ticks())) {
                p.wrap(tr("works.refund"),SOFT);
                p.tile(0,1,tr("works.accept",offer.offerId()),CommandPanel.PRIMARY,
                        ()->inspect(source,selected,WorkPreview.Action.ACCEPT));
            } else if(WorkPreview.allowed(WorkPreview.Action.CANCEL,selected,offer,board.ticks())) {
                p.wrap(tr("works.refund"),SOFT);
                p.tile(0,1,tr("works.stop",offer.workId()),CommandPanel.DANGER,
                        ()->inspect(source,selected,WorkPreview.Action.CANCEL));
            }
        }
        p.tile(0,1,tr("works.clear"),CommandPanel.DEFAULT,this::stop);
    }

    private boolean markPoint(int x,int z,boolean drag) {
        var survey=map.survey();
        var column=survey==null?null:survey.column(x,z);
        if(column==null || map.floor()!=0)return false;
        if(work==WorkOffer.Kind.DEBRIS) {
            if(column.debrisId().isBlank()) {
                points.clear();
                debrisId="";
                return false;
            }
            debrisId=column.debrisId();
        }
        var point=work==WorkOffer.Kind.SECTOR?new Cell(0,0,Grid.sector(z,map.chart.map.length())):
                new Cell(x,column.feet(),z);
        if(drag && work==WorkOffer.Kind.AREA) {
            if(points.size()==2)points.removeLast();
        } else if(work!=WorkOffer.Kind.ROAD)points.clear();
        if(points.isEmpty() || !points.getLast().equals(point)) {
            points.add(point);
            if(!WorkPreview.fits(selection())) {
                points.removeLast();
                if(map.panel!=null)map.panel.screen.feedback(tr("works.tooLong"));
                return false;
            }
        }
        return true;
    }

    private void showWork(GuiGraphics g,WorkPreview source,int mx,int my) {
        var offer=source.offer(selection());
        // The dotted guide connects only the player's own waypoints. Solid sections come from the server.
        if(work==WorkOffer.Kind.ROAD)for(int n=1;n<points.size();n++) {
            var a=points.get(n-1);
            var b=points.get(n);
            int x=map.sx(a.x()),y=map.sy(a.z()),dx=map.sx(b.x())-x,dy=map.sy(b.z())-y;
            double distance=Math.hypot(dx,dy);
            for(double d=7;d<distance-6;d+=5) {
                int u=x+(int)(dx*d/distance),v=y+(int)(dy*d/distance);
                if(map.inside(u,v))box(g,u,v,2,2,GOLD);
            }
        }
        int index=0;
        if(offer!=null)for(var part:offer.sections()) {
            if(!part.junction())index++;
            int x=map.sx(part.at().x()),y=map.sy(part.at().z());
            if(!map.inside(x,y))continue;
            if(hit(mx,my,x-3,y-3,7,7) && !map.overOverview(mx,my))
                map.hint=part.junction()?tr("works.connect",part.at().y()):tr("works.segment",index,part.at().y());
            if(part.blocked())mid(g,"!",x,y-4,RED);
            else box(g,x-1,y-1,3,3,part.bridge()?BLUE:part.junction()?SEA:GOLD);
        }
        if(work==WorkOffer.Kind.AREA && points.size()==2) {
            int x=map.sx(points.getFirst().x()),y=map.sy(points.getFirst().z());
            int u=map.sx(points.getLast().x()),v=map.sy(points.getLast().z());
            frame(g,Math.min(x,u),Math.min(y,v),Math.abs(u-x)+1,Math.abs(v-y)+1,GOLD);
        }
        if(work==WorkOffer.Kind.SECTOR && !points.isEmpty()) {
            int depth=Grid.depth(map.chart.map.length());
            int top=map.sy(points.getFirst().z()*depth);
            int bottom=map.sy((points.getFirst().z()+1)*depth);
            frame(g,map.sx(0),top,map.sx(map.chart.map.width())-map.sx(0),bottom-top,GOLD);
        }
        int i=0;
        for(var point:points) {
            if(work==WorkOffer.Kind.SECTOR)break;
            int x=map.sx(point.x()),y=map.sy(point.z());
            badge(g,x,y,6,INK,GOLD);
            mid(g,""+(++i),x,y-4,GOLD);
        }
        if(offer!=null && offer.blockedAt()!=null) {
            int x=map.sx(offer.blockedAt().x()),y=map.sy(offer.blockedAt().z());
            if(map.inside(x,y)) {
                badge(g,x,y,6,INK,RED);
                mid(g,"!",x,y-4,RED);
            }
        }
    }

    boolean press(double u,double v,int key) {
        if(!active || tool==null && work==null || key<0 || key>1 || !map.inside(u,v) || map.overOverview(u,v)
                || !map.lens.contains(u-map.x,v-map.y))return false;
        int x=map.wx(u),z=map.wz(v);
        if(work!=null) {
            if(key==1) {
                if(points.isEmpty())stop();else points.removeLast();
                if(points.isEmpty())debrisId="";
            } else drawing=markPoint(x,z,false) && work==WorkOffer.Kind.AREA;
            return true;
        }
        quote=null;
        if(key==1) {
            if(stroke!=null) {
                int i=0;
                for(var b:stroke.plans()) {
                    if(b.covers(x,z)) {stroke=stroke.toggle(i);drawing=false;return true;}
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
        if(!drawing || !active)return false;
        if(work==WorkOffer.Kind.AREA) {
            if(map.inside(u,v) && !map.overOverview(u,v))markPoint(map.wx(u),map.wz(v),true);
            return true;
        }
        if(stroke==null)return false;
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
        if(map.floor()!=0)return tr("upstairs");
        for(var mark:board.marks())if(mark.kind().equals("loft")
                && p.intersects(new Blueprint(Kind.GUN,mark.x(),mark.z(),0,1)))return tr("hq");
        var info=board.field().workshop();
        if(info.preparation() && p.maxZ()>=Grid.depth(map.chart.map.length()))return tr("prepare");
        int sector=Grid.slot(p.x(),p.z(),map.chart.map);
        if((info.control()&(1<<sector))==0)return tr("control");
        if(p.kind()==Kind.ROOF)return null;
        var atlas=map.chart.atlas;
        for(int x=p.minX();x<=p.maxX();x++)
            for(int z=p.minZ();z<=p.maxZ();z++)
                if(!atlas.clear(x,z))return tr("barrier");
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
        } catch(IllegalArgumentException ex) {return tr("fire");}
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
    private String elevation(Blueprint b) {
        var survey=map.survey();
        if(survey==null || survey.empty())return "";
        int low=Integer.MAX_VALUE,high=Integer.MIN_VALUE;
        for(int x=b.minX();x<=b.maxX();x++)for(int z=b.minZ();z<=b.maxZ();z++) {
            var c=survey.at(x,z,map.floor());
            if(c==null || c.feature()==ru.lastbahmut.client.cartography.MapSurvey.Feature.IMPASSABLE)return "";
            low=Math.min(low,c.y());
            high=Math.max(high,c.y());
        }
        return " · "+(low==high?tr("level",low):tr("slope",low,high));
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
        if(work!=null) {
            var source=WorkPreview.current(board);
            if(!active || source==null || !source.supports(work) || map.survey()==null || map.survey().empty())stop();
            else showWork(g,source,mx,my);
            return;
        }
        if(!active || tool==null)return;
        if(stroke==null && (!map.inside(mx,my) || map.overOverview(mx,my) || !map.lens.contains(mx-map.x,my-map.y))){
            quote=null;
            return;
        }
        var supply=stock();
        var preview=stroke==null?new Planner.Stroke(tool,map.wx(mx),map.wz(my),turn,tool.line()?4:1,0):stroke;
        revision=board.revision();
        quoted=preview;
        quotedStore=store;
        quote=Planner.quote(preview,map.chart.map,info.plots(),supply.basic(),supply.steel(),this::check);
        int index=0;
        for(var part:quote.parts()) {
            var b=part.plan();
            boolean skip=(preview.removed() & (1<<index))!=0;
            int tint=skip?SOFT:part.allowed()?SEA:part.missing()?GOLD:RED;
            outline(g,b,tint,!skip && (!tool.line() || index==0));
            if(map.lens.scale()>=3 && preview.blocks()>4) {
                int cx=(map.sx(b.minX())+map.sx(b.maxX()))/2;
                int cz=(map.sy(b.minZ())+map.sy(b.maxZ()))/2;
                int sign=index%2==0?1:-1;
                int a=cx+(b.forwardX()!=0?sign*17:0), c=cz+(b.forwardZ()!=0?sign*17:0);
                box(g,Math.min(a,cx),Math.min(c,cz),Math.abs(a-cx)+1,Math.abs(c-cz)+1,INK);
                badge(g,a,c,7,INK,tint);
                mid(g,skip?"×":!part.allowed()?"!":""+(index+1),a,c-4,tint);
            }
            if(map.inside(mx,my) && b.covers(map.wx(mx),map.wz(my)))
                map.hint=tr("section",index+1,part.allowed()
                        ?tr("kind."+b.kind().name().toLowerCase(java.util.Locale.ROOT))+" · "+tr("seconds",Math.ceilDiv(part.ticks(),20))
                        :skip?tr("skip"):issue(part))+elevation(b);
            index++;
        }
    }
}
