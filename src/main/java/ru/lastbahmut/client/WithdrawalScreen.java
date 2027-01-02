package ru.lastbahmut.client;

import com.google.gson.Gson;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;
import ru.lastbahmut.api.Board;
import ru.lastbahmut.economy.Depot.Item;
import ru.lastbahmut.client.planning.SupplyForecast;
import ru.lastbahmut.client.uniform.FieldIcon;
import ru.lastbahmut.economy.SupplyView;
import ru.lastbahmut.maps.routing.Routing;
import static ru.lastbahmut.client.planning.PlanText.*;
import ru.lastbahmut.evacuation.Withdrawal.Bay;
import ru.lastbahmut.evacuation.Withdrawal.Draft;
import ru.lastbahmut.evacuation.Withdrawal.Panel;
import ru.lastbahmut.evacuation.Withdrawal.Preview;
import static ru.lastbahmut.client.FrontClient.board;
import static ru.lastbahmut.client.Ink.*;

/** Planning and live control use the same permission-checked server orders as /lb withdraw. */
final class WithdrawalScreen extends Screen {
    private static final Gson JSON=new Gson();
    private static final int W=704,H=382;
    private static final List<Integer> TIMES=List.of(10,30,60,90,120,180,240,300,450,600,900,1200,1800);
    private final OperationsScreen parent;
    private final String campaign=board.campaignId();
    private final int member=board.field().number();
    private final DeskFocus controls=new DeskFocus();
    private static final WithdrawalMemory memory=new WithdrawalMemory();
    private record Decision(String command,String prompt,String action,long revision,long started,long expires) {}
    private Decision decision;
    private SupplyView stock;
    private String supply="",tip="",lastCommand="";
    private long retryAt;
    private boolean focusCancel;
    private long rendered=-1;
    private List<Long> roster=List.of();
    private Draft requested;
    private long previousPreview,requestUntil;
    private Preview review;
    private Panel state;
    private String previous="",notice="";
    private long noticeUntil,selection;
    private Item selectedItem;
    private String wagonFocus="";
    private int from,to=1,count=1,seconds=180,priority,limit=20,mx,my,markX=-1,markZ=-1;
    private long guard;
    private boolean heavy,ford;
    private float scale,ox,oy;
    private GuiGraphics g;

    WithdrawalScreen(OperationsScreen parent){
        super(Component.translatable("lastbahmut.03.plan.retreat"));
        this.parent=parent;
    }
    void cancelInput() {
        if(review!=null)decline();
        else dismiss();
    }
    void feedback(String msg){
        if(requested!=null) {
            update();
            if(review!=null)return;
            requested=null;
        }
        notice=msg;
        noticeUntil=System.currentTimeMillis()+4700;
    }
    @Override public boolean isPauseScreen(){return false;}
    @Override public void onClose(){
        if(review!=null){decline();return;}
        if(decision!=null){dismiss();return;}
        if(state!=null && state.canCommand() && !state.active() && bay(to)!=null)
            memory.remember(campaign,member,draft());
        minecraft.setScreen(parent);
    }

    @Override public void renderBackground(GuiGraphics g,int mx,int my,float delta) {}
    @Override protected void init(){
        controls.reset();
        focusCancel=review!=null || decision!=null;
        scale=(float)Math.min(width/(W+6.),height/(H+6.));
        ox=(width-W*scale)*.5f;
        oy=(height-H*scale)*.5f;
    }
    private void update(){
        if(board==null || board.withdrawal()==null || board.withdrawal().isEmpty())return;
        if(!supply.equals(board.logistics())) {
            supply=board.logistics()==null?"":board.logistics();
            stock=supply.isEmpty()?null:JSON.fromJson(supply,SupplyView.class);
        }
        if(!board.withdrawal().equals(previous)){
            var fresh=JSON.fromJson(board.withdrawal(),Panel.class);
            boolean initial=state==null;
            boolean newOrder=fresh.active() && (initial || !state.active() || state.started()!=fresh.started());
            if(initial && !fresh.active() && !fresh.sites().isEmpty()) {
                var p=minecraft.player;
                int nearby=fresh.sites().stream().filter(s->p.distanceToSqr(s.x()+.5,p.getY(),s.z()+.5)<=24*24)
                        .min(java.util.Comparator.comparingDouble(s->p.distanceToSqr(s.x()+.5,p.getY(),s.z()+.5)))
                        .map(Bay::id).orElse(-1);
                var old=fresh.canCommand()?memory.recall(campaign,member,nearby):null;
                if(old==null)old=fresh.drafts().stream().filter(d->nearby<0 || d.from()==nearby).findFirst().orElse(null);
                if(old!=null)restore(old,fresh);
                else {
                    from=nearby>=0?nearby:fresh.sites().getFirst().id();
                    to=fresh.sites().stream().filter(s->s.destinationIssue(from).isEmpty()).map(Bay::id).findFirst().orElse(-1);
                }
            }
            if(newOrder){
                selection=0;
                from=fresh.from();
                to=fresh.to();
                ford=fresh.ford();
                heavy=fresh.heavy();
                count=fresh.count();
                limit=fresh.limit();
                seconds=fresh.seconds();
            }
            if(newOrder || fresh.active() && fresh.preferred()!=state.preferred())
                priority=fresh.preferred()==null?0:fresh.preferred().ordinal()+1;
            state=fresh;
            previous=board.withdrawal();
            if(!fresh.canCommand() || newOrder || review!=null && !review.equals(fresh.preview()))dismiss();
            if(requested!=null && fresh.preview()!=null && fresh.preview().id()!=previousPreview
                    && requested.equals(fresh.preview().draft())) {
                review=fresh.preview();
                requested=null;
                controls.reset();
                focusCancel=true;
                noticeUntil=0;
                decision=null;
            }
        }
    }
    private void dismiss() {
        requested=null;
        review=null;
        decision=null;
        focusCancel=false;
        controls.reset();
    }
    private void decline() {
        var old=review;
        dismiss();
        if(old!=null && board!=null && campaign.equals(board.campaignId())
                && member==board.field().number() && board.ticks()<old.expires()
                && state.canCommand() && minecraft.getConnection()!=null)
            parent.send("withdraw "+old.dismiss());
    }
    @Override public void removed() {
        if(review!=null)decline();
        super.removed();
    }
    private Bay bay(int id) {
        return state.sites().stream().filter(s->s.id()==id).findFirst().orElse(null);
    }
    private void restore(Draft d,Panel panel) {
        from=d.from();to=d.to();seconds=d.seconds();count=d.count();ford=d.ford();
        limit=d.limit();heavy=d.heavy();guard=d.cover();
        priority=d.preferred()==null?0:d.preferred().ordinal()+1;
        boolean warehouse=panel.sites().stream().anyMatch(s->s.id()==to && s.x()==d.x() && s.z()==d.z());
        markX=warehouse?-1:d.x();markZ=warehouse?-1:d.z();
    }
    private Draft draft() {
        var dst=bay(to);
        return new Draft(from,to,seconds,count,ford,limit,item(),guard,
                markX>=0?markX:dst==null?-1:dst.x(),markX>=0?markZ:dst==null?-1:dst.z(),heavy);
    }
    private void preview(Draft draft) {
        if(send("base "+draft.options())) {
            requested=draft;
            requestUntil=net.minecraft.Util.getMillis()+12000;
            previousPreview=state.preview()==null?0:state.preview().id();
        }
    }
    private String route(){return ford?"ford":"bridge";}
    private Item item(){return priority==0?null:Item.values()[priority-1];}
    private String goods(){return priority==0?"auto":item().name().toLowerCase(Locale.ROOT);}
    private boolean canOrder() {
        return state!=null && state.canCommand() && !board.paused() && !board.field().casualty();
    }
    private boolean send(String command){
        long now=net.minecraft.Util.getMillis();
        if(!canOrder() || command.equals(lastCommand) && now<retryAt)return false;
        retryAt=now+500;
        lastCommand=command;
        decision=null;
        parent.send("withdraw "+command);
        return true;
    }
    private void confirm(String command,String prompt,String action){
        if(!canOrder())return;
        controls.reset();
        focusCancel=true;
        decision=new Decision(command,prompt,action,board.revision(),state.started(),net.minecraft.Util.getMillis()+12000);
    }
    private void dialog() {
        var request=decision;
        controls.invalidate();
        box(g,0,0,W,H,0xb0080f0b);
        brass(g,147,138,410,106);
        FieldIcon.DANGER.draw(g,165,155);
        bold(g,tr("check"),185,157,GOLD);
        text(g,fit(request.prompt(),375),165,180,PAPER);
        button(tr("cancel_key"),165,207,150,PAPER,this::onClose);
        button(request.action(),331,207,208,RED,()->send(request.command()));
    }
    private void button(String value,int x,int y,int w,int color,Runnable click){
        if(!canOrder() || requested!=null)click=null;
        control(value,x,y,w,color,click);
    }
    private void control(String value,int x,int y,int w,int color,Runnable click){
        boolean hot=hit(mx,my,x,y,w,19);
        boolean over=click!=null && hot;
        panel(g,x,y,w,19,over?HOVER:click==null?INK:SURFACE,over?color:LINE);
        mid(g,fit(value,w-8),x+w/2,y+6,click==null?EDGE:over?PAPER:color);
        if(hot && len(value)>w-8)tip=value;
        String context=review!=null?"review/"+review.id():decision!=null?"decision/"+decision.command():
                state!=null && state.active()?"convoy/"+state.started()+wagonFocus:"plan";
        controls.add(context+"/"+value,x,y,w,19,click);
    }
    private void outline() {
        if(focusCancel) {
            controls.key(DeskFocus.Key.TAB,false,true,n->{});
            focusCancel=false;
        }
        SupplyInput.outline(g,controls);
    }
    private void row(int i,String title,String value,boolean enable,java.util.function.IntConsumer swap){
        int y=59+i*25;
        text(g,fit(title,100),21,y+6,SOFT);
        button("‹",123,y,19,GOLD,enable?()->swap.accept(-1):null);
        mid(g,fit(value,158),226,y+6,enable?PAPER:SOFT);
        button("›",310,y,19,GOLD,enable?()->swap.accept(1):null);
    }
    private static String label(Bay s){
        return "№"+s.id()+" · "+s.x()+" "+s.z()+" · "+(s.open()?s.used()+"/"+s.slots():s.evacuated()?tr("evacuated"):tr("locked"));
    }
    private void form(){
        var ids=state.sites().stream().map(Bay::id).toList();
        boolean edit=!state.active();
        Bay src=bay(from),dst=bay(to);
        int slots=heavy?40:20;
        row(0,tr("from"),src==null?tr("missing_depot",from):label(src),edit,d->from=WithdrawalMemory.cycle(ids,from,d));
        String issue=dst==null?tr("no_depot"):dst.id()==from?tr("same"):dst.destinationIssue(from);
        row(1,tr("to"),issue.isEmpty()?label(dst):"№"+to+" · "+issue,true,d->to=WithdrawalMemory.cycle(ids,to,d));
        row(2,tr("deadline"),tr("seconds",edit?seconds:state.seconds()),edit,d->seconds=WithdrawalMemory.cycle(TIMES,seconds,d));
        row(3,tr("transport"),count==0?tr("foot"):count+" × "+(heavy?tr("heavy"):tr("horse")),edit,d->{
            int i=Math.floorMod((count==0?6:count-1+(heavy?3:0))+d,7);
            count=i==6?0:i%3+1;
            heavy=i>=3 && i<6;
            limit=heavy?40:20;
        });
        row(4,tr("trip_slots"),count==0?"—":limit+" / "+slots,edit && count>0,d->limit=1+Math.floorMod(limit-1+d*(hasShiftDown()?5:1),slots));
        row(5,tr("route_first"),ford?tr("west_ford"):tr("crossing"),true,d->ford=!ford);
        boolean pending=!state.queued().isEmpty();
        row(6,tr("after_patients"),priority==0?tr("by_priority"):name(item()),edit || pending,d->{
            do priority=Math.floorMod(priority+d,Item.values().length+1);
            while(!edit && priority>0 && !state.queued().contains(item()));
        });
        var guards=new ArrayList<>(List.of(0L));
        for(var id:board.squads()) {
            var detail=board.field().commands().get(id);
            if(detail!=null && !detail.demobilizing())guards.add(id);
        }
        String cover=state.guards().isEmpty()?tr("absent"):tr("squads",state.guards());
        String choice=guard==0?tr("garrison"):guards.contains(guard)?tr("squad",guard):tr("no_squad",guard);
        row(7,tr("cover"),edit?choice:cover,edit && (guard!=0 || guards.size()>1),d->guard=WithdrawalMemory.cycle(guards,guard,d));
        var draft=draft();
        row(8,tr("rally"),edit?tr(markX>=0?"marker":"depot",draft.x(),draft.z()):state.x()+" "+state.z(),
                edit && (markX>=0 || parent.map.tx>=0),d->{
                    if(markX>=0)markX=markZ=-1;
                    else {markX=parent.map.tx;markZ=parent.map.tz;}
                });
        boolean available=issue.isEmpty();
        if(edit){
            boolean ready=available && src!=null && (src.open() || src.evacuated()) && guards.contains(guard);
            var saved=state.drafts().stream().filter(d->d.from()==from).findFirst().orElse(null);
            button(tr("evacuate"),21,298,148,SEA,ready && count>0?()->send("move "+draft.options()):null);
            button(tr("withdraw_estimate"),174,298,155,GOLD,ready && src.open() && requested==null?()->preview(draft):null);
            if(src!=null && src.evacuated())
                button(tr("reopen",from),21,323,148,GOLD,()->send("reopen "+from));
            else button(saved==null?tr("save_draft"):tr("update_draft"),21,323,148,GOLD,
                    ready && !draft.equals(saved)?()->send("draft "+draft.options()):null);
            button(tr("load_draft",from),174,323,155,SEA,saved!=null && !draft.equals(saved)?()->restore(saved,state):null);
        } else {
            button(tr("change_path"),21,298,160,SEA,available?()->send("route "+route()+" "+to):null);
            button(tr("change_priority"),186,298,143,GOLD,pending && item()!=state.preferred()
                    && (priority==0 || state.queued().contains(item()))?()->send("priority "+goods()):null);
            button(tr("rush"),21,323,148,RED,canOrder()?()->confirm("rush",tr("rush_prompt"),tr("rush")):null);
            button(tr("cancel_load"),174,323,155,GOLD,canOrder()?()->confirm("cancel",tr("stop_prompt"),tr("cancel_load")):null);
        }
    }
    private void report(){
        int y=61;
        var report=state.seconds()<=0 && !state.active()?List.of(tr("convoyNone")):state.report();
        for(var line:report){
            if(hit(mx,my,359,y-1,322,12))tip=line;
            text(g,fit(line,322),359,y,y==61?GOLD:PAPER);
            y+=12;
        }
        if(!state.active()){
            if(state.seconds()>0)text(g,fit(tr("convoyCheck"),322),359,y,SEA);
            preview(Math.max(y+14,137));
            return;
        }
        y=137;
        for(var c:state.wagons()){
            if(c.relief())continue;
            boolean blocked=c.routeStatus()==Routing.Status.NO_PATH;
            boolean routing=c.routeStatus()==Routing.Status.CALCULATING;
            boolean alert=c.broken() || blocked;
            panel(g,357,y,328,66,INK,alert?RED:LINE);
            (alert?FieldIcon.BLOCKED:FieldIcon.WAGON).draw(g,363,y+5);
            String name=Component.translatable(c.labelKey(),c.labelArgs().toArray()).getString();
            String eta=blocked || c.seconds()<0?tr("stopped"):c.staging() || routing?"…":tr("seconds",c.seconds());
            text(g,fit(name,289-len(eta)),380,y+7,alert?RED:PAPER);
            end(g,eta,677,y+7,GOLD);
            if(hit(mx,my,357,y,328,18))tip=c.crewIds().isEmpty()?name:
                    name+" · "+tr("convoyCrew",c.tripId(),c.driverId(),c.crewIds().size());
            var transfer=state.transfers().stream().filter(t->t.wagon()==c.id()).findFirst().orElse(null);
            wagonFocus="/"+c.id()+(transfer==null?"":"/"+transfer.incident()+"/"+transfer.receiver());
            String cargo=tr("convoyLoad",c.passengers(),c.boxes(),c.boxes()+2*c.passengers(),state.limit(),c.reserved());
            if(transfer!=null && transfer.ordered())
                cargo=tr("haul",transfer.receiver(),transfer.boxes(),transfer.seconds(),
                        transfer.choices().isEmpty()?transfer.first():name(transfer.choices().getFirst()));
            if(hit(mx,my,365,y+20,312,13))tip=c.manifest().isBlank()?cargo:c.manifest();
            if(transfer==null || transfer.ordered())text(g,fit(cargo,312),365,y+22,transfer==null?SOFT:GOLD);
            if(c.broken()){
                boolean command=canOrder();
                var store=bay(state.to());
                int reserve=board.field().workshop().reserve();
                boolean travelling=state.wagons().stream().anyMatch(w->w.relief() && w.id()==100+c.id());
                String issue=travelling?tr("travelling"):store==null?tr("no_depot"):store.reliefIssue(reserve,true);
                String missing=issue.isEmpty()?store.reliefIssue(reserve,false):issue;
                String repair="repair "+c.id(),tow="tow "+c.id();
                boolean ordered=transfer!=null && transfer.ordered();
                button(missing.isEmpty()?tr("repair"):missing,365,y+38,82,SEA,!missing.isEmpty()?null:ordered?
                        ()->confirm(repair,tr("repair_prompt"),tr("repair")):()->send(repair));
                button(issue.isEmpty()?tr("tow"):issue,452,y+38,82,GOLD,!issue.isEmpty()?null:ordered?
                        ()->confirm(tow,tr("tow_prompt"),tr("tow")):()->send(tow));
                if(transfer==null || ordered || transfer.choices().isEmpty()) {
                    button(ordered?tr("wait",transfer.receiver()):tr("no_wagon"),539,y+38,136,SEA,null);
                } else {
                    int choices=transfer.choices().size();
                    boolean same=selection==transfer.incident() && selectedItem!=null;
                    int pick=same?transfer.choices().indexOf(selectedItem):0;
                    var first=transfer.choices().get(Math.max(0,pick));
                    String summary=tr("limit_boxes",transfer.boxes(),transfer.seconds());
                    text(g,fit(summary,117),365,y+22,GOLD);
                    String label=pick<0?tr("pick"):choices>1?tr("first",name(first)):name(first);
                    button(label,487,y+17,188,GOLD,command && (choices>1 || pick<0)?()->{
                        selection=transfer.incident();
                        selectedItem=transfer.choices().get((pick+1)%choices);
                    }:null);
                    button(tr("reload",transfer.receiver()),539,y+38,136,SEA,
                            command && pick>=0?()->send(transfer.command(first)):null);
                }
            } else {
                String route=blocked?tr("convoyRoute"):c.staging()?tr("convoyWaiting"):routing?tr("convoyPlot"):
                        (int)c.x()+" / "+(int)c.y()+" / "+(int)c.z()+" · "+tr(c.ford()?"ford_way":"road_way");
                text(g,fit(route,152),365,y+44,blocked?RED:SEA);
                if(hit(mx,my,365,y+38,152,19))tip=route;
                button(tr("send"),523,y+38,152,GOLD,canOrder() && c.loading()?()->send("send "+c.id()):null);
            }
            wagonFocus="";
            y+=69;
        }
        var dest=bay(state.to());
        if(dest!=null && dest.open() && y<=327) {
            int free=Math.max(0,dest.slots()-dest.used());
            int aboard=state.wagons().stream().mapToInt(w->w.boxes()).sum();
            text(g,fit(tr("convoySlot",dest.id(),free,aboard),320),359,y+5,aboard>free?RED:SEA);
        }
    }
    private void preview(int y) {
        var src=bay(from);
        var dst=bay(to);
        if(src==null || dst==null){text(g,tr("no_match"),359,y,RED);return;}
        FieldIcon.CARGO.draw(g,359,y);
        bold(g,tr("preview"),376,y+2,GOLD);
        var source=stock==null?null:stock.stores().stream().filter(s->s.id()==src.id()).findFirst().orElse(null);
        if(source!=null) {
            var load=SupplyForecast.load(source.available(),count,heavy,limit);
            text(g,tr("space",load.capacity(),load.stretchers()),359,y+22,PAPER);
            String cargo=load.minimumLeft()>0?tr("cargo_left",load.boxes(),load.minimumLeft()):
                    load.boxes()>0?tr("all_fit",load.boxes()):tr("crates",0);
            text(g,fit(cargo,320),359,y+37,load.minimumLeft()>0?GOLD:SOFT);
            text(g,tr("staff_limit",load.crewLimit(),stock.reserve()),359,y+52,load.crewLimit()>stock.reserve()?GOLD:SOFT);
        }
        if(dst.open())text(g,tr("free_space",dst.id(),Math.max(0,dst.slots()-dst.used())),359,y+67,SOFT);
        box(g,359,y+84,322,1,LINE);
        text(g,tr("first_aid"),359,y+94,PAPER);
        text(g,tr("then",item()==null?tr("by_priority"):name(item())),359,y+109,PAPER);
        text(g,tr("then_cover"),359,y+124,PAPER);
        text(g,tr("allow_time"),359,y+151,SOFT);
        text(g,tr("wards"),359,y+166,SOFT);
        String lock=src.id()==dst.id()?tr("same"):!dst.receiving().isEmpty()?dst.receiving():
                !dst.open() || !src.open() && !src.evacuated()?tr("no_match"):"";
        if(!lock.isEmpty())text(g,fit(lock,320),359,y+186,RED);
        else if(source!=null && dst.open()) {
            var load=SupplyForecast.load(source.available(),count,heavy,limit);
            int excess=Math.min(load.capacity(),load.boxes())-Math.max(0,dst.slots()-dst.used());
            if(excess>0)text(g,fit(tr("convoyOverflow",excess),320),359,y+186,GOLD);
        }
    }

    private void confirmation(Preview offer) {
        brass(g,0,0,W,H);
        bold(g,tr("close_base"),25,17,RED);
        end(g,tr("expires",Math.ceilDiv(offer.expires()-board.ticks(),20)),W-24,17,GOLD);
        panel(g,20,40,W-40,243,PANEL,LINE);
        int y=54;
        for(var line:offer.lines()) {
            text(g,fit(line,W-68),34,y,y==54?GOLD:PAPER);
            y+=17;
        }
        text(g,fit(tr("convoyWarning",offer.draft().from(),offer.draft().to()),650),27,290,RED);
        text(g,tr("recheck"),27,305,SOFT);
        button(tr("cancel_key"),40,325,244,PAPER,this::decline);
        button(tr("close_confirm",offer.draft().from()),372,325,292,RED,()->{
            if(review==offer && board.ticks()<offer.expires() && send(offer.confirm()))dismiss();
        });
        text(g,tr("review_keys"),26,360,SOFT);
    }

    @Override public void render(GuiGraphics graphics,int mouseX,int mouseY,float delta){
        if(board==null || !board.member() || !board.phase().equals("ACTIVE") || minecraft.player==null
                || !campaign.equals(board.campaignId()) || member!=board.field().number()
                || board.withdrawal()==null || board.withdrawal().isBlank()) {
            minecraft.setScreen(null);
            return;
        }
        update();
        tip="";
        if(requested!=null && net.minecraft.Util.getMillis()>=requestUntil) {
            requested=null;
            feedback(tr("convoyPending"));
        }
        if(review!=null && (board.ticks()>=review.expires() || !minecraft.isWindowActive() || !canOrder()))decline();
        if(decision!=null && (decision.revision()!=board.revision() || decision.started()!=state.started()
                || !canOrder() || decision.expires()<net.minecraft.Util.getMillis() || !minecraft.isWindowActive())) {
            dismiss();
            feedback(tr("stale"));
        }
        controls.invalidate();
        rendered=board.revision();
        roster=board.squads();
        this.g=graphics;
        mx=(int)((mouseX-ox)/scale);my=(int)((mouseY-oy)/scale);
        box(g,0,0,width,height,0xda061014);
        g.pose().pushPose();
        g.pose().translate(ox,oy,0);
        g.pose().scale(scale,scale,1);
        if(review!=null) {
            confirmation(review);
            outline();
            g.pose().popPose();
            return;
        }
        brass(g,0,0,W,H);
        panel(g,10,35,330,317,PANEL,LINE);
        panel(g,347,35,347,317,PANEL,LINE);
        FieldIcon.WAGON.draw(g,15,11);
        bold(g,tr("evacuation"),35,13,PAPER);
        text(g,Board.time(board.ticks()),192,13,SOFT);
        if(state!=null && !state.sites().isEmpty()){
            if(state.field()<0){
                var dest=bay(to);
                if(dest!=null)button(dest.ward().isEmpty()?tr("aid",dest.id()):tr("field",dest.id(),dest.ward()),
                        259,8,318,GOLD,dest.ward().isEmpty()?
                        ()->confirm("ward "+dest.id(),tr("beds",dest.id()),tr("confirm")):null);
            }else{
                button(state.preferField()?tr("field_first"):tr("hospital_first"),239,8,133,SEA,
                        canOrder()?()->send("ward "+(state.preferField()?"main":"field")):null);
                String caption=tr("field",state.field(),state.open()?tr("field_free",state.free(),state.bandages()):tr("locked"));
                text(g,fit(caption,202),381,13,state.open() && state.bandages()>0?PAPER:RED);
            }
        }
        control(tr("back_hq"),589,8,105,PAPER,this::onClose);
        text(g,tr("directive"),21,44,GOLD);
        text(g,tr("column"),359,44,GOLD);
        if(state!=null && state.sites().size()>=2){
            if(state.active())end(g,tr("departs",Board.time(state.left()*20)),679,44,state.left()<=30?RED:GOLD);
            form();report();
        }
        else text(g,tr("two"),22,67,SOFT);
        boolean show=System.currentTimeMillis()<noticeUntil;
        String hint=requested!=null?tr("calculating"):!tip.isEmpty()?tip:canOrder()?tr("withdraw_help"):tr("watch_only");
        text(g,fit(show?notice:hint,665),17,363,show?GOLD:SOFT);
        if(decision!=null)dialog();
        outline();
        g.pose().popPose();
    }
    private boolean current(){
        return SupplyInput.active(this) && board!=null && board.member() && board.phase().equals("ACTIVE")
                && rendered==board.revision() && campaign.equals(board.campaignId()) && member==board.field().number()
                && roster.equals(board.squads()) && previous.equals(board.withdrawal());
    }
    @Override public boolean mouseClicked(double x,double y,int button){
        if(!current())return false;
        boolean modal=decision!=null || review!=null;
        if(button==1 && modal){onClose();return true;}
        if(button!=0)return false;
        boolean clicked=controls.click((x-ox)/scale,(y-oy)/scale);
        if(!clicked && modal)controls.key(DeskFocus.Key.TAB,false,true,n->{});
        return clicked;
    }
    @Override public boolean keyPressed(int key,int scan,int mods) {
        if(key==GLFW.GLFW_KEY_ESCAPE){onClose();return true;}
        if(!current())return true;
        if(key==GLFW.GLFW_KEY_LEFT || key==GLFW.GLFW_KEY_RIGHT || key==GLFW.GLFW_KEY_UP || key==GLFW.GLFW_KEY_DOWN)
            return controls.key(DeskFocus.Key.TAB,key==GLFW.GLFW_KEY_LEFT || key==GLFW.GLFW_KEY_UP,true,n->{});
        return SupplyInput.key(this,controls,key,scan,mods,n->{}) || super.keyPressed(key,scan,mods);
    }
    @Override public boolean keyReleased(int key,int scan,int mods) {
        controls.release(SupplyInput.local(key));
        return super.keyReleased(key,scan,mods);
    }
}

/** In-session edits are local. Only the explicit save command creates a durable personal plan. */
final class WithdrawalMemory {
    private String campaign="";
    private int member;
    private Draft edit;
    void remember(String match,int player,Draft draft) {
        campaign=match;
        member=player;
        edit=draft;
    }
    Draft recall(String match,int player,int source) {
        return campaign.equals(match) && player==member && edit!=null &&
                (source<0 || edit.from()==source)?edit:null;
    }
    static <T> T cycle(List<T> ids,T value,int step) {
        int i=ids.indexOf(value);
        return ids.get(i<0?step>0?0:ids.size()-1:Math.floorMod(i+step,ids.size()));
    }
}
