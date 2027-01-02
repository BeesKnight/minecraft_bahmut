package ru.lastbahmut.client;

import ru.lastbahmut.maps.Grid;
import net.minecraft.client.gui.GuiGraphics;
import ru.lastbahmut.api.Board;
import ru.lastbahmut.client.desk.DeskPage;
import ru.lastbahmut.client.desk.BriefingText;
import ru.lastbahmut.client.hud.FieldObjective;
import ru.lastbahmut.client.desk.DeskOrders;
import ru.lastbahmut.client.desk.DeskSubmission;
import ru.lastbahmut.client.orders.OrderProgress;
import ru.lastbahmut.client.desk.FrontHistory;
import static ru.lastbahmut.client.ui.Texts.get;
import ru.lastbahmut.military.CommandPlan;
import ru.lastbahmut.military.CommandPlan.Formation;
import ru.lastbahmut.military.CommandPlan.Gate;
import ru.lastbahmut.engineering.Blueprint.Kind;
import java.util.List;
import net.minecraft.network.chat.Component;
import static ru.lastbahmut.client.Ink.*;
import static ru.lastbahmut.client.FrontClient.board;

final class CommandPanel {
    private static final String[] MAPS={"mill","blitz","normal","long"};
    private static final String[] SIZES={"288 × 480","500 × 600","500 × 1200","1000 × 5000"};
    private static final String[] SCENES={"desk.label.drill","desk.label.blockade","desk.label.bridge_collapse","desk.label.defence"};
    private static final String[] VARIANTS={"normal","close-entry","break-bridge","raid"};
    private static final String[] JOBS={"farm","mill","bakery","lumber","quarry","coal","iron","smelter","workshop","smith","arrows","reinforced"};
    private static final String[] NAMES={"desk.label.farm","desk.label.mill","desk.label.bakery","desk.label.sawmill","desk.label.quarry","desk.label.coal","desk.label.mine","desk.label.furnace","desk.label.workshop","desk.label.smithy","desk.label.arrows","desk.label.reinforcement"};
    private static final int[] MAX={6,3,3,4,6,6,8,4,4,4,4,4};
    private static final String[] CHANS={"all","hq","intel","supply","engineer","guns","west","center","east","sos"};
    final OperationsScreen screen;
    String profile="long";
    int squad,limit;
    private int scenario,difficulty=1,job,size=3;
    private boolean mobs;
    private Board.Mark object;
    private int returnScroll;
    private boolean details,settings,barracks,primaryVisible;
    enum Fold { TEAM, INDUSTRY, CHANGE_TARGET, ALLIES, SERVICE, CLASS_LIST, REPORTS, ARCHIVE, GEAR, TROPHIES, PRODUCTION, STOCK, FREQUENCY, COMMAND, LOFT, STATION, CREW, OBJECTIVES, DEPOTS, REAR, SIGNAL_TARGETS }
    private final java.util.Set<Fold> expanded=java.util.EnumSet.noneOf(Fold.class);

    boolean fold(Fold id,String title) {
        boolean open=expanded.contains(id);
        tile(0,1,title+(open?"   −":"   ›"),open?ACTIVE:DEFAULT,()->{
            if(!expanded.remove(id))expanded.add(id);
        });
        return open;
    }
    private int frame;
    private long nextFrame;
    private int x,y,w,start,bottom;
    private GuiGraphics g;
    static final int DEFAULT=0, ACTIVE=1, PRIMARY=2, DANGER=3, LOCKED=4;
    CommandPanel(OperationsScreen screen){this.screen=screen;screen.map.panel=this;}
    void send(String s){screen.send(s);}
    void label(String s,int color) {
        text(g,fit(s,w-3),x,y,color);
        if(len(s)>w-3 && screen.hot(x,y,w,12) && screen.my>start && screen.my<bottom)screen.tooltip(s);
        y+=13;
    }
    void wrap(String s,int color) {
        if(s.isBlank())return;
        for(var line:FONT.split(Component.literal(s),w-4)) {
            g.drawString(FONT,line,x,y,color,false);y+=11;
        }
        y+=3;
    }
    void key(String s){
        y+=5;
        text(g,fit(s,w),x,y,GOLD);
        if(len(s)+8<w)box(g,x+len(s)+8,y+4,w-len(s)-8,1,LINE);
        y+=15;
    }
    void progress(int value,int total,int color) {
        box(g,x,y,w,4,LINE);
        box(g,x,y,w*Math.clamp(value,0,total)/total,4,color);
        y+=9;
    }
    void line(String left,String right,int color) {
        if(len(left)+len(right)+8>w) {
            wrap(left,PAPER);
            wrap(right,color);
            return;
        }
        text(g,left,x,y,PAPER);
        end(g,right,x+w,y,color);y+=14;
    }
    void tile(int i,int n,String name,int type,Runnable click) {
        int u=x+(w+4)*i/n, tw=x+(w+4)*(i+1)/n-4-u;
        boolean over=false;
        if(y>=start && y+20<=bottom && type!=LOCKED)over=screen.area(u,y,tw,20,len(name)>tw-8?name:"",name,click);
        if(type==PRIMARY && y>=start && y+20<=bottom){
            if(primaryVisible)type=DEFAULT;
            primaryVisible=true;
        }
        Ink.action(g,u,y,tw,name,type,over);
        if(type==LOCKED && screen.hot(u,y,tw,20) && y>=start && y+20<=bottom)screen.tooltip(name);
        if(i==n-1)y+=24;
    }
    void cmd(int i,int n,String name,String command){
        tile(i,n,name,DEFAULT,()->send(command));
    }
    void primary(String name,String command){
        tile(0,1,name,PRIMARY,()->send(command));
    }
    void counter(String title,int number,Runnable less,Runnable more){
        tile(0,5,"-",DEFAULT,less);
        mid(g,title+"   "+number,x+w/2,y+6,PAPER);
        tile(4,5,"+",DEFAULT,more);
    }
    void render(GuiGraphics graphics,int left,int top,int width,int end,float scale){
        primaryVisible=false;
        g=graphics;x=left+11;w=width-22;start=top+30;bottom=end-6;
        panel(g,left,top,width,end-top,PANEL,LINE);
        box(g,left+1,top+1,width-2,23,SURFACE);
        boolean empty=board.phase().equals("EMPTY");
        boolean building=board.phase().equals("BUILDING");
        boolean lobby=board.phase().equals("LOBBY");
        boolean ended=board.phase().equals("FINISHED");
        boolean mill=board.profile().equals("mill");
        var pages=screen.tabs();
        if(screen.tab>=pages.size() && screen.tab>0)screen.select(0);
        DeskPage current=pages.isEmpty()?DeskPage.fallback(board.phase()):pages.get(screen.tab);
        if(object!=null && (screen.map.floor()!=0 || screen.map.tx!=object.x() || screen.map.tz!=object.z()))closeObject();
        if(object!=null)current=DeskPage.OBJECT;
        String title=get(current.key);
        if(current==DeskPage.ORDERS && rosterPage())title=get("desk.label.roster");
        icon(g,current.icon,x+5,top+12,GOLD);
        int room=w-24;
        if(board.member()) {
            String name=RadioKey.channelName(board.radio());
            int color=RadioKey.interrupted()?GOLD:SEA;
            icon(g,"radio",x+w-len(name)-11,top+12,color);
            end(g,name,x+w,top+8,color);
            room-=len(name)+18;
        }
        bold(g,fit(title,room),x+18,top+8,PAPER);
        clip(g,left+1,start,width-2,bottom-start,scale);
        y=start+2-screen.scroll;
        if(empty)create();
        else if(building){
            line(get("desk.profile."+board.profile()),board.width()+" × "+board.length(),PAPER);
            var pct=java.util.regex.Pattern.compile("(\\d+)%").matcher(board.headline());
            if(pct.find()) {
                line(get("desk.label.preparing_2"),pct.group(),GOLD);
                progress(Integer.parseInt(pct.group(1)),100,SEA);
            }
            wrap(get("desk.brief.building"),SOFT);
            cmd(0,1,get("desk.label.refresh"),"view");
        } else if(current==DeskPage.JOIN)join();
        else if(!board.member() || lobby)lobby(ended);
        else if(current==DeskPage.JOURNAL)journal();
        else if(ended) results(mill);
        else if(board.field().stalled())deadlock();
        else if(board.paused())intermission();
        else switch(current) {
            case FRONT -> headquarters();
            case RIDES -> guide.road();
            case EVACUATION -> evacuate();
            case CARGO -> cargo();
            case ROUTE -> road();
            case RADIO -> radio();
            case WORKS -> work();
            case SUPPLIES -> supply();
            case INTEL -> intel();
            case CARE -> medics();
            case OBJECT -> objectCard();
            default -> squads();
        }
        int content=y+screen.scroll-start;
        screen.scrollMax=Math.max(0,content-(bottom-start));
        screen.scroll=Math.min(screen.scroll,screen.scrollMax);
        unclip(g);
        if(screen.scrollMax>0) {
            int track=bottom-start,thumb=Math.max(12,track*track/content);
            box(g,left+width-6,start,3,track,LINE);
            box(g,left+width-6,start+(track-thumb)*screen.scroll/screen.scrollMax,3,thumb,SOFT);
        }
    }
    void focus(int u,int v) {
        var map=screen.map;
        if(map.lens==null)return;
        map.surface();
        map.tx=u;
        map.tz=v;
        map.lens.near(u,v,300);
    }

    void logistics(int page) {
        net.minecraft.client.Minecraft.getInstance().setScreen(new LogisticsScreen(screen,page));
    }

    private boolean telegraph;
    private final FieldGuide guide=new FieldGuide(this);
    private final SignalDesk signals=new SignalDesk(this);
    private final RearDesk rear=new RearDesk(this);
    ru.lastbahmut.api.TransportView.Option tripPreview() {return screen.tab==8?guide.preview():null;}
    private java.util.List<String> offices;
    private void telegraph() {
        var map=screen.map.chart.map;
        if(offices==null) offices=ru.lastbahmut.maps.Workstations.all(map).stream()
                .map(ru.lastbahmut.maps.Workstations.Stop::id).distinct()
                .filter(id->java.util.Arrays.stream(ru.lastbahmut.economy.Depot.Recipe.values())
                        .anyMatch(r->ru.lastbahmut.economy.Logistics.produces(map,id,r)))
                .sorted(java.util.Comparator.comparingInt(id->map.point(id).z())).toList();
        tile(0,1,get("desk.label.back_to_briefing"),DEFAULT,()->{telegraph=false;screen.scroll=0;});
        key(get("desk.label.hq_telegraph"));
        int prev=-1;
        for(var id:offices) {
            var at=map.point(id);
            if(prev!=Grid.sector(at.z(),map.length())) {
                prev=Grid.sector(at.z(),map.length());
                key(get("desk.label.sector")+(prev+1));
            }
            int flag=Grid.slot(at.x(),at.z(),map);
            boolean ready=(board.field().workshop().control() & 1<<flag)!=0;
            tile(0,2,Component.translatable(ru.lastbahmut.maps.Workstations.titleKey(id)).getString(),DEFAULT,()->focus(at.x(),at.z()));
            tile(1,2,ready?get("desk.label.open_shifts"):get("desk.label.out_of_contact"),ready?ACTIVE:LOCKED,()->send("telegraph "+id));
        }
    }

    void cancelAction(){
        editing=false;
        nextFrame=0;
    }

    void refresh(boolean reset,boolean roster) {
        if(reset) {
            expanded.clear();
            closeObject();
            all=false;mobile=false;picked.clear();operation="";
            guide.clear();
            signals.clear();
            rear.clear();
            outbound.clear();inbox.clear();comment="";address=0;
            offices=null;telegraph=false;details=false;settings=false;barracks=false;
            entry=0;page=0;frame=0;pendingReport=null;pendingWorks=null;
        } else {
            if(object!=null && !object.kind().equals("position")) {
                var old=object;
                // The current protocol provides a stable player name, but no mobile object ID.
                // For other marks require the exact snapshot instead of silently following a replacement.
                if(old.kind().equals("friend")) {
                    object=board.marks().stream().filter(m->m.kind().equals("friend") && old.label().equals(m.label()))
                            .findFirst().orElse(null);
                    if(object!=null && screen.map.tx==old.x() && screen.map.tz==old.z()) {
                        screen.map.tx=object.x();screen.map.tz=object.z();
                    }
                }
                else if(!board.marks().contains(old))object=screen.map.chart==null?null:screen.map.chart.sites().stream()
                        .filter(m->m.kind().equals(old.kind()) && m.x()==old.x() && m.z()==old.z()).findFirst().orElse(null);
                if(object==null){
                    screen.endInspection();
                    screen.cancelInput();
                    screen.scroll=returnScroll;
                    screen.feedback(get("desk.label.the_object_changed_select_it_again"));
                }
            }
            if(roster && (all || !picked.isEmpty()) ||
                    mobile && picked.stream().anyMatch(k->!board.field().commands().containsKey(k)
                            || !board.field().commands().get(k).mobile())) {
                picked.clear();all=false;mobile=false;squad=0;
                screen.feedback(get("desk.label.the_roster_changed_select_the_squads_aga"));
            }
        }
    }

    void inspect(int u,int v){inspect(new Board.Mark(u,v,get("desk.label.position"),GOLD,"position"));}
    void inspect(Board.Mark mark){
        if(!board.member() || board.paused() || board.field().stalled() || board.field().casualty()
                || !board.phase().equals("ACTIVE"))return;
        if(object==null){returnScroll=screen.scroll;screen.beginInspection();}
        object=mark;
        screen.scroll=0;
        screen.map.surface();
        screen.map.tx=mark.x();
        screen.map.tz=mark.z();
        screen.cancelInput();
    }

    boolean closeObject(){
        if(object==null)return false;
        object=null;
        screen.scroll=returnScroll;
        screen.endInspection();
        return true;
    }

    private void terrain(Board.Mark mark){
        var survey=screen.map.survey();
        if(survey==null)return;
        var column=survey.column(mark.x(),mark.z());
        var cell=survey.at(mark.x(),mark.z(),0);
        if(column==null || cell==null)return;
        String terrain=get("map.terrain."+cell.feature().name().toLowerCase(java.util.Locale.ROOT));
        line(terrain,column.feet()==0?get("map.ground_height",column.ground()):"Y "+column.feet(),PAPER);
        int low=column.ground(),high=low;
        for(int dx=-1;dx<=1;dx++)for(int dz=-1;dz<=1;dz++){
            var near=survey.column(mark.x()+dx,mark.z()+dz);
            if(near==null)continue;
            low=Math.min(low,near.ground());
            high=Math.max(high,near.ground());
        }
        if(low!=high)label(get("desk.brief.slope",low,high),SOFT);
        var kind=!column.debrisId().isEmpty()?ru.lastbahmut.api.WorkOffer.Kind.DEBRIS:
                column.road()==ru.lastbahmut.api.TerrainWindow.Road.DAMAGED?ru.lastbahmut.api.WorkOffer.Kind.REPAIR:null;
        if(kind==null || !board.workKinds().contains(kind))return;
        String action=get(kind==ru.lastbahmut.api.WorkOffer.Kind.DEBRIS?"plan.works.debris":"plan.works.repair");
        tile(0,1,action+" · "+get("plan.works.inspect"),PRIMARY,()->{
            var latest=screen.map.survey();
            if(latest==null || !column.equals(latest.column(mark.x(),mark.z()))
                    || !screen.map.draft.beginAt(kind,mark.x(),mark.z())) {
                screen.feedback(get("plan.works.changed"));
                return;
            }
            screen.select(1);
            page=0;
            screen.scroll=0;
        });
    }

    private void position(Board.Mark mark) {
        var field=board.field();
        if(mark.friendlyFlag())label(get("desk.brief.controlled"),SEA);
        if(mark.kind().equals("bridge") && field.broken())label(get("desk.brief.bridge"),RED);
        var capture=field.capture();
        if(capture!=null && capture.x()==mark.x() && capture.z()==mark.z()) {
            var me=net.minecraft.client.Minecraft.getInstance().player;
            double distance=Math.hypot(me.getX()-mark.x(),me.getZ()-mark.z());
            wrap(get(FieldObjective.actionKey(capture,distance)),capture.blocked()?GOLD:PAPER);
            if(capture.total()>0) {
                int pct=Math.clamp(100L*capture.progress()/capture.total(),0,100);
                label(get("desk.brief.progress",pct),PAPER);
                progress(pct,100,capture.blocked()?GOLD:SEA);
            }
        }
        if(board.marks().stream().anyMatch(m->m.kind().equals("intel")
                && Math.hypot(m.x()-mark.x(),m.z()-mark.z())<=32))
            wrap(get("desk.brief.threat"),RED);
        for(var route:field.directions())if(route.x()==mark.x() && route.z()==mark.z())
            line(FieldObjective.route(board,route),BriefingText.benefit(route.index()),SEA);
        terrain(mark);
    }

    private void objectCard(){
        var mark=object;
        var field=board.field();
        boolean mill=board.profile().equals("mill");
        wrap(mark.kind().equals("position")?get("desk.label.position"):SoloHud.markLabel(mark),PAPER);
        var me=net.minecraft.client.Minecraft.getInstance().player;
        int range=(int)Math.round(Math.hypot(mark.x()-me.getX(),mark.z()-me.getZ()));
        line(mark.x()+" / "+mark.z(),get("desk.brief.distance",range),GOLD);
        if(!mill)switch(mark.kind()){
            case "work","bridge","position","flag","magnet","point","mill","base","crate" -> position(mark);
        }
        if(mill) {
            tile(0,1,get("desk.label.route"),PRIMARY,()->screen.select(2));
        } else switch(mark.kind()){
            case "care","return","hospital","courtyard" -> {
                if(board.desk().here())label(get("desk.brief.medical",board.desk().wounded()),GOLD);
                tile(0,1,get("desk.label.medical"),PRIMARY,()->screen.select(4));
            }
            case "friend" -> {
                boolean tracking=SoloHud.tracking(mark.label());
                if(mark.medic())label(get("desk.label.medic"),SEA);
                tile(0,1,tracking?get("desk.label.clear_route"):get("desk.label.go_to_ally"),PRIMARY,
                        ()->SoloHud.track(tracking?"":mark.label()));
                var plan=field.operation();
                if(plan!=null)for(int i=0;i<plan.owners().size();i++)if(plan.owners().get(i).equals(mark.label()))
                    wrap(FieldObjective.duty(board,i+1),SOFT);
                for(var call:board.signals())if(call.sender().equals(mark.label()) && call.expires()>board.ticks()
                        && call.status()!=ru.lastbahmut.campaign.TeamSignals.Status.CANCELLED)
                    wrap(Component.translatable(call.kind().key()).getString()+" · "+
                            Component.translatable(call.status().key()).getString(),GOLD);
                tile(0,1,get("desk.label.signals"),DEFAULT,()->screen.select(5));
            }
            case "wagon" -> {
                if(field.transport().available()) {
                    var choices=field.transport().options().stream().filter(o->o.x()==mark.x() && o.z()==mark.z()).toList();
                    if(choices.size()==1 && !field.transport().aboard()) {
                        var ride=choices.getFirst();
                        wrap(ride.detail(),SOFT);
                        tile(0,1,get("desk.brief.trips"),PRIMARY,()->guide.openTrip(ride));
                    } else tile(0,1,get("desk.label.wagon_rides"),PRIMARY,()->screen.select(8));
                }
                tile(0,1,get("desk.label.convoys"),DEFAULT,()->logistics(2));
            }
            case "crate" -> {
                for(var store:field.workshop().stores())if(store.x()==mark.x() && store.z()==mark.z())
                    wrap(get("desk.brief.material",store.basic(),store.steel()),SEA);
                tile(0,1,get("desk.label.depots_and_trips"),PRIMARY,()->logistics(0));
            }
            case "desk" -> {
                stock();
                tile(0,1,get("desk.label.operation"),PRIMARY,()->screen.select(7));
            }
            case "squad" -> {
                var ids=field.arrows().stream().filter(a->a.x()==mark.x() && a.z()==mark.z()
                        && board.squads().contains(a.id())).map(Board.Arrow::id).distinct().toList();
                for(var id:ids) {
                    var detail=field.commands().get(id);
                    if(detail==null)continue;
                    line(OrderWheel.squadName(id),get("desk.brief.roster",detail.present(),detail.initial()),SEA);
                    wrap(get("desk.brief.command",detail.controller()),SOFT);
                    var state=OrderWheel.progress.at(board,id);
                    if(state!=null && !OrderProgress.reason(state).isEmpty())wrap(OrderProgress.reason(state),GOLD);
                    tile(0,2,get("desk.label.orders"),PRIMARY,()->{
                        screen.select(0);
                        pick(0);pick(id);
                    });
                    tile(1,2,get("desk.label.roster_2")+id,DEFAULT,()->{
                        screen.select(DeskSection.ROSTER);
                        pick(0);pick(id);
                    });
                }
            }
            case "base" -> {
                stock();
                tile(0,1,get("desk.label.barracks"),PRIMARY,()->{
                    screen.select(0);barracks=true;screen.scroll=0;
                });
                tile(0,1,get("desk.label.depots_and_trips"),DEFAULT,()->logistics(0));
            }
            case "work","bridge","mill" -> {
                if(!mark.kind().equals("bridge"))tile(0,1,get("desk.label.shifts_and_orders"),PRIMARY,()->logistics(3));
                tile(0,1,get("desk.label.crew"),DEFAULT,()->{screen.select(1);page=1;screen.scroll=0;});
                tile(0,1,get("desk.label.blueprint"),DEFAULT,()->{screen.select(1);page=0;screen.scroll=0;});
                if(mark.kind().equals("bridge"))tile(0,1,get("desk.label.convoys"),DEFAULT,()->logistics(2));
            }
            case "intel","stale","loft","pigeon" -> tile(0,1,get("desk.label.recon"),PRIMARY,()->screen.select(3));
            default -> {
                if(board.desk().command())primary(get("desk.label.team_objective_5_min"),"priority "+mark.x()+" "+mark.z());
                if(board.profile().equals("long"))tile(0,1,get("desk.label.operation"),DEFAULT,()->screen.select(7));
                if(mark.kind().equals("position"))tile(0,1,get("desk.page.works"),DEFAULT,()->{
                    screen.select(1);page=0;screen.scroll=0;
                });
                else tile(0,1,get("desk.label.shifts_and_orders"),DEFAULT,()->logistics(3));
            }
        }
        if(!mark.kind().equals("friend")) {
            var point=SoloHud.waypoint();
            boolean tracked=point!=null && point.x()==mark.x() && point.z()==mark.z();
            tile(0,1,get(tracked?"desk.label.clear_route":"desk.brief.guide"),tracked?ACTIVE:DEFAULT,()->{
                if(tracked)SoloHud.clearPoint();else SoloHud.trackPoint(mark.x(),mark.z());
            });
        }
        if(!mill && !mark.kind().equals("squad"))tile(0,1,get("desk.label.orders"),DEFAULT,()->{
            screen.select(0);
            screen.map.surface();screen.map.tx=mark.x();screen.map.tz=mark.z();
        });
        tile(0,1,get("desk.label.back"),DEFAULT,this::closeObject);
    }

    private void join(){
        line(get("desk.profile."+board.profile()),board.paused()?get("desk.label.paused"):get("desk.label.in_battle"),GOLD);
        line(get("desk.brief.team",board.players()),Board.time(board.ticks()),SEA);
        if(board.players()>=12)wrap(get("desk.brief.full"),GOLD);
        else primary(get("desk.label.join_the_squad"),"join");
        if(!board.profile().equals("mill")) {
            wrap(get("desk.brief.join"),SOFT);
            if(fold(Fold.CLASS_LIST,get("desk.label.equipment")))
                for(var kit:Board.KITS) {
                    key(get("desk.role."+kit));
                    wrap(CampaignMenu.role(kit),PAPER);
                }
        }
        participants();
    }

    private void deadlock() {
        key(get("desk.label.no_forces_left"));
        wrap(get("desk.label.no_squads_crews_or_reinforcements_can_co"),PAPER);
        if(!board.leader()) {
            wrap(get("desk.label.host_decides")+board.field().leader(),SEA);
            return;
        }
        wrap(get("desk.label.restoring_the_last_playable_checkpoint_w"),GOLD);
        tile(0,1,get("desk.label.restore_match"),DEFAULT,()->screen.confirm(get("desk.label.confirm_restore"),"recover"));
        tile(0,1,get("desk.label.end_in_a_draw"),DANGER,()->screen.confirm(get("desk.label.confirm_end"),"close"));
    }

    private void relief() {
        if(board.field().relief().isEmpty())return;
        key(get("desk.label.reinforcement_no_reserves"));
        wrap(get("desk.label.free_one_person_to_bring_a_soldier_back"),GOLD);
        for(var slot:board.field().relief())
            tile(0,1,slot.source()+" · "+slot.workers()+" → "+(slot.workers()-1),DEFAULT,()->send(slot.command()));
    }

    private void intermission() {
        key(get("desk.label.break_clock_stopped"));
        if(board.leader())tile(0,1,get("desk.label.resume_operation"),PRIMARY,()->send("pause off"));
        else wrap(get("desk.label.waiting_for_host")+board.field().leader(),SEA);
        tile(0,1,get("desk.label.leave_until_play_resumes"),DEFAULT,()->{
            var mc=net.minecraft.client.Minecraft.getInstance();
            if(mc.level==null || !board.paused())return;
            mc.level.disconnect();
            mc.disconnect();
            mc.setScreen(new net.minecraft.client.gui.screens.TitleScreen());
        });
        wrap(get("desk.label.trips_and_treatment_are_saved_return_bef"),SOFT);
        for(var row:board.field().briefing())wrap(row,PAPER);
    }

    private void headquarters() {
        relief();
        var d=board.desk();
        var desk=Grid.desk(screen.map.chart.map);
        int depth=Grid.depth(board.length());
        if(d.manager() && telegraph) {telegraph();return;}
        var sky=ru.lastbahmut.campaign.Winter.at(board.ticks());
        boolean marked=d.until()>board.ticks();
        int fill=d.here()?PARCHMENT:SURFACE, color=d.here()?PRINT:PAPER;
        panel(g,x,y,w,35,fill,BRASS);
        icon(g,"desk",x+13,y+12,color);
        bold(g,d.here()?get("desk.label.field_report"):get("desk.label.field_map"),x+25,y+7,color);
        text(g,d.here()?get("desk.label.fortress")+board.field().leader():get("desk.label.command_table")+desk.x()+" / "+desk.z(),x+9,y+21,color);
        y+=40;
        if(d.here() && board.field().workshop().preparation() && board.field().hamlet()!=null)
            HamletPanel.report(this);
        council();
        if(board.field().respite() && board.leader()) {
            key(get("desk.label.lull_safe_to_take_a_break"));
            tile(0,1,get("desk.label.save_and_pause"),PRIMARY,()->send("pause on"));
        }
        if(board.field().operation()!=null)guide.headquarters();
        else if(board.field().hamlet()!=null)HamletPanel.draw(this,board.field().hamlet());
        if(!d.here()) {
            tile(0,1,get("desk.label.show_hq"),PRIMARY,()->focus(desk.x(),desk.z()));
            label(get("desk.label.visit_the_table_for_the_briefing_and_sha"),SOFT);
        }
        if(d.here()) {
            line(get("desk.label.on_duty")+d.troops(),get("desk.label.reserve")+d.reserve(),SEA);
            line(get("desk.label.rations")+d.food(),get("desk.label.materials")+d.material(),GOLD);
            line(get("desk.label.shells")+d.shells(),get("desk.label.wounded")+d.wounded(),d.wounded()>0?RED:SOFT);
            line(get("desk.weather."+sky.now().name().toLowerCase(java.util.Locale.ROOT)),get("desk.weather."+sky.next().name().toLowerCase(java.util.Locale.ROOT))+get("desk.label.in")+Board.time(sky.remaining()),BLUE);
        }
        if(board.field().operation()==null && board.field().workshop().preparation())guide.previewFront();
        tile(0,1,details?get("desk.label.hide_details"):get("desk.label.sectors_and_services"),DEFAULT,()->details=!details);
        if(!details)return;
        key(get("desk.label.sectors_west_centre_east"));
        int cell=(w+2)/10;
        for(int i=0;i<10;i++) {
            int u=x+cell*i;
            int sector=i;
            boolean over=y>=start && y+36<=bottom && screen.area(u,y,cell-2,36,get("desk.label.sector")+(i+1)+get("desk.label.go_to_line"),()->focus(board.width()/2,sector*depth+depth/2));
            panel(g,u,y,cell-2,36,over?HOVER:INK,over?GOLD:LINE);
            mid(g,""+(i+1),u+(cell-2)/2,y+5,over?GOLD:PAPER);
            for(var flag:board.marks())if(flag.kind().equals("flag") && flag.z()/depth==i) {
                int lane=Grid.lane(flag.x(),board.width());
                box(g,u+3,y+17+lane*6,cell-8,4,flag.color());
            }
        }
        y+=40;
        if(marked) {
            tile(0,d.command()?2:1,get("desk.label.target")+d.x()+" / "+d.z(),ACTIVE,()->focus(d.x(),d.z()));
            if(d.command())cmd(1,2,get("desk.label.clear_target"),"priority clear");
        }
        if(d.command()) {
            if(screen.map.tx<0)tile(0,1,get("desk.label.pick_a_point_on_the_map"),LOCKED,null);
            else primary(get("desk.label.shared_objective")+screen.map.tx+" / "+screen.map.tz+get("desk.label.5_min"),"priority "+screen.target());
        }
        key(get("desk.label.orders_and_services"));
        tile(0,1,FrontClient.showHints?get("desk.label.object_hints_on"):get("desk.label.object_hints_off"),
                DEFAULT,FrontClient::toggleHints);
        tile(0,2,get("desk.label.squads"),DEFAULT,()->screen.select(0));
        tile(1,2,get("desk.label.fire")+board.field().workshop().guns().size(),DEFAULT,()->{screen.select(1);page=2;});
        tile(0,2,get("desk.label.depots"),DEFAULT,()->logistics(0));
        tile(1,2,get("desk.label.convoys")+(d.here()?"   ·   "+d.deliveries():""),DEFAULT,()->logistics(2));
        if(d.manager())tile(0,2,get("desk.label.workshop_telegraph"),ACTIVE,()->{telegraph=true;screen.scroll=0;});
        else tile(0,2,get("desk.label.shifts_and_orders"),DEFAULT,()->logistics(3));
        tile(1,2,get("desk.label.supply_delivery"),DEFAULT,()->logistics(4));
        tile(0,2,get("desk.label.hospital"),DEFAULT,()->screen.select(4));
        tile(1,2,get("desk.label.base_withdrawal"),DEFAULT,()->net.minecraft.client.Minecraft.getInstance().setScreen(new WithdrawalScreen(screen)));
        tile(0,2,get("desk.label.recon")+(d.here()?"   ·   "+d.mail():""),DEFAULT,()->screen.select(3));
        tile(1,2,get("desk.label.inbox_and_outbox"),DEFAULT,()->screen.select(5));
        if(!board.field().forecast().isBlank()) {
            key(get("desk.label.front_reports"));
            wrap(board.field().forecast(),SOFT);
        }
        if(d.here() && d.mail()>0)cmd(0,1,get("desk.label.publish_reports"),"publish all");
        if(!board.journal().isEmpty()) {
            key(get("desk.label.recent_events"));
            board.journal().stream().limit(3).forEach(s->wrap(s,SOFT));
        }
    }

    private void create(){
        if(!board.leader()){
            wrap(get("desk.brief.wait"),PAPER);
            cmd(0,1,get("desk.label.refresh"),"view");return;
        }
        key(get("desk.label.theatre_of_operations"));
        for(int i=0;i<4;i++){
            int k=i;boolean on=MAPS[i].equals(profile);
            boolean over=y>=start && y+21<=bottom && screen.area(x,y,w,21,"",get("desk.profile."+MAPS[i]),()->profile=MAPS[k]);
            box(g,x,y,w,21,over?HOVER:on?0xff27423f:SURFACE);
            if(on)box(g,x,y,3,21,SEA);
            icon(g,i==0?"mill":i==3?"frost":"flag",x+13,y+10,on?SEA:SOFT);
            text(g,get("desk.profile."+MAPS[i]),x+25,y+6,on?PAPER:SOFT);
            end(g,SIZES[i],x+w-7,y+6,on?SEA:SOFT);
            y+=24;
        }
        boolean mill=profile.equals("mill");
        key(mill?get("desk.label.evacuation_conditions"):get("desk.label.difficulty"));
        for(int i=0;i<4;i++) {
            int k=i;
            tile(i%2,2,mill?get(SCENES[i]):get("desk.difficulty."+i),(mill?scenario:difficulty)==i?ACTIVE:DEFAULT,
                    ()->{if(mill)scenario=k;else difficulty=k;});
        }
        if(mill){
            tile(0,2,get("desk.label.people"),!mobs?ACTIVE:DEFAULT,()->mobs=false);
            tile(1,2,get("desk.label.mobs"),mobs?ACTIVE:DEFAULT,()->mobs=true);
        }
        primary(get("desk.label.create")+get("desk.profile."+profile),"create "+profile+" "+
                (mill?VARIANTS[scenario]+(mobs?" mobs":""):difficulty));
        y+=3;
        wrap(mill?switch(scenario){
            case 1->get("desk.label.the_entrance_closes_at_40_seconds_the_co");
            case 2->get("desk.label.the_bridge_falls_at_40_seconds_evacuate");
            case 3->get("desk.label.protect_the_loading_area_and_hold_the_ro");
            default->get("desk.label.use_two_wagons_to_evacuate_six_casualtie");
        }:get("desk.label.capture_all_three_lodestones_in_the_enem")+
                (profile.equals("blitz")?10:profile.equals("normal")?15:20)+get("desk.label.min"),SOFT);
        wrap(get("desk.label.one_map_per_save"),GOLD);
    }
    private void lobby(boolean ended){
        line(get("desk.brief.team",board.players()),get("desk.brief.ready",board.readyCount(),board.players()),PAPER);
        progress(board.readyCount(),Math.max(1,board.players()),SEA);
        if(board.profile().equals("mill")) {
            int variant=java.util.Arrays.asList(VARIANTS).indexOf(board.variant());
            label(get(SCENES[Math.max(0,variant)]),GOLD);
        } else wrap(get("desk.difficulty."+board.difficulty())+" · "+get("desk.brief.ties"),SOFT);
        // Keep the party in view while choosing gear. Long rosters follow the ready button.
        boolean party=board.profile().equals("long") && board.players()>=2 && board.players()<=4;
        if(party)participants();
        if(!board.member()){
            if(ended)label(get("desk.label.match_over"),GOLD);
            else if(board.players()>=12)label(get("desk.brief.full"),GOLD);
            else primary(get("desk.label.join_the_squad"),"join");
        } else {
            var suggested=board.field().recommendation();
            if(board.profile().equals("long") && Board.KITS.contains(suggested)) {
                String role=get("desk.role."+suggested);
                if(suggested.equals(board.kit()))label(get("desk.label.recommended")+role+get("desk.label.equipped"),SEA);
                else tile(0,1,get("desk.label.equip_suggested_kit")+role,PRIMARY,()->send("kit "+suggested));
            }
            key(get("desk.label.equipment"));
            for(int i=0;i<9;i++){
                String kit=Board.KITS.get(i);
                tile(i%3,3,get("desk.role."+kit),board.kit().equals(kit)?ACTIVE:DEFAULT,()->send("kit "+kit));
            }
            tile(0,board.leader()?2:1,board.ready()?get("desk.label.not_ready"):get("desk.label.ready"),board.ready()?ACTIVE:PRIMARY,
                    ()->send(board.ready()?"ready no":"ready yes"));
            if(board.leader())tile(1,2,board.players()==board.readyCount()?get("desk.label.start"):get("desk.label.ready_2")+board.readyCount()+" / "+board.players(),board.players()==board.readyCount()?PRIMARY:LOCKED,()->send("start"));
            if(!board.profile().equals("mill"))wrap(CampaignMenu.role(board.kit()),GOLD);
        }
        FieldBindings.warning(this);
        if(!party)participants();
    }
    private void participants() {
        key(get("desk.label.players"));
        for(int i=1;i<board.rows().size();i++) label(board.rows().get(i),board.rows().get(i).startsWith("✓")?SEA:SOFT);
    }
    private boolean millCommand() {
        var player=net.minecraft.client.Minecraft.getInstance().player;
        return board.leader() || player!=null && player.getGameProfile().getName().equals(board.field().deputy());
    }
    private void evacuate(){
        line(get("desk.label.time_left"),Board.time(3600-board.ticks()),board.ticks()>3000?RED:GOLD);
        wrap(get("desk.brief.mill"),PAPER);
        line(millRoad(),get("desk.label.crates_2")+" · "+board.field().limit(),SOFT);
        wrap(board.headline(),GOLD);
        if(board.field().broken() || board.field().closed()) {
            for(var cart:board.field().wagons())if(cart.eta()<0)
                wrap(get("desk.label.no_route")+cart.id(),RED);
            tile(0,1,get("desk.label.route"),DEFAULT,()->screen.select(2));
        }
        for(var cart:board.field().wagons()){
            y+=4;
            int k=cart.used();
            box(g,x,y,w,41,SURFACE);
            box(g,x,y,2,41,cart.detour()?GOLD:SEA);
            icon(g,"wagon",x+12,y+10,cart.detour()?GOLD:SEA);
            text(g,cart.id()+"   "+cart.stage(),x+23,y+6,PAPER);
            end(g,k+" / 20",x+w-7,y+6,SEA);
            text(g,get("desk.label.wounded_2")+cart.wounded()+get("desk.label.crates")+cart.boxes()+(cart.gun()?get("desk.label.gun"):""),x+8,y+20,SOFT);
            for(int i=0;i<20;i++) {
                int a=(w-14)*i/20,b=(w-14)*(i+1)/20;
                box(g,x+7+a,y+33,b-a-1,3,i<k?GOLD:EDGE);
            }
            y+=43;
        }
        y+=6;
        progress((int)board.ticks(),3600,board.ticks()>3000?RED:GOLD);
        if(millCommand()) {
            cmd(0,2,get("desk.label.exit_a"),"send A");cmd(1,2,get("desk.label.exit_b"),"send B");
            cmd(0,2,get("desk.label.stop_loading"),"cancel");cmd(1,2,get("desk.label.resume"),"resume");
            tile(0,1,get("desk.label.leave_now"),DANGER,()->screen.confirm(get("desk.label.leave_now"),"urgent"));
        }
        if(fold(Fold.REPORTS,get("desk.brief.detail"))) {
            for(int i=2;i<board.rows().size();i++)wrap(board.rows().get(i),PAPER);
            wrap(board.advice(),SOFT);
        }
    }
    private String millRoad() {
        return get(board.field().broken()?"desk.brief.bridge":board.field().closed()?"desk.brief.entry":"desk.brief.open");
    }
    private void cargo(){
        line(millRoad(),get("desk.label.crates_2")+" · "+board.field().limit(),PAPER);
        if(millCommand()){
            key(get("desk.label.load_first"));
            cmd(0,2,get("desk.label.medicine"),"priority medicine");cmd(1,2,get("desk.label.shells_2"),"priority shells");
            cmd(0,2,get("desk.label.rations_2"),"priority rations");cmd(1,2,get("desk.label.stone"),"priority stone");
            key(get("desk.label.space_for_crates"));
            counter(get("desk.label.crates_2"),limit,()->limit=Math.max(0,limit-1),()->limit=Math.min(20,limit+1));
            primary(get("desk.label.apply_limit"),"limit "+limit);
        }
        wrap(get("desk.label.two_wagons_hold_40_slots_each_stretcher"),SOFT);
        for(var c:board.field().wagons())line(get("desk.label.wagon")+c.id(),get("desk.label.free")+(20-c.used()),SEA);
    }
    private void road(){
        label(millRoad(),PAPER);
        for(var c:board.field().wagons())line(c.id()+"  "+(c.detour()?get("desk.label.detour"):get("desk.label.direct_route")),c.eta()<0?"—":Board.time(c.eta()),SEA);
        if(fold(Fold.ARCHIVE,get("desk.label.timing")))for(var s:board.ledger())wrap(s,SOFT);
        if(!millCommand())return;
        key(get("desk.label.controls"));
        cmd(0,2,get("desk.label.cover"),"cover");cmd(1,2,get("desk.label.signals"),"link");
        tile(0,2,get("desk.label.block_road"),board.field().closed()?LOCKED:DANGER,
                ()->screen.confirm(get("desk.label.block_road"),"close-entry"));
        tile(1,2,get("desk.label.break_bridge"),board.field().broken()?LOCKED:DANGER,
                ()->screen.confirm(get("desk.label.break_bridge"),"break"));
        cmd(0,2,get("desk.label.repair"),"repair");cmd(1,2,get("desk.label.save"),"save");
    }

    private final java.util.Set<Long> picked=new java.util.LinkedHashSet<>();
    private boolean all,mobile;
    private DeskSubmission.Works pendingWorks;
    private DeskSubmission.Report pendingReport;
    void reconcile(Board before) {
        if(pendingWorks!=null) {
            var draft=screen.map.draft;
            if(draft.placed() && pendingWorks.appeared(draft.command(),before.field().workshop().plots(),
                    board.field().workshop().plots()))draft.clear();
            pendingWorks=null;
        }
        if(pendingReport!=null) {
            if(pendingReport.sent(comment,board.field().mail().entries()))comment="";
            pendingReport=null;
        }
    }
    private int section,stageAction=1;
    private Gate gate=Gate.ARRIVAL;
    private String operation="";
    boolean rosterPage() {return section==3;}
    void rosterPage(boolean roster) {section=roster?3:0;}

    boolean commanding() {return object==null && screen.tab==0 && selectionAllowed();}

    boolean selectionAllowed() {
        return !board.paused() && !board.field().casualty() && !board.field().stalled()
                && board.member() && board.phase().equals("ACTIVE") && !board.profile().equals("mill")
                && !board.squads().isEmpty();
    }

    boolean chosen(long id) { return picked.contains(id); }

    boolean routeMode(){return commanding() && section==1;}
    boolean explicitSquad(long id){return !all && picked.contains(id);}
    void selectSquads(List<Long> ids){
        var group=DeskOrders.group(ids,board.squads(),board.field().commands());
        if(!group.ids().isEmpty() && !board.field().casualty() && !board.paused())screen.select(0);
        operation=board.campaignId();
        picked.clear();all=false;mobile=true;
        picked.addAll(group.ids());
        squad=picked.size()==1?board.squads().indexOf(picked.iterator().next())+1:0;
        if(squad>0)OrderWheel.remember(picked.iterator().next());
        if(!ids.isEmpty() && picked.size()!=ids.size())screen.feedback(get("desk.label.garrisons_and_squads_that_are_not_ready"));
        screen.scroll=0;
    }

    void pick(long id) {
        operation=board.campaignId();
        if(screen.tab!=0 || object!=null)screen.select(0);
        if(all || id==0)picked.clear();
        all=id==0;
        mobile=false;
        if(id==0) {
            picked.addAll(DeskOrders.group(board.squads(),board.squads(),board.field().commands()).ids());
            mobile=true;
        }
        else if(board.squads().contains(id) && !picked.add(id)) picked.remove(id);
        squad=picked.size()==1?board.squads().indexOf(picked.iterator().next())+1:0;
        if(squad>0)OrderWheel.remember(picked.iterator().next());
        screen.scroll=0;
    }

    private void issue(String op,String target) {
        var group=DeskOrders.capture(picked,mobile,board.field().commands());
        if(screen.map.floor()!=0){
            screen.feedback(get("desk.floor"));
            return;
        }
        if(!commanding() || group.ids().isEmpty() || !board.squads().containsAll(group.ids())) {
            screen.feedback(get("desk.label.select_a_squad_first"));
            return;
        }
        String command="command "+group.selection()+" "+op+(op.equals("follow")?"":" "+target);
        if(group.replaces(op)) {
            String name=op.equals("clear")?get("desk.label.clear"):OrderWheel.label(op);
            screen.confirm(get("desk.replace",name,group.ids().size(),group.stages()),command);
        } else send(command);

    }
    private void issue(String op) {issue(op,"0 0");}

    private String append(String order) {return "add_"+gate.name()+"_"+order;}
    void stage(int u,int v) {
        if (!commanding())return;
        issue(append(OrderWheel.ORDERS.get(stageAction).name()),u+" "+v);
        section=1;screen.scroll=0;
    }

    private void squads(){
        if(!operation.equals(board.campaignId())) {
            operation=board.campaignId();
            picked.clear();all=false;mobile=false;gate=Gate.ARRIVAL;stageAction=1;
            if(OrderWheel.selected()>0)picked.add(OrderWheel.selected());
        }
        var ids=board.squads();
        var ranks=board.field().recruitment();
        if(rosterPage())delegated(ids);
        if(!ids.containsAll(picked)){picked.clear();all=false;mobile=false;}
        if(screen.map.floor()!=0 && !rosterPage()) {
            wrap(get("desk.floor"),GOLD);
            tile(0,1,get("desk.surface"),PRIMARY,screen.map::surface);
            return;
        }
        squad=picked.size()==1?ids.indexOf(picked.iterator().next())+1:0;
        long id=squad>0?ids.get(squad-1):0;
        if(!ids.isEmpty()) {
            var detail=board.field().commands().get(id);
            if(detail!=null) {
                String group=OrderWheel.squadName(id);
                if(ranks!=null && ranks.escort()==id)group+=get("desk.label.guard");
                line(group,detail.present()+" / "+detail.initial(),SEA);
                var progress=OrderWheel.progress.at(board,id);
                if(progress!=null && !detail.demobilizing()) {
                    boolean blocked=progress.progress()==CommandPlan.Progress.BLOCKED;
                    wrap(OrderProgress.summary(progress),blocked?RED:SEA);
                    String reason=OrderProgress.reason(progress);
                    if(!reason.isEmpty())wrap(reason,GOLD);
                    if(section==1)wrap(OrderProgress.location(progress),SOFT);
                }
            } else if(!picked.isEmpty()) {
                line(all?get("desk.label.mobile_group"):get("desk.label.selected")+picked.size(),
                        picked.stream().map(k->"№"+k).collect(java.util.stream.Collectors.joining(" · ")),SEA);
            }
            if(ids.size()>1 || picked.isEmpty()){
                int n=ids.size()+1;
                tile(0,n,get("desk.label.all"),all?ACTIVE:DEFAULT,()->pick(0));
                for(int i=0;i<ids.size();i++) {
                    long k=ids.get(i);
                    tile(i+1,n,"№"+k,picked.contains(k)?ACTIVE:DEFAULT,()->pick(k));
                }
            }
            if(section!=3)for(long k:ids)if(section==2?chosen(k):orderTarget(k)) {
                var alert=board.marks().stream().filter(m->m.kind().equals("straggler/"+k)).findFirst().orElse(null);
                if(alert==null)continue;
                tile(0,1,alert.label()+"  ›",ACTIVE,()->{
                    pick(0);pick(k);section=3;TacticalMap.forces=true;
                    screen.map.surface();
                    screen.map.lens.near(alert.x()+.5,alert.z()+.5,64);
                });
            }
            if(rosterPage())roster(id,detail);
            else if(picked.isEmpty())wrap(all?get("desk.label.no_free_squads_select_a_garrison_by_numb"):
                    get("desk.label.select_a_squad"),GOLD);
            else {
                if(section==0)immediate();
                else tile(0,1,get("desk.back_orders"),DEFAULT,()->{section=0;screen.scroll=0;});
                tile(0,2,get("desk.label.route"),section==1?ACTIVE:DEFAULT,()->{section=section==1?0:1;screen.scroll=0;});
                tile(1,2,get("desk.label.formation"),section==2?ACTIVE:DEFAULT,()->{section=section==2?0:2;screen.scroll=0;});
                if(section==1)stages();
                else if(section==2)formations(detail);
            }
        }
        if(!ids.isEmpty() && (section==0 || rosterPage())) {
            y+=5;
            tile(0,1,get(barracks?"desk.close_recruit":"desk.recruit"),barracks?ACTIVE:DEFAULT,()->barracks=!barracks);
        }
        if(ids.isEmpty() || barracks && (section==0 || rosterPage())) {
            if(ranks!=null) {
                label(get("desk.brief.squads",Math.max(ranks.controlled(),ranks.owned()),ranks.limit()),SOFT);
                if(ranks.controlled()!=ranks.owned())line(get("desk.label.under_command")+ranks.controlled(),
                        get("desk.label.recruited")+ranks.owned(),PAPER);
            }
            counter(get("desk.label.soldiers"),size,()->size=Math.max(3,size-1),()->size=Math.min(16,size+1));
            String staff=size<6?"":size<8?get("desk.label.medic_2"):get("desk.label.medic_and_engineer");
            String reason=ranks==null?"":BriefingText.recruitment(ranks,size);
            if(ranks!=null)wrap(get("desk.brief.cost",size,size,size/4*24),SOFT);
            if(reason.isEmpty())primary(get("desk.label.recruit")+size+staff,"recruit "+size);
            else {
                tile(0,1,reason,LOCKED,null);
                if(Math.max(ranks.controlled(),ranks.owned())>=ranks.limit())
                    wrap(get("desk.label.select_a_number_roster_recall_and_disban")+
                            (ranks.limit()==3?get("desk.label.an_officer_can_lead_up_to_5_squads"):""),GOLD);
            }
            if(ids.isEmpty()) wrap(get("desk.label.recruit_a_squad_and_mark_a_position_six"),SOFT);
        }
    }

    private void delegated(List<Long> ids) {
        String commander=board.field().leader();
        for(var e:board.field().commands().entrySet()) {
            if(ids.contains(e.getKey()))continue;
            var contact=e.getValue();
            if(!contact.delegated() && !contact.temporary())continue;
            var player=net.minecraft.client.Minecraft.getInstance().player;
            if(board.leader() && player!=null && !player.getGameProfile().getName().equals(contact.owner()))continue;
            wrap("№"+e.getKey()+(contact.temporary()?get("desk.label.temporarily_leads"):get("desk.label.leads"))+contact.controller()+
                    (contact.temporary()?get("desk.label.command_reverts_when_the_commander_retur"):
                    get("desk.label.to_recall_contact")+(commander.isBlank()?get("desk.label.the_commander"):commander)+"."),GOLD);
        }
    }

    private boolean orderTarget(long id) {
        var plan=board.field().commands().get(id);
        return chosen(id) && plan!=null && (!(all || mobile) || plan.mobile());
    }

    private int queuedStages() {
        return board.field().commands().entrySet().stream().filter(e->orderTarget(e.getKey()))
                .mapToInt(e->e.getValue().queue().size()).sum();
    }

    private boolean signalling(){
        for(var e:board.field().commands().entrySet()) if(orderTarget(e.getKey())) {
            var v=e.getValue();
            if(!v.released() && !v.queue().isEmpty() && v.queue().getFirst().gate()==Gate.SIGNAL)return true;
        }
        return false;
    }

    private void immediate() {
        int stages=queuedStages();
        if(stages>0)wrap(get("desk.label.steps_lost_with_a_direct_order")+stages+get("desk.label.shift_keeps_the_route"),GOLD);
        boolean signal=signalling();
        if(signal)tile(0,1,get("desk.label.send_signal"),PRIMARY,()->issue("signal"));
        boolean point=screen.map.tx>=0;
        if(point)line(get("desk.label.target"),screen.map.tx+" / "+screen.map.tz,GOLD);
        for(int i=0;i<OrderWheel.ORDERS.size();i++){
            var order=OrderWheel.ORDERS.get(i);
            if(!point && !order.name().equals("follow"))continue;
            boolean primary=!signal && (!point || order.name().equals("hold"));
            tile(point?i%2:0,point?2:1,order.label(),primary?PRIMARY:DEFAULT,()->issue(
                    net.minecraft.client.gui.screens.Screen.hasShiftDown()?append(order.name()):order.name(),screen.target()));
        }
        if(!point)wrap(get("desk.target_hint"),SOFT);
        else line(get("desk.label.add_step"),get("desk.label.shift_order"),SOFT);
        y+=5;
    }

    private void stages() {
        var order=OrderWheel.ORDERS.get(stageAction);
        tile(0,2,order.label()+"   ›",ACTIVE,()->stageAction=(stageAction+1)%OrderWheel.ORDERS.size());
        tile(1,2,get("desk.gate."+gate.name().toLowerCase(java.util.Locale.ROOT))+"   ›",ACTIVE,()->gate=Gate.values()[(gate.ordinal()+1)%Gate.values().length]);
        boolean missing=screen.map.tx<0 && !order.name().equals("follow");
        boolean available=board.squads().stream().anyMatch(this::orderTarget);
        tile(0,2,missing?get("desk.label.choose_a_target"):get("desk.label.step"),missing || !available?LOCKED:PRIMARY,()->issue(append(order.name()),screen.target()));
        tile(1,2,get("desk.label.signal"),signalling()?PRIMARY:LOCKED,()->issue("signal"));
        boolean queued=queuedStages()>0;
        tile(0,2,get("desk.label.undo_last"),queued?DEFAULT:LOCKED,()->issue("undo"));
        tile(1,2,get("desk.label.clear"),queued?DANGER:LOCKED,()->issue("clear"));
        wrap(get("desk.label.shift_left_click_to_add_a_destination")+switch(gate){
            case ARRIVAL -> get("desk.label.leave_once_the_main_group_arrives");
            case SIGNAL -> get("desk.label.sergeant_awaits_a_signal_at_the_last_pos");
            case GROUP -> get("desk.label.wait_for_all_selected_squads_and_their_s");
            case QUIET -> get("desk.label.no_shell_bursts_near_the_rally_point_or");
        },SOFT);
        for (long id:board.squads()) if(orderTarget(id)) {
            var v=board.field().commands().get(id);
            if(v==null) continue;
            key("№"+id+"  ·  "+v.queue().size()+" / "+CommandPlan.LIMIT);
            label(v.queue().isEmpty()?get("desk.label.no_further_steps"):v.waiting(),v.queue().isEmpty()?SOFT:GOLD);
            int i=0;
            for(var step:v.queue()) {
                line(++i+"  "+OrderWheel.label(step.action())+"  "+step.x()+" / "+step.z(),get("desk.gate."+step.gate().name().toLowerCase(java.util.Locale.ROOT)),SEA);
            }
        }
    }

    private void formations(CommandPlan.View v) {
        var forms=Formation.values();
        for(int i=0;i<forms.length;i++){
            var form=forms[i];
            tile(i==4?0:i%2,i==4?1:2,get("desk.formation."+form.name().toLowerCase(java.util.Locale.ROOT)),v!=null && v.formation()==form?ACTIVE:DEFAULT,
                    ()->issue("form_"+form.name()));
        }
        if(v!=null && v.narrow()) wrap(get("desk.label.squad_switches_to_a_column_in_narrow_gap"),GOLD);
        key(get("desk.label.pursuit_limit"));
        int[] ranges={2,4,7};
        String[] commands={"tight","normal","wide"};
        for(int i=0;i<3;i++) {
            int k=i;
            tile(i,3,ranges[i]+get("desk.label.blocks"),v!=null && v.radius()==ranges[i]?ACTIVE:DEFAULT,()->issue(commands[k]));
        }
        wrap(get("desk.label.shields_guard_the_entrance_and_archers_t"),SOFT);
        for(long id:board.squads()) if(chosen(id)) {
            var view=board.field().commands().get(id);
            if(view!=null)line(get("desk.label.squad")+id,get("desk.formation."+view.formation().name().toLowerCase(java.util.Locale.ROOT))+" · "+view.radius()+get("desk.label.blocks"),SEA);
        }
    }

    private void roster(long id,CommandPlan.View v) {
        if(id!=0 && v!=null) {
            if(v.demobilizing()) {
                tile(0,1,get("desk.label.cancel_disbanding_follow_me"),ACTIVE,()->send("order "+id+" follow 0 0"));
                wrap(get("desk.label.squad_returning_to_barracks_soldiers_rej"),GOLD);
            } else if(v.delegated() || v.temporary()) {
                wrap(get("desk.label.recruited_by")+v.owner()+" · "+(v.temporary()?get("desk.label.temporary_command"):get("desk.label.assigned_by_hq")),GOLD);
                wrap(v.temporary()?get("desk.label.the_squad_reverts_to_its_commander_on_th"):
                        get("desk.label.to_disband_commander")+board.field().leader()+get("desk.label.must_revoke_the_transfer_disbanding_requ")+v.owner()+".",SOFT);
            } else tile(0,1,get("desk.label.recall_and_disband")+id,DANGER,()->screen.confirm(get("desk.label.recall_and_disband")+id,"disband "+id));
            var card=board.field().squads().getOrDefault(id,List.of());
            wrap(get("desk.brief.command",v.controller()),SEA);
            if(!card.isEmpty() && fold(Fold.SERVICE,get("desk.label.briefing")))
                for(int i=0;i<card.size();i++)if(i!=1)wrap(card.get(i),SOFT);
            var alerts=board.marks().stream().filter(m->m.kind().equals("straggler/"+id)).toList();
            if(!alerts.isEmpty()) {
                key(get("desk.label.needs_help")+alerts.size());
                for(var a:alerts) {
                    wrap(a.label(),a.color());
                    tile(0,1,get("desk.label.show_on_map")+a.x()+" / "+a.z()+"  ›",ACTIVE,()->{
                        TacticalMap.forces=true;
                        screen.map.surface();
                        screen.map.lens.near(a.x()+.5,a.z()+.5,64);
                    });
                }
            }
            if(v.bandages()>0 || v.engineer()) line(get("desk.label.bandages")+v.bandages(),v.engineer()?get("desk.label.engineer_on_duty"):"",SEA);
            if(!v.posts().isEmpty()) {
                key(get("desk.label.battle_positions"));
                for(var post:v.posts()) line("№"+post.fighter()+"  "+TacticalMap.postRole(post.role()),post.x()+" / "+post.z(),SEA);
            }
            key(get("desk.label.retreat_policy"));
            cmd(0,3,get("desk.label.cautious"),"order "+id+" cautious "+screen.target());
            cmd(1,3,get("desk.label.normal"),"order "+id+" balanced "+screen.target());
            cmd(2,3,get("desk.label.stand_fast"),"order "+id+" laststand "+screen.target());
        } else {
            key(get("desk.label.roster_and_disbanding"));
            for(long number:board.squads()) {
                var card=board.field().squads().getOrDefault(number,List.of());
                tile(0,1,get("desk.label.squad")+number+get("desk.label.open"),DEFAULT,()->{pick(0);pick(number);});
                if(card.size()>1)wrap(card.get(1),SOFT);
            }
        }
    }
    int page;
    private int ammo,shots=1,delay,entry;
    private static final String[] TOOLS={"desk.label.foxhole","desk.label.trench","desk.label.blockade","desk.label.parapet","desk.label.bunker","desk.label.large_bunker","desk.label.depot","desk.label.gun_2"};
    private static final Kind[] TYPES={Kind.TRENCH,Kind.DITCH,Kind.ROOF,Kind.WALL,Kind.BUNKER,Kind.FORT,Kind.STORE,Kind.GUN};
    private static final String[] SHELLS={"he","siege","smoke"};
    private void work(){
        String[] pages={get("desk.label.blueprint"),get("desk.label.crew"),get("desk.label.fire_2")};
        for(int i=0;i<pages.length;i++){
            int tab=i;
            tile(i,3,pages[i],page==i?ACTIVE:DEFAULT,()->{page=tab;screen.scroll=0;if(tab==2 && screen.map.draft.gun()!=null)screen.map.draft.focusGun(screen.map.draft.gun());});
        }
        if(screen.map.floor()!=0 && page!=1){
            wrap(get("desk.floor"),GOLD);
            tile(0,1,get("desk.surface"),PRIMARY,screen.map::surface);
            return;
        }
        var state=board.field().workshop();
        var draft=screen.map.draft;
        draft.workPanel(this);
        if(draft.active && draft.drawingWork())return;
        var stake=state.stake();
        if(page!=2 && stake!=null)
            cmd(0,1,get("desk.label.clear_trench_start")+stake.x()+" / "+stake.z(),"works unmark "+stake.expires());
        if(page!=2 && screen.map.tx>=0)for(var plot:state.plots()) {
            if(!plot.ready() || !plot.plan().covers(screen.map.tx,screen.map.tz) || plot.garrison().isBlank())continue;
            String key="lastbahmut.01.plan."+plot.plan().kind().name().toLowerCase(java.util.Locale.ROOT);
            wrap(Component.translatable(key).getString()+" · "+plot.garrison(),SEA);
            break;
        }
        if(page==2){
            var gun=draft.gun();
            if(gun==null && !state.guns().isEmpty()) {
                wrap(get("desk.label.gun_unavailable_select_another_and_choos"),GOLD);
                tile(0,1,get("desk.label.select_gun"),PRIMARY,draft::nextGun);
            }
            else if(gun==null)wrap(get("desk.label.build_a_gun_under_blueprint"),GOLD);
            else {
                var p=gun.plan();
                tile(0,1,get("desk.label.battery")+gun.id()+"   ·   "+p.x()+" / "+p.z()+"    ›",ACTIVE,draft::nextGun);
                line(gun.staffed()?get("desk.label.crew_ready"):get("desk.label.crew_needed"),get("desk.label.shells_3")+gun.ammo()+" / 6",gun.staffed()?SEA:GOLD);
                if(gun.mission()!=0) {
                    wrap(get("desk.battery.mission",gun.mission(),gun.remaining()),GOLD);
                    if(gun.canCancel())cmd(0,1,get("desk.battery.cancel",gun.mission()),"fire cancel "+gun.mission());
                }
                if(gun.ammo()<6) {
                    wrap(get("desk.battery.supply",gun.supply()),SOFT);
                    if(gun.refill()>0)cmd(0,1,get("desk.battery.refill",gun.refill()),
                            "repair gun "+gun.id()+" "+gun.refill());
                    else wrap(get("desk.battery.engineer",FrontClient.useKey()),SOFT);
                }
                if(gun.ready()>board.ticks())label(get("desk.label.reloading")+Board.time(gun.ready()-board.ticks()),GOLD);
            }
            for(var request:board.field().mail().requests()) {
                var age=Board.time(board.ticks()-request.seen());
                tile(0,1,get("desk.label.request")+request.label()+" · "+age,ACTIVE,()->focus(request.x(),request.z()));
            }
            key(get("desk.label.ammunition"));
            String[] types={get("desk.label.high_explosive"),get("desk.label.siege"),get("desk.label.smoke")};
            for(int i=0;i<3;i++) {
                int type=i;
                tile(i,3,types[i],ammo==i?ACTIVE:DEFAULT,()->ammo=type);
            }
            counter(get("desk.label.rounds"),shots,()->shots=Math.max(1,shots-1),()->shots=Math.min(6,shots+1));
            counter(get("desk.label.delay_s"),delay,()->delay=Math.max(0,delay-5),()->delay=Math.min(300,delay+5));
            boolean point=screen.map.tx>=0;
            String reason=gun==null?get("desk.label.no_guns"):
                    gun.mission()!=0?get("desk.battery.busy",gun.mission()):
                    !point?get("desk.label.choose_a_target_on_the_map"):state.preparation()?get("desk.label.preparing"):
                    board.field().transport().aboard()?get("desk.label.dismount_first"):!gun.staffed()?get("desk.label.crew_needed"):
                    !gun.canFire()?get("desk.battery.approach"):
                    shots>gun.ammo()?get("desk.label.not_enough_shells"):draft.range(gun,screen.map.tx,screen.map.tz);
            if(gun!=null && !point)wrap(get("desk.label.pick_a_point_between_the_red_and_gold_ar"),GOLD);
            if(gun!=null && !gun.staffed())wrap(get("desk.label.stand_within_6_blocks_of_the_gun_or_brin"),GOLD);
            if(gun!=null && gun.staffed() && gun.mission()==0 && !gun.canFire())
                wrap(get("desk.battery.remote"),GOLD);
            if(gun!=null && point)line(get("desk.label.range"),Math.round(Math.hypot(gun.plan().x()-screen.map.tx,
                    gun.plan().z()-screen.map.tz))+get("desk.label.blocks"),PAPER);
            if(reason.isEmpty()) {
                int tx=screen.map.tx,tz=screen.map.tz;
                var shell=ru.lastbahmut.engineering.Shell.fire(gun.plan(),tx,tz,board.ticks());
                var round=ru.lastbahmut.siege.FireControl.Round.parse(SHELLS[ammo]);
                boolean smoke=round==ru.lastbahmut.siege.FireControl.Round.SMOKE;
                int radius=smoke?ru.lastbahmut.siege.BattleDamage.SMOKE_RADIUS:round.radius;
                boolean friends=ru.lastbahmut.siege.FireSafety.near(state.allies(),tx,tz,radius)
                        || board.marks().stream().anyMatch(m->switch(m.kind()) {
                    case "squad","friend","care","player","wagon" -> Math.hypot(m.x()-tx,m.z()-tz)<=radius+5;
                    default -> false;
                });
                String flight=smoke?get("desk.battery.smoke",shell.duration()/20.0,
                        ru.lastbahmut.siege.BattleDamage.SMOKE_TICKS/20,radius):
                        get("desk.battery.flight",shell.duration()/20.0,radius);
                wrap(flight,SOFT);
                var fix=ru.lastbahmut.siege.FireSafety.latest(state.evidence(),tx,tz);
                if(fix!=null)wrap(get("desk.battery.report",fix.label(),Board.time(board.ticks()-fix.seen())),GOLD);
                else wrap(get("desk.battery.sight"),GOLD);
                String warning=friends?get(smoke?"desk.battery.allies":"desk.label.friendlies_may_be_in_the_blast_area_chec"):"";
                if(friends)wrap(warning,RED);
                // Keep the gun, target and cost that were actually drawn, even if a key moves the cursor.
                String target=screen.target();
                String order="fire "+target+" "+SHELLS[ammo]+" "+shots+" "+delay+" "+gun.id();
                String review=get("desk.label.battery")+gun.id()+" · "+get("desk.fire",types[ammo],shots,target,delay)
                        +" "+flight+(friends?" "+warning:"");
                tile(0,1,get("desk.label.fire")+target,DANGER,()->screen.confirm(review,order));
            } else tile(0,1,reason,LOCKED,null);
            cmd(0,1,get("desk.battery.repair"),"fire clear");
            key(get("desk.label.fire_missions"));
            for(String s:state.battery())wrap(s,SOFT);
            wrap(get("desk.label.range_40_240_blocks_distant_targets_requ"),SOFT);
            return;
        }
        if(page==1){
            line(get("desk.label.builders")+state.crew()+" / 6",get("desk.label.reserve_2")+state.reserve(),SEA);
            String reason=board.paused()?get("desk.label.match_paused"):!state.canPlan()?get("desk.label.the_host_engineer_or_officer_assigns_the"):
                    state.crew()>=6?get("desk.label.crew_full"):state.reserve()==0?get("desk.label.no_available_reserves"):"";
            tile(0,2,get("desk.label.recall_1"),!board.paused() && state.canPlan() && state.crew()>0?DEFAULT:LOCKED,()->send("works crew "+(state.crew()-1)));
            tile(1,2,get("desk.label.assign_1"),reason.isEmpty()?PRIMARY:LOCKED,
                    ()->send("works crew "+(state.crew()+1)));
            if(!reason.isBlank())wrap(reason,GOLD);
            else if(state.crew()==0)wrap(get("desk.label.assign_builders_from_the_reserve_they_wi"),GOLD);
            cmd(0,2,get("desk.label.help_nearby"),"works join");cmd(1,2,get("desk.label.repair"),"repair");
            cmd(0,1,get("desk.label.dig_ahead"),"build trench");
            key(get("desk.label.jobs")+board.jobs().size());
            var plots=state.plots().stream().filter(plot->plot.id()>0).toList();
            var selected=plots.stream().filter(plot->plot.id()==entry).findFirst().orElse(null);
            if(selected==null && entry!=0) {
                entry=0;
                screen.feedback(get("desk.label.the_object_changed_select_it_again"));
            }
            if(!plots.isEmpty()) {
                tile(0,1,selected==null?get("desk.label.select_a_work_site"):"№"+entry+" · "+selected.progress()+"%   ›",ACTIVE,()->{
                    var plot=plots.get((plots.indexOf(selected)+1)%plots.size());
                    entry=plot.id();focus(plot.plan().x(),plot.plan().z());
                });
                if(selected!=null) {
                    int number=selected.id();
                    cmd(0,3,get("desk.label.help"),"works join "+number);
                    cmd(1,3,get("desk.label.urgent"),"works priority "+number+" 1");
                    tile(2,3,get("desk.label.cancel"),DANGER,()->screen.confirm(get("desk.label.cancel_job")+number,"works cancel "+number));
                }
            }
            for(String s:board.jobs())wrap(s,SOFT);
            if(board.jobs().isEmpty())label(get("desk.label.plots_clear"),SOFT);
            wrap(get("desk.label.stand_within_8_blocks_and_hold")+FrontClient.useKey()+get("desk.label.with_a_shovel_use_an_axe_for_fortificati"),SOFT);
            return;
        }
        if(!board.jobs().isEmpty())
            tile(0,1,state.crew()==0?get("desk.label.no_builders_open_crew"):get("desk.label.review_queue"),DEFAULT,()->{
                page=1;screen.scroll=0;
            });
        Board.Storage stock=draft.stock();
        tile(0,1,(stock.id()==0?get("desk.label.rear"):get("desk.label.depot_2")+stock.id())+"  ·  "+stock.basic()+get("desk.label.basic")+stock.steel()+get("desk.label.reinforced"),
                state.stores().size()>1?ACTIVE:DEFAULT,draft::cycle);
        for(int i=0;i<TYPES.length;i++) {
            Kind k=TYPES[i];
            tile(i%2,2,get(TOOLS[i]),draft.tool==k?ACTIVE:DEFAULT,()->{
                if(draft.tool==k)draft.stop();else draft.choose(k);
            });
        }
        if(draft.tool!=null) {
            var k=draft.tool;
            tile(0,2,draft.facing()+"   R",DEFAULT,draft::rotate);
            tile(1,2,get("desk.label.reset"),DEFAULT,draft::clear);
            counter(get("desk.label.priority"),draft.priority,()->draft.priority=Math.max(1,draft.priority-1),
                    ()->draft.priority=Math.min(5,draft.priority+1));
            var q=draft.quote;
            if(q!=null) {
                line(draft.placed()?draft.dimensions():get("desk.label.preview"),get("desk.label.sections")+q.accepted()+" / "+q.parts().size(),SEA);
                line(get("desk.label.cost")+q.basic()+" + "+q.steel()+get("desk.label.reinforced_2"),get("desk.label.work")+Board.time(q.ticks()),PAPER);
                if(q.accepted()>0)label(draft.estimate(),SEA);
                wrap(draft.balance(),SOFT);
                if(q.missingBasic()+q.missingSteel()>0)label(get("desk.label.short_by")+q.missingBasic()+" + "+q.missingSteel()+get("desk.label.reinforced_2"),GOLD);
                wrap(draft.obstacle(),RED);
            } else {
                line(get(TOOLS[List.of(TYPES).indexOf(k)]),get("desk.label.price")+k.cost+" + "+k.reinforced()+get("desk.label.reinforced_2"),GOLD);
                label(k.line()?get("desk.label.drag_a_line_on_the_map"):get("desk.label.choose_a_location_on_the_map"),PAPER);
            }
            boolean ok=state.canPlan() && draft.canSubmit();
            tile(0,1,!state.canPlan()?get("desk.label.no_approval_rights"):ok?get("desk.label.approve")+q.accepted()+get("desk.label.sections_2"):get("desk.label.approve_2"),
                    ok?PRIMARY:LOCKED,()->{
                        if(!draft.canSubmit() || draft.quote!=q)return;
                        pendingWorks=DeskSubmission.Works.of(draft.command(),q);
                        send(draft.command());
                    });
            if(k.cut())wrap(get("desk.label.the_gold_square_is_a_firing_step_jump_in"),GOLD);
            if(k==Kind.GUN)wrap(get("desk.label.the_arrow_shows_where_the_barrel_points")+FrontClient.useKey()+get("desk.label.on_a_finished_gun_opens_the_sights"),GOLD);
            wrap(get("desk.label.teal_is_open_red_is_occupied_and_gold_in"),SOFT);
        } else {
            wrap(get("desk.label.select_a_tool_draw_a_line_or_place_an_ob"),SOFT);
            line(get("desk.label.builders")+state.crew(),get("desk.label.reserve_2")+state.reserve(),SEA);
        }
        if(stock.id()!=0){
            key(get("desk.label.restock_depot")+stock.id());
            cmd(0,2,get("desk.label.basic_5"),"works load "+stock.id()+" basic");cmd(1,2,get("desk.label.reinforced_5"),"works load "+stock.id()+" steel");
        }
    }
    private void council() {
        for(var line:board.field().council())wrap(line,GOLD);
    }

    private void supply(){
        if(CampaignMenu.yard(this))return;
        relief();
        council();
        var mill=board.field().millRepair();
        if(mill!=null) {
            key(get("desk.label.large_sawmill"));
            wrap((mill.working()?get("desk.label.crew_repairing_workshop"):get("desk.label.work_suspended_repairs"))+mill.seconds()+get("desk.label.s"),GOLD);
            if(!mill.working()) {
                if(!mill.lock().isEmpty())wrap(mill.lock(),SOFT);
                else if(board.field().canManage())primary(get("desk.label.repair_1_reserve"),"sawmill "+mill.revision());
                else wrap(get("desk.label.ask_the_commander_or_quartermaster_for_a"),SOFT);
            }
        }
        rear.draw(board.rear());
        CampaignMenu.supply(this);
        if(fold(Fold.PRODUCTION,get("desk.label.production")))production();
        if(!fold(Fold.STOCK,get("desk.label.field_depot")))return;
        for(int i=0;i<Math.min(16,board.ledger().size());i+=2) {
            String second=i+1<board.ledger().size()?board.ledger().get(i+1):"";
            line(board.ledger().get(i),second,SOFT);
        }
        wrap(get("desk.label.deputy")+board.field().deputy(),SEA);
    }

    private void production(){
        String shift=JOBS[job]+" ";
        tile(0,5,"<",DEFAULT,()->job=Math.floorMod(job-1,JOBS.length));
        mid(g,get(NAMES[job]),x+w/2,y+6,PAPER);
        tile(4,5,">",DEFAULT,()->job=(job+1)%JOBS.length);
        label(board.ledger().stream().filter(s->s.startsWith(shift)).findFirst()
                .map(s->get("desk.label.shift")+s.substring(shift.length())).orElse(get("desk.label.no_crew_assigned")),SEA);
        if(board.field().canManage())for(int i=0;i<3;i++){
            int count=i*MAX[job]/2;
            cmd(i,3,count+get("desk.label.people_2"),"work "+JOBS[job]+" "+count);
        }
    }
    boolean editing;
    String comment="";
    private int address;
    private final java.util.Set<Long> outbound=new java.util.LinkedHashSet<>(),inbox=new java.util.LinkedHashSet<>();
    private static String numbers(java.util.Set<Long> ids) {
        return ids.isEmpty()?"":" "+String.join(",",ids.stream().map(Object::toString).toList());
    }
    private void selectLetter(Board.Letter letter) {
        var ids=letter.action()==1?outbound:inbox;
        if(!ids.remove(letter.id())) {
            if(ids.size()>=8){screen.feedback(get("desk.label.select_up_to_eight_markers_at_a_time"));return;}
            ids.add(letter.id());
        }
    }
    private void post(Board.Post post) {
        key(get("desk.label.pigeon_post"));
        wrap(post.status(),SEA);
        if(post.canManage())tile(0,1,post.clerk()?get("desk.label.dismiss_clerk"):get("desk.label.duty_clerk_1_ration_per_marker"),
                post.clerk()?ACTIVE:DEFAULT,()->send(post.clerk()?"clerk off":"clerk on"));
        outbound.removeIf(id->post.entries().stream().noneMatch(r->r.id()==id && r.action()==1));
        inbox.removeIf(id->post.entries().stream().noneMatch(r->r.id()==id && r.action()==2));
        if(address>0 && !post.addresses().contains(address))address=0;
        var options=new java.util.ArrayList<>(List.of(0,-1));
        options.addAll(post.addresses());
        String destination=address==0?get("desk.label.this_hq"):address<0?get("desk.label.all_hqs"):get("desk.label.hq")+address;
        tile(0,2,destination+"  ›",ACTIVE,()->address=options.get((options.indexOf(address)+1)%options.size()));
        tile(1,2,get("desk.label.publish")+(inbox.isEmpty()?"":" · "+inbox.size()),post.atDesk()?DEFAULT:LOCKED,()->
                send("publish"+(address==0?"":address<0?" all":" to "+address)+numbers(inbox)));
        if(board.kit().equals("scout") || board.kit().equals("sniper")){
            String note=comment.isEmpty() && !editing?get("desk.label.report_comment"):comment+(editing?"_":"");
            if(editing && len(note)>w-10)note="…"+FONT.plainSubstrByWidth(note,w-20,true);
            tile(0,1,note,editing?ACTIVE:DEFAULT,()->editing=true);
            String ids=outbound.isEmpty()?post.entries().stream().filter(r->r.action()==1)
                    .findFirst().map(r->" "+r.id()).orElse(""):numbers(outbound);
            if(post.handDesk()>0)tile(0,1,get("desk.label.deliver_in_person_table")+post.handDesk(),ids.isEmpty()?LOCKED:ACTIVE,
                    ()->send("dispatch hand "+post.handDesk()+ids));
            wrap(ReportText.hint(post),SOFT);
            boolean ready=post.destination()>0 && post.latest()>0 && !ids.isEmpty();
            String selectedIds=outbound.isEmpty()?" "+post.latest():numbers(outbound);
            tile(0,1,get("desk.label.send")+(outbound.isEmpty()?get("desk.label.latest_marker"):" · "+outbound.size()),ready?PRIMARY:LOCKED,()->{
                if(ids.isEmpty()){screen.feedback(get("desk.label.no_recent_personal_markers"));return;}
                String cmd="dispatch"+selectedIds+" "+comment.trim();
                if(cmd.length()>160){screen.feedback(get("desk.label.shorten_the_comment_or_select_fewer_mark"));return;}
                pendingReport=new DeskSubmission.Report(outbound.isEmpty()?java.util.Set.of(post.latest()):outbound,comment);
                send(cmd.trim());
            });
        }
        cmd(0,2,get("desk.label.training_flight"),"loft train");
        tile(1,2,get("desk.hearsay"),screen.map.tx>=0?DEFAULT:LOCKED,()->send("spot word "+screen.target()));
        if(post.entries().isEmpty())wrap(get("desk.label.a_scout_or_sniper_must_keep_the_target_i"),SOFT);
        else {
            key(get("desk.label.letters")+post.entries().size());
            for(var letter:post.entries()){
                if(letter.action()==0)wrap(letter.title(),SOFT);
                else {
                    boolean checked=(letter.action()==1?outbound:inbox).contains(letter.id());
                    tile(0,1,(checked?"✓  ":"")+letter.title(),checked?ACTIVE:DEFAULT,()->selectLetter(letter));
                }
                if(!letter.comment().isBlank())wrap(letter.comment(),GOLD);
            }
        }
        if(!fold(Fold.LOFT,get("desk.label.pigeon_lofts")))return;
        cmd(0,2,get("desk.label.deploy"),"loft build");cmd(1,2,get("desk.label.register"),"loft bind");
        cmd(0,2,get("desk.label.repair"),"loft repair");cmd(1,2,get("desk.label.list"),"loft list");
    }
    private void intel(){
        key(get("desk.label.hq_forecast"));
        wrap(board.field().forecast(),PAPER);
        if(!board.field().mail().contacts().isEmpty()) {
            key(get("desk.label.request_fire"));
            for(var mark:board.field().mail().contacts().stream().limit(5).toList())
                cmd(0,1,mark.label()+" · "+mark.x()+" / "+mark.z()+" · "+Board.time(board.ticks()-mark.seen()),
                        "support "+mark.mark());
            wrap(get("desk.label.request_valid_for_one_minute_the_gun_cre"),SOFT);
        }
        post(board.field().mail());
        key(get("desk.label.sightings"));
        for(var m:board.marks())if(m.kind().equals("intel")||m.kind().equals("stale")){
            line(fit(m.label(),w-70),m.x()+" / "+m.z(),m.color());
        }
        wrap(get("desk.label.select_letters_and_publish_at_an_active"),SOFT);
    }
    private void medics(){
        var care=board.field().care();
        boolean casualty=board.field().casualty();
        if(casualty)wrap(CareText.headline(board),PAPER);
        else {
            relief();
            key(get("desk.label.help_nearby_2"));
        }
        boolean confirming=care.giveUpCommand().equals("giveup confirm");
        if(!care.aidHint().isEmpty())tile(0,1,FrontClient.label(FieldAlerts.Offer.care(FieldAlerts.Key.AID,care,board.revision())),care.aidCommand().isEmpty()?LOCKED:confirming?DEFAULT:PRIMARY,
                ()->send(care.aidCommand()));
        if(!care.carryHint().isEmpty())tile(0,1,FrontClient.label(FieldAlerts.Offer.care(FieldAlerts.Key.CARRY,care,board.revision())),care.carryCommand().isEmpty()?LOCKED:DEFAULT,
                ()->send(care.carryCommand()));
        if(casualty) {
            var post=board.returnPoint();
            if(post!=null) {
                tile(0,1,SoloHud.markLabel(post),ACTIVE,()->focus(post.x(),post.z()));
                wrap(care.carryCommand().equals("carry front")?get("desk.label.you_chose_to_return_at_the_fortress"):
                        get("desk.label.your_return_point_is_checked_before_depl"),SOFT);
            }
            if(!care.giveUpCommand().isEmpty()) {
                wrap(CareText.price(care),GOLD);
                // Keep confirmation away from the original click, including a fast double click.
                if(confirming) {
                    primary(get("desk.label.keep_waiting_for_help"),"giveup cancel");
                    tile(0,1,get("desk.label.confirm_loss_of_life"),DANGER,()->send(care.giveUpCommand()));
                } else tile(0,1,get("desk.label.decline_help"),DANGER,()->send(care.giveUpCommand()));
            }
            relief();
            if(!care.giveUpCommand().isEmpty())wrap(get("desk.label.bandaging_gives_you_8_minutes_to_evacuat"),SOFT);
            return;
        }
        if(care.aidHint().isEmpty() && care.carryHint().isEmpty())wrap(get("desk.label.move_within_four_blocks_of_the_casualty"),SOFT);
        wrap(get("desk.label.a_medic_can_revive_a_stabilised_soldier"),SOFT);
        if(!board.profile().equals("mill")){
            key(get("desk.label.medical_service"));
            primary(get("desk.label.request_evacuation"),"rescue");
            for(String s:board.field().rescue())wrap(s,PAPER);
        }
    }
    private int recipient;
    private void delegate() {
        var roster=board.field().roster();
        if(roster.size()<2 || board.field().commands().isEmpty())return;
        key(get("desk.label.squad_command"));
        recipient=Math.floorMod(recipient,roster.size());
        var name=roster.get(recipient);
        tile(0,1,get("desk.label.transfer")+name+"    ›",ACTIVE,()->recipient=(recipient+1)%roster.size());
        wrap(get("desk.label.a_commander_can_lead_three_squads_an_off"),SOFT);
        for(var e:board.field().commands().entrySet()) {
            long id=e.getKey();
            var detail=e.getValue();
            line("№"+id+"  ·  "+detail.owner(),detail.controller()+(detail.temporary()?get("desk.label.temporary"):""),SEA);
            tile(0,2,get("desk.label.transfer_2"),name.equals(detail.controller())?LOCKED:DEFAULT,
                    ()->screen.confirm(get("desk.transfer",id,name),"delegate "+id+" "+name));
            tile(1,2,get("desk.label.recall"),detail.delegated() || detail.temporary()?DANGER:LOCKED,
                    ()->screen.confirm(get("desk.revoke",id,detail.owner()),"revoke "+id));
        }
    }

    private void subtitleControls() {
        tile(0,1,get("desk.label.field_subtitles")+FieldSubtitles.setting()+"  ›",DEFAULT,FrontClient::cycleSubtitles);
        FieldSubtitles.preview(g,x,y,w-6);
        y+=20;
    }

    private void radio(){
        wrap(RadioKey.keyName()+(ru.lastbahmut.voice.RadioSwitch.available()
                ?get("desk.label.hold_until_the_frequency_is_confirmed_th")
                :get("desk.label.signals_without_voice_select_a_phrase_to")),SOFT);
        key(get("desk.label.signal_my_position"));
        wrap(ru.lastbahmut.client.orders.FieldSignals.suggestion(board),SEA);
        signals.draw();
        FieldBindings.warning(this);
        y+=5;
        if(fold(Fold.FREQUENCY,get("desk.label.frequency")+" · "+RadioKey.channelName(board.radio())))
            frequencies();
        if(fold(Fold.COMMAND,get("desk.label.command")))commanders();
        if(board.profile().equals("mill"))post(board.field().mail());
        else if(fold(Fold.STATION,get("desk.label.station")+(board.broadcasting()?" · "+get("hud.broadcast"):"")))
            CampaignMenu.radio(this);
    }

    private void frequencies(){
        for(int i=0;i<CHANS.length;i++){
            String channel=CHANS[i];
            tile(i%2,2,RadioKey.channelName(channel),channel.equals(board.radio())?ACTIVE:channel.equals("sos")?DANGER:DEFAULT,()->send("channel "+channel));
        }

    }

    private void commanders(){
        line(get("desk.label.commander"),board.field().leader(),SEA);
        line(get("desk.label.deputy_2"),board.field().deputy(),PAPER);
        var me=net.minecraft.client.Minecraft.getInstance().player;
        if(board.leader() && me!=null && board.field().leader().equals(me.getGameProfile().getName()))delegate();
        if(board.leader()) for(String name:board.field().roster()) {
            if(name.equals(board.field().leader()))continue;
            label(name,SOFT);
            cmd(0,2,get("desk.label.appoint_deputy"),"deputy "+name);
            tile(1,2,get("desk.label.hand_over_hq"),DANGER,()->screen.confirm(get("desk.label.transfer_hq")+name,"lead "+name));
        }
        if(board.leader())cmd(0,1,get("desk.label.save_campaign"),"save");

    }
    private void briefing() {
        var field=board.field();
        line(BriefingText.phase(board),get("desk.brief.team",board.players()),SEA);
        if(field.stalled() || board.paused())return;
        if(field.casualty()) {
            wrap(CareText.headline(board),GOLD);
            tile(0,1,get("desk.label.medical"),PRIMARY,()->screen.select(screen.tabs().indexOf(DeskPage.CARE)));
            return;
        }
        if(board.profile().equals("mill")) {
            line(millRoad(),Board.time(3600-board.ticks()),GOLD);
            wrap(board.headline(),PAPER);
            tile(0,1,get("desk.page.evacuation"),PRIMARY,()->screen.select(0));
            return;
        }
        var plan=field.operation();
        if(plan!=null) {
            var target=plan.target();
            tile(0,1,FieldObjective.route(board,target)+" · "+target.x()+" / "+target.z(),ACTIVE,
                    ()->focus(target.x(),target.z()));
            var alert=plan.defence();
            if(alert!=null)tile(0,1,alert.benefit()+" · "+alert.title(),DANGER,()->focus(alert.x(),alert.z()));
            if(!field.solo()) {
                int job=plan.duty()>0?plan.duty()-1:plan.owners().indexOf("");
                if(job>=0 && job<plan.duties().size()) {
                    String label=get(plan.duty()>0?"desk.brief.yours":"desk.brief.vacancy");
                    tile(0,1,label+" · "+FieldObjective.duty(board,job+1),DEFAULT,()->screen.select(7));
                }
            }
            if(field.workshop().preparation() || !field.transport().available())
                tile(0,1,get("desk.label.operation"),PRIMARY,()->screen.select(7));
            else guide.arrival(target.x(),target.z(),true);
        } else if(field.transport().available())guide.arrival(0,0,false);
        else tile(0,1,get("desk.label.orders"),PRIMARY,()->screen.select(0));
        if(fold(Fold.TEAM,get("desk.label.players"))) {
            if(!field.leader().isBlank())wrap(get("desk.brief.command",field.leader()),SEA);
            for(var name:field.roster()) {
                var ally=board.marks().stream().filter(m->m.kind().equals("friend") && m.label().equals(name)).findFirst();
                if(ally.isPresent()) {
                    var mark=ally.get();
                    tile(0,1,name+" · "+mark.x()+" / "+mark.z(),DEFAULT,()->inspect(mark));
                } else label(name,SOFT);
            }
            if(plan!=null && !field.solo()) {
                for(int i=0;i<Math.min(plan.duties().size(),plan.owners().size());i++) {
                    int task=i+1;
                    String owner=plan.owners().get(i),duty=FieldObjective.duty(board,i+1);
                    if(owner.isEmpty())tile(0,1,duty+" · "+get("desk.label.claim"),DEFAULT,()->send("duty "+task));
                    else line(duty,owner,SOFT);
                }
            }
        }
        if(fold(Fold.REPORTS,get("desk.brief.detail"))) {
            if(plan!=null)wrap(plan.summary(),PAPER);
            if(field.broken())wrap(get("desk.brief.bridge"),RED);
            stock();
            for(var batch:field.deliveries())guide.firstDelivery(batch);
            if(field.transport().available())tile(0,1,get("desk.label.wagon_rides"),DEFAULT,()->screen.select(8));
            tile(0,1,get("desk.label.supply"),DEFAULT,()->screen.select(2));
        }
    }

    private void stock() {
        var ranks=board.field().recruitment();
        if(ranks!=null)wrap(get("desk.brief.stock",ranks.people(),ranks.kits(),ranks.arrows()),PAPER);
        if(board.desk().here())
            line(get("desk.label.rations")+board.desk().food(),get("desk.label.materials")+board.desk().material(),GOLD);
    }

    private void journal(){
        if(board.phase().equals("ACTIVE")){
            briefing();
            tile(0,1,get("desk.label.settings"),settings?ACTIVE:DEFAULT,()->settings=!settings);
            if(settings){
                String wheel=FieldBindings.keyName(FrontClient.WHEEL);
                tile(0,1,wheel+(OrderWheel.toggleOnly?get("desk.label.click_only"):get("desk.label.gesture_or_click")),ACTIVE,
                        FrontClient::toggleWheel);
                FieldBindings.settings(this);
                subtitleControls();
                FieldBindings.list(this);
            }
            key(get("desk.label.recent_events"));
        }
        if(board.journal().isEmpty())label(get("desk.label.no_events_yet"),SOFT);
        for(var s:board.journal()) {
            y+=3;wrap(s,PAPER);box(g,x,y,w,1,LINE);y+=6;
        }
    }
    private void results(boolean mill) {
        key(get("desk.label.outcome"));
        if(!mill && board.outcome()!=null)CampaignMenu.outcome(this,board.outcome());
        else {
            wrap(board.headline(),SEA);wrap(board.detail(),PAPER);
            wrap(board.advice(),GOLD);
        }
        if(mill && board.leader()){
            key(get("desk.label.play_again"));
            for(int i=0;i<4;i++)cmd(i%2,2,get(SCENES[i]),"replay "+VARIANTS[i]);
        }
        if(!mill){
            CampaignMenu.results(this);
            if(ru.lastbahmut.client.replay.ReplayHistory.current(board)==null)history();
        }
        if(!board.rows().isEmpty() && fold(Fold.ARCHIVE,get("desk.label.briefing")))
            for(var s:board.rows())wrap(s,SOFT);
    }

    private void history() {
        int count=FrontHistory.size();
        if(count==0)return;
        key(get("desk.label.front_this_session"));
        long now=net.minecraft.Util.getMillis();
        if(nextFrame>0 && now>=nextFrame){
            frame=Math.min(count-1,frame+1);
            nextFrame=frame<count-1?now+1400:0;
        }
        frame=Math.clamp(frame,0,count-1);
        var snapshot=FrontHistory.at(frame);
        line(Board.time(snapshot.tick()),(frame+1)+" / "+count,GOLD);
        int sectors=Math.max(1,board.length()/Grid.depth(board.length()));
        int width=Math.max(1,w/sectors);
        for(var point:snapshot.points()) {
            if(point.magnet())continue;
            int column=Grid.sector(point.z(),board.length());
            int row=Grid.lane(point.x(),board.width());
            int left=x+column*width,top=y+row*13;
            box(g,left,top,width-2,12,point.color());
            mid(g,point.color()==Board.Mark.ALLY?"+":point.color()==0xffed7159?"×":"–",left+width/2,top+2,INK);
            if(snapshot.changes().contains(point))frame(g,left,top,width-2,12,GOLD);
        }
        y+=43;
        tile(0,3,"‹",frame==0?LOCKED:DEFAULT,()->{frame--;nextFrame=0;});
        tile(1,3,nextFrame==0?get("desk.label.play"):get("desk.label.pause"),count>1?ACTIVE:LOCKED,()->{
            if(nextFrame!=0)nextFrame=0;
            else {if(frame==count-1)frame=0;nextFrame=now+1400;}
        });
        tile(2,3,"›",frame==count-1?LOCKED:DEFAULT,()->{frame++;nextFrame=0;});
        label(get("desk.label.allies_enemy_neutral"),SOFT);
        for(var point:snapshot.changes()){
            String place=point.magnet()?get("desk.label.lodestone"):get("desk.label.sector")+(Grid.sector(point.z(),board.length())+1);
            tile(0,1,place+" · "+point.x()+" / "+point.z(),DEFAULT,()->focus(point.x(),point.z()));
        }
    }
}
