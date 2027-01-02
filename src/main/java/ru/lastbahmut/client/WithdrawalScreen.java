package ru.lastbahmut.client;

import com.google.gson.Gson;
import ru.lastbahmut.client.planning.LedgerScreen;
import ru.lastbahmut.client.planning.SupplyForecast;
import ru.lastbahmut.client.uniform.FieldIcon;
import ru.lastbahmut.economy.SupplyView;
import static ru.lastbahmut.client.planning.PlanText.*;
import java.util.Locale;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import ru.lastbahmut.api.Board;
import ru.lastbahmut.economy.Depot.Item;
import ru.lastbahmut.evacuation.Withdrawal.Bay;
import ru.lastbahmut.evacuation.Withdrawal.Panel;
import static ru.lastbahmut.client.FrontClient.board;
import static ru.lastbahmut.client.Ink.*;

/** Planning and live control use the same permission-checked server orders as /lb withdraw. */
final class WithdrawalScreen extends LedgerScreen {
    private static final Gson JSON=new Gson();
    private static final int W=704,H=382;
    private static final int[] TIMES={30,60,90,120,180,240,300,450,600,900,1200,1800};
    private final OperationsScreen parent;
    private final String campaign=board==null?"":board.campaignId();
    private Panel state;
    private SupplyView stock;
    private String previous="",supply="",notice="",tip="";
    private long noticeUntil,selection;
    private record Decision(String command,String prompt,String action,long revision,long started,long expires) {}
    private Decision decision;
    private boolean stale;
    private long guard;
    @Override protected long version() {return board==null?-1:board.revision();}
    @Override protected boolean current() {
        return board!=null && board.member() && campaign.equals(board.campaignId()) && board.phase().equals("ACTIVE")
                && previous.equals(board.withdrawal()) && supply.equals(board.logistics());
    }
    private boolean canOrder() {
        return current() && !board.paused() && !board.field().casualty() && (board.leader()
                || minecraft.player!=null && minecraft.player.getGameProfile().getName().equals(board.field().deputy()));
    }
    private int selectedItem;
    private int from,to=1,count=1,timeout=4,priority,limit=20,mx,my;
    private boolean heavy,ford,mark;
    private float scale,ox,oy;
    private GuiGraphics g;

    WithdrawalScreen(OperationsScreen parent){
        super(Component.translatable("lastbahmut.03.plan.retreat"));
        this.parent=parent;
    }
    void cancelInput() { input.reset();input.release();decision=null; }
    void feedback(String msg){notice=msg;noticeUntil=System.currentTimeMillis()+4700;}
    @Override public boolean isPauseScreen(){return false;}
    @Override public void onClose(){
        if(decision!=null) {decision=null;input.reset();return;}
        minecraft.setScreen(parent);
    }
    @Override public void renderBackground(GuiGraphics g,int mx,int my,float delta) {}
    @Override protected void init(){
        cancelInput();
        scale=(float)Math.min(width/(W+6.),height/(H+6.));
        ox=(width-W*scale)*.5f;
        oy=(height-H*scale)*.5f;
    }
    private void update(){
        if(!supply.equals(board.logistics())) {
            supply=board.logistics()==null?"":board.logistics();
            stock=supply.isEmpty()?null:JSON.fromJson(supply,SupplyView.class);
        }
        if(board.withdrawal()==null || board.withdrawal().isEmpty()) {
            state=null;decision=null;previous="";
            return;
        }
        if(guard!=0 && !board.squads().contains(guard)) {
            guard=0;invalidate();
        }
        if(!board.withdrawal().equals(previous)){
            var fresh=JSON.fromJson(board.withdrawal(),Panel.class);
            boolean newOrder=fresh.active() && (state==null || !state.active() || state.started()!=fresh.started());
            if(state!=null && (state.active()!=fresh.active() || state.started()!=fresh.started())) {
                decision=null;
                input.reset();
            }
            if(newOrder){
                stale=false;
                selection=0;
                from=index(fresh,fresh.from());
                to=index(fresh,fresh.to());
                ford=fresh.ford();
                heavy=fresh.heavy();
                count=fresh.count();
                limit=fresh.limit();
                for(int i=0;i<TIMES.length;i++)if(TIMES[i]==fresh.seconds())timeout=i;
            } else if(state!=null && !state.sites().isEmpty()) {
                int source=state.sites().get(from).id(),target=state.sites().get(to).id();
                from=index(fresh,source);
                to=index(fresh,target);
                if(fresh.sites().isEmpty() || fresh.sites().get(from).id()!=source || fresh.sites().get(to).id()!=target)
                    invalidate();
            } else if(!fresh.sites().isEmpty())to=Math.min(1,fresh.sites().size()-1);
            if(newOrder || fresh.active() && fresh.preferred()!=state.preferred())
                priority=fresh.preferred()==null?0:fresh.preferred().ordinal()+1;
            state=fresh;
            previous=board.withdrawal();
        }
    }
    private void invalidate() {
        stale=true;
        decision=null;
        input.reset();
        feedback(tr("stale"));
    }
    private static int index(Panel panel,int id){
        for(int i=0;i<panel.sites().size();i++)if(panel.sites().get(i).id()==id)return i;
        return 0;
    }
    private String route(){return ford?"ford":"bridge";}
    private Item item(){return priority==0?null:Item.values()[priority-1];}
    private String goods(){return priority==0?"auto":item().name().toLowerCase(Locale.ROOT);}
    private void send(String command){
        decision=null;
        if(!canOrder() || !input.send(net.minecraft.Util.getMillis()))return;
        parent.send("withdraw "+command);
    }
    private void confirm(String command,String prompt,String action){
        if(!canOrder())return;
        input.reset();
        decision=new Decision(command,prompt,action,version(),state.started(),net.minecraft.Util.getMillis()+12000);
    }
    private void dialog() {
        var request=decision;
        input.begin(version());
        box(g,0,0,W,H,0xb0080f0b);
        brass(g,147,138,410,106);
        FieldIcon.DANGER.draw(g,165,155);
        bold(g,tr("check"),185,157,GOLD);
        text(g,fit(request.prompt(),375),165,180,PAPER);
        button(tr("cancel_key"),165,207,150,PAPER,this::onClose);
        button(request.action(),331,207,208,RED,()->send(request.command()));
    }
    private void button(String value,int x,int y,int w,int color,Runnable click){
        boolean hot=hit(mx,my,x,y,w,19) || input.focused(x,y);
        if(hot && len(value)>w-8)tip=value;
        boolean over=click!=null && hot;
        panel(g,x,y,w,19,over?HOVER:click==null?INK:SURFACE,over?color:LINE);
        mid(g,fit(value,w-8),x+w/2,y+6,click==null?EDGE:over?PAPER:color);
        input.add(x,y,w,19,click);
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
        int n=state.sites().size();
        from=Math.floorMod(from,n);
        to=Math.floorMod(to,n);
        boolean edit=!state.active();
        Bay src=state.sites().get(from),dst=state.sites().get(to);
        int slots=heavy?40:20;
        row(0,tr("from"),label(src),edit,d->{from=Math.floorMod(from+d,n);stale=false;});
        row(1,tr("to"),label(dst),true,d->{to=Math.floorMod(to+d,n);stale=false;});
        row(2,tr("deadline"),tr("seconds",edit?TIMES[timeout]:state.seconds()),edit,d->timeout=Math.floorMod(timeout+d,TIMES.length));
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
        long squad=guard;
        String cover=state.guards().isEmpty()?tr("absent"):tr("squads",state.guards());
        row(7,tr("cover"),edit?(guard==0?tr("garrison"):tr("squad",squad)):cover,edit,
                d->{
                    int next=Math.floorMod(board.squads().indexOf(guard)+1+d,board.squads().size()+1);
                    guard=next==0?0:board.squads().get(next-1);
                    stale=false;
                });
        boolean use=mark && parent.map.tx>=0;
        int rx=use?parent.map.tx:dst.x(),rz=use?parent.map.tz:dst.z();
        row(8,tr("rally"),edit?tr(use?"marker":"depot",rx,rz):state.x()+" "+state.z(),
                edit && parent.map.tx>=0,d->mark=!mark);
        if(edit){
            String opts=" "+src.id()+" "+dst.id()+" "+TIMES[timeout]+" "+count+" "+route()+" "+limit+" "+goods()
                    +" "+squad+" "+rx+" "+rz+" "+(heavy?"heavy":"wagon");
            boolean ready=canOrder() && !stale && src.id()!=dst.id() && dst.open() && (src.open() || src.evacuated());
            button(tr("evacuate"),21,298,148,SEA,ready && count>0?()->send("move"+opts):null);
            button(tr("abandon"),174,298,155,RED,ready?()->confirm("base"+opts,tr("abandon_prompt"),tr("abandon")):null);
            button(tr("reopen",src.id()),21,323,308,GOLD,src.evacuated() && canOrder()?()->send("reopen "+src.id()):null);
        } else {
            button(tr("change_path"),21,298,160,SEA,canOrder() && !stale && dst.open() && src.id()!=dst.id()?()->send("route "+route()+" "+dst.id()):null);
            button(tr("change_priority"),186,298,143,GOLD,canOrder() && pending && item()!=state.preferred()
                    && (priority==0 || state.queued().contains(item()))?()->send("priority "+goods()):null);
            button(tr("rush"),21,323,148,RED,canOrder()?()->confirm("rush",tr("rush_prompt"),tr("rush")):null);
            button(tr("cancel_load"),174,323,155,GOLD,canOrder()?()->confirm("cancel",tr("stop_prompt"),tr("cancel_load")):null);
        }
    }
    private void report(){
        int y=61;
        for(var line:state.report()){
            if(hit(mx,my,359,y-1,322,12))tip=line;
            text(g,fit(line,322),359,y,y==61?GOLD:PAPER);
            y+=12;
        }
        if(!state.active()){
            preview(Math.max(y+8,137));
            return;
        }
        y=137;
        for(var c:state.wagons()){
            if(c.relief())continue;
            panel(g,357,y,328,66,INK,c.broken()?RED:LINE);
            icon(g,"wagon",369,y+11,c.broken()?RED:SEA);
            String name=tr("wagon_name",c.id(),c.phase(),c.boxes()+2*c.passengers());
            text(g,fit(name,226),380,y+7,PAPER);
            end(g,c.seconds()<0?tr("stopped"):tr("seconds",c.seconds()),677,y+7,GOLD);
            var transfer=state.transfers().stream().filter(t->t.wagon()==c.id()).findFirst().orElse(null);
            String cargo=c.manifest().isBlank()?tr("pending",c.reserved()):c.manifest();
            if(transfer!=null && transfer.ordered())
                cargo=tr("haul",transfer.receiver(),transfer.boxes(),transfer.seconds(),transfer.first());
            if(hit(mx,my,365,y+20,312,13))tip=cargo;
            if(transfer==null || transfer.ordered())text(g,fit(cargo,312),365,y+22,transfer==null?SOFT:GOLD);
            if(c.broken()){
                boolean command=canOrder();
                boolean canHelp=command && state.wagons().stream().noneMatch(w->w.relief() && w.id()==100+c.id());
                String repair="repair "+c.id(),tow="tow "+c.id();
                boolean ordered=transfer!=null && transfer.ordered();
                button(tr("repair"),365,y+38,82,SEA,!canHelp?null:ordered?
                        ()->confirm(repair,tr("repair_prompt"),tr("repair")):()->send(repair));
                button(tr("tow"),452,y+38,82,GOLD,!canHelp?null:ordered?
                        ()->confirm(tow,tr("tow_prompt"),tr("tow")):()->send(tow));
                if(transfer==null || ordered || transfer.choices().isEmpty()) {
                    button(ordered?tr("wait",transfer.receiver()):tr("no_wagon"),539,y+38,136,SEA,null);
                } else {
                    int choices=transfer.choices().size();
                    int pick=selection==transfer.incident()?selectedItem%choices:0;
                    var first=transfer.choices().get(pick);
                    String summary=tr("limit_boxes",transfer.boxes(),transfer.seconds());
                    text(g,fit(summary,117),365,y+22,GOLD);
                    String label=choices>1?tr("first",name(first)):transfer.first();
                    button(label,487,y+17,188,GOLD,command && choices>1?()->{
                        selection=transfer.incident();
                        selectedItem=(pick+1)%choices;
                    }:null);
                    button(tr("reload",transfer.receiver()),539,y+38,136,SEA,
                            command?()->send(transfer.command(first)):null);
                }
            } else {
                text(g,(int)c.x()+" "+(int)c.z()+" · "+(c.ford()?tr("ford_way"):tr("road_way")),365,y+44,SEA);
                button(tr("send"),523,y+38,152,GOLD,canOrder() && c.loading()?()->send("send "+c.id()):null);
            }
            y+=69;
        }
    }
    private void preview(int y) {
        var src=state.sites().get(from);
        var dst=state.sites().get(to);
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
        String lock=stale?tr("stale"):src.id()==dst.id()?tr("same"):
                !dst.open() || !src.open() && !src.evacuated()?tr("no_match"):"";
        if(!lock.isEmpty())text(g,lock,359,y+186,RED);
    }

    @Override public void render(GuiGraphics graphics,int mouseX,int mouseY,float delta){
        if(board==null || !campaign.equals(board.campaignId()) || !board.member() || !board.phase().equals("ACTIVE")){minecraft.setScreen(null);return;}
        update();
        input.begin(version());
        tip="";
        if(decision!=null && (state==null || decision.revision()!=version() || decision.started()!=state.started()
                || !canOrder() || decision.expires()<net.minecraft.Util.getMillis())) {
            decision=null;
            input.reset();
            feedback(tr("stale"));
        }
        this.g=graphics;
        mx=(int)((mouseX-ox)/scale);my=(int)((mouseY-oy)/scale);
        box(g,0,0,width,height,0xda061014);
        g.pose().pushPose();
        g.pose().translate(ox,oy,0);
        g.pose().scale(scale,scale,1);
        brass(g,0,0,W,H);
        panel(g,10,35,330,317,PANEL,LINE);
        panel(g,347,35,347,317,PANEL,LINE);
        FieldIcon.WAGON.draw(g,15,11);
        bold(g,tr("evacuation"),35,13,PAPER);
        text(g,Board.time(board.ticks()),192,13,SOFT);
        if(state!=null && !state.sites().isEmpty()){
            if(state.field()<0){
                var dest=state.sites().get(Math.floorMod(to,state.sites().size()));
                button(tr("aid",dest.id()),259,8,318,GOLD,
                        canOrder() && dest.id()>0 && dest.open() && dest.slots()>=8 ?
                        ()->confirm("ward "+dest.id(),tr("beds",dest.id()),tr("confirm")):null);
            }else{
                button(state.preferField()?tr("field_first"):tr("hospital_first"),239,8,133,SEA,
                        canOrder()?()->send("ward "+(state.preferField()?"main":"field")):null);
                String caption=tr("field",state.field(),state.open()?tr("field_free",state.free(),state.bandages()):tr("locked"));
                text(g,fit(caption,202),381,13,state.open() && state.bandages()>0?PAPER:RED);
            }
        }
        button(tr("back_hq"),589,8,105,PAPER,this::onClose);
        text(g,tr("directive"),21,44,GOLD);
        text(g,tr("column"),359,44,GOLD);
        if(state!=null && state.sites().size()>=2){
            if(state.active())end(g,tr("departs",Board.time(state.left()*20)),679,44,state.left()<=30?RED:GOLD);
            form();report();
        }
        else text(g,tr("two"),22,67,SOFT);
        boolean show=System.currentTimeMillis()<noticeUntil;
        String hint=!tip.isEmpty()?tip:canOrder()?tr("withdraw_help"):tr("watch_only");
        text(g,fit(show?notice:hint,665),17,363,show?GOLD:SOFT);
        if(decision!=null)dialog();
        focusRing(g);
        g.pose().popPose();
    }
    @Override public boolean mouseClicked(double x,double y,int button){
        if(button==1 && decision!=null){onClose();return true;}
        return click((x-ox)/scale,(y-oy)/scale,button);
    }
}
