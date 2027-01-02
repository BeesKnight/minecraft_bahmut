package ru.lastbahmut.client;

import com.google.gson.Gson;
import java.util.HashMap;
import net.minecraft.Util;
import org.lwjgl.glfw.GLFW;
import ru.lastbahmut.client.planning.SupplyForecast;
import ru.lastbahmut.client.uniform.FieldIcon;
import java.util.Locale;
import static ru.lastbahmut.client.planning.PlanText.*;
import java.util.List;
import java.util.Map;
import java.util.function.IntConsumer;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import ru.lastbahmut.api.Board;
import ru.lastbahmut.economy.Depot.Item;
import ru.lastbahmut.economy.Depot.Shift;
import ru.lastbahmut.economy.Freight.TripView;
import ru.lastbahmut.maps.routing.Routing;
import ru.lastbahmut.client.ui.Texts;
import ru.lastbahmut.economy.Depot.Recipe;
import ru.lastbahmut.economy.Logistics;
import ru.lastbahmut.economy.ProductionPlan;
import ru.lastbahmut.client.planning.PlanText;
import ru.lastbahmut.economy.SupplyView;
import ru.lastbahmut.economy.SupplyView.Balance;
import ru.lastbahmut.logistics.Transport;
import ru.lastbahmut.network.Link;

import static ru.lastbahmut.client.Ink.*;
import static ru.lastbahmut.client.FrontClient.board;

/** A single desk for the warehouse, route editor, wagon control and industrial orders. */
final class LogisticsScreen extends Screen {
    private static final Gson JSON=new Gson();
    private static final int W=692,H=384;
    static final int MATERIALS=5;
    private static final String[] TABS={"depots","requests","convoys","production","headquarters","materials"};
    private static final String[] MODES={"threshold","once","schedule","lead"};
    private static final String[] PATHS={"fast","bridge","ford"};
    private static final Item[] ITEMS=Item.values();
    private static final Recipe[] RECIPES=Recipe.values();
    private static final Transport[] VEHICLES={null,Transport.PORTER,Transport.PACK_ANIMAL,Transport.HANDCART,
        Transport.WAGON,Transport.HEAVY_WAGON,Transport.SLED};
    private final Screen parent;
    private final String campaign=board==null?"":board.campaignId();
    private String candidate;
    private boolean removedCandidate,showAll,newDepot;
    private final DeskFocus controls=new DeskFocus();
    private final Map<Integer,String> tips=new HashMap<>();
    private long revision;
    private GuiGraphics g;
    private String snapshot="",toast="",tip="";
    private SupplyView view;
    private float scale;
    private int mx,my,left,top,tab,scroll,maxScroll;
    private int store,target=1,source=-1,mode,priority=3,vehicle,guards=-1,path,capacity=2;
    private int quantity=128,minimum=64,step=16,shipment,workers,batches,jobPriority=3,recipient,order=-1,interval=60;
    private long trip=-1,until;
    private long pending,retryAt;
    private Item item=Item.ARROWS,back;
    private Recipe recipe,initialRecipe;

    LogisticsScreen(Screen parent) {
        super(Component.translatable("lastbahmut.03.plan.supply"));
        this.parent=parent;
    }
    LogisticsScreen(Screen parent,int page) {
        this(parent);
        tab=Math.clamp(page,0,TABS.length-1);
    }
    LogisticsScreen(Screen parent,Recipe initial) {
        this(parent,3);
        initialRecipe=initial;
    }
    void cancelInput() { controls.reset(); }
    void feedback(String response) { toast=response; until=Util.getMillis()+4500; pending=0; }
    private boolean available() {
        return board!=null && board.member() && campaign.equals(board.campaignId()) && board.phase().equals("ACTIVE")
                && board.logistics()!=null && !board.logistics().isBlank();
    }
    private boolean current() {
        return available() && revision==board.revision() && snapshot.equals(board.logistics());
    }
    private void send(String line) {
        long now=Util.getMillis();
        if(!SupplyInput.active(this) || !current() || board.paused() || board.field().casualty()
                || now<pending || now<retryAt)return;
        retryAt=now+500;
        pending=now+1500;
        Link.command(revision,line);
    }
    private static String site(String id) { return tr("site."+id.toLowerCase(Locale.ROOT)); }
    @Override public boolean isPauseScreen() { return false; }
    @Override public void onClose() { minecraft.setScreen(parent); }
    @Override public void renderBackground(GuiGraphics g,int mx,int my,float delta) {}
    @Override protected void init() {
        cancelInput();
        double unit=minecraft.getWindow().getGuiScale();
        scale=(float)Math.min(Math.max(1,Math.floor(Math.min(width*unit/W,height*unit/H)))/unit,
                Math.min(width/(double)W,height/(double)H));
        left=Math.round((width/scale-W)*.5f);
        top=Math.round((height/scale-H)*.5f);
    }

    private String context(int y) {
        if(y<64)return "header";
        return tab+"/"+switch(tab) {
            case 0 -> Integer.toString(store);
            case 1 -> Integer.toString(order);
            case 2 -> Long.toString(trip);
            case 3 -> recipe.name();
            case 4 -> y==186?"quartermaster/"+candidate:"rear";
            default -> "materials";
        };
    }
    private void tooltip(int x,int y,String line,boolean hovered) {
        tips.put(y*W+x,line);
        if(hovered)tip=line;
    }
    private void button(int x,int y,int w,String label,boolean primary,Runnable action) {
        controls.add(context(y)+"/"+label,x,y,w,19,action);
        boolean hot=hit(mx,my,x,y,w,19);
        panel(g,x,y,w,19,action==null?INK:hot?HOVER:primary?0xff40583b:SURFACE,
                action==null?LINE:hot?GOLD:primary?SEA:EDGE);
        mid(g,fit(label,w-8),x+w/2,y+6,action==null?SOFT:primary?SEA:PAPER);
        if(len(label)>w-8)tooltip(x,y,label,hot);
    }
    private void number(int x,int y,int w,String label,String value,IntConsumer change) {
        text(g,label,x,y,SOFT);
        button(x,y+12,21,"−",false,()->change.accept(-1));
        panel(g,x+21,y+12,w-42,19,DEEP,LINE);
        mid(g,fit(value,w-48),x+w/2,y+18,PAPER);
        String detail=label+" · "+value;
        tooltip(x,y+12,detail,hit(mx,my,x+21,y+12,w-42,19));
        tooltip(x+w-21,y+12,detail,false);
        button(x+w-21,y+12,21,"+",false,()->change.accept(1));
    }
    private void left(String title,int size) {
        text(g,title,24,76,GOLD);
        end(g,size==0?"—":(scroll+1)+"–"+Math.min(size,scroll+9)+" / "+size,240,76,SOFT);
        maxScroll=Math.max(0,size-9);
        scroll=Math.min(scroll,maxScroll);
        if (maxScroll>0) box(g,246,92+(scroll*219/maxScroll),2,30,SEA);
    }
    private void row(int n,long id,String label,String detail,boolean chosen,Runnable action) {
        int y=91+(n-scroll)*28;
        if(!controls.row(tab+"/"+id,n,scroll,9,18,y,225,27,action))return;
        boolean hot=hit(mx,my,18,y,225,27);
        box(g,18,y,225,27,hot?HOVER:chosen?SURFACE:INK);
        if (chosen) box(g,18,y,2,27,GOLD);
        text(g,fit(label,207),26,y+4,chosen?GOLD:PAPER);
        text(g,fit(detail,207),26,y+15,SOFT);
        tooltip(18,y,label+" · "+detail,hot);
    }
    private void heading(String label) {
        bold(g,fit(label,393),270,78,PAPER);
        box(g,270,94,396,1,LINE);
    }
    private void hint(String text) { text(g,fit(text,395),270,331,SOFT); }
    private Balance selected(int id) {
        for (var s:view.stores()) if (s.id()==id) return s;
        return null;
    }
    private int cycle(int id,int delta,boolean automatic) {
        var list=view.stores();
        int n=list.size()+(automatic?1:0),i=0;
        while (i<list.size() && list.get(i).id()!=id) i++;
        i=Math.floorMod(i+delta,n);
        return i==list.size()?-1:list.get(i).id();
    }
    private static String label(int id) { return id<0?tr("auto"):tr("store",id); }
    private void choose(Item chosen) { item=chosen; quantity=Logistics.units(item); minimum=Math.max(1,quantity/2); }
    private void select(Recipe chosen) {
        var s=view.production().get(chosen.ordinal());
        recipe=chosen; workers=s.workers(); recipient=s.recipient(); batches=s.limit(); jobPriority=s.priority();
    }
    private void stores() {
        left(tr("stock"),view.stores().size());
        int n=0;
        for (var s:view.stores()) row(n++,s.id(),label(s.id())+"  ·  "+s.used()+" / "+s.slots(),
                s.status()+"    X "+s.x()+"   Z "+s.z(),s.id()==store,()->store=s.id());
        var s=selected(store);
        if(s==null) {heading(tr("no_match"));return;}
        heading(tr("stock_title",label(s.id()),s.used(),s.slots(),s.status(),s.wagons()));
        button(412,99,128,tr("storeMap"),false,()->focus(s.x(),s.z(),label(s.id())));
        text(g,fit(tr("free_stock"),138),270,104,SOFT);
        button(546,99,120,tr(showAll?"in_stock":"all"),false,()->showAll=!showAll);
        int nRows=0;
        for(var k:ITEMS) {
            int units=s.available().getOrDefault(k,0),incoming=s.incoming().getOrDefault(k,0),held=s.held().getOrDefault(k,0);
            if(!showAll && units+incoming+held==0 && k!=item)continue;
            int x=270+nRows/9*201,y=121+nRows%9*17;
            nRows++;
            controls.add("item/"+store+"/"+k,x,y,195,16,()->choose(k));
            boolean hot=hit(mx,my,x,y,195,16);
            box(g,x,y,195,16,hot?HOVER:k==item?SURFACE:INK);
            if(k==item)box(g,x,y,2,16,GOLD);
            var amount=String.valueOf(units);
            text(g,fit(name(k),165-len(amount)),x+5,y+4,k==item?GOLD:units>0?PAPER:SOFT);
            end(g,amount,x+174,y+4,units>0?PAPER:SOFT);
            if(incoming>0 || held>0)FieldIcon.CARGO.draw(g,x+180,y+2);
            tooltip(x,y,tr("booked",tr("box",name(k),Logistics.units(k)),incoming,held),hot);
        }
        int incoming=s.incoming().getOrDefault(item,0),held=s.held().getOrDefault(item,0);
        text(g,fit(tr("booked",name(item),incoming,held),395),270,278,GOLD);
        boolean personal=switch(item) {
            case REPAIR,ARMOUR,FOOD,BANDAGE -> true;
            case ARROWS -> board.kit().equals("sniper") || board.kit().equals("archer");
            case CHARGE -> board.kit().equals("sapper");
            default -> false;
        };
        boolean near=minecraft.player!=null && Math.hypot(minecraft.player.getX()-s.x()-.5,minecraft.player.getZ()-s.z()-.5)<=8;
        boolean stocked=s.available().getOrDefault(item,0)>0;
        if(!newDepot) {
            button(270,299,134,tr("create"),true,view.manager()?()->{
                target=s.id();source=-1;mode=0;tab=1;scroll=0;
            }:null);
            String action=!personal?tr("resource"):!stocked?tr("none_free"):!near?tr("distant"):tr("issue",name(item));
            button(410,299,125,action,!view.manager(),personal && stocked && near?()->send("store issue "+s.id()+" "+item):null);
            button(541,299,125,tr("new_depot"),false,view.manager() || board.kit().equals("engineer")?()->newDepot=true:null);
            hint(!personal?tr("resource_help"):!stocked?tr("restock_help"):!near?tr("here"):tr("box",name(item),Logistics.units(item)));
        } else {
            int size=Logistics.CAPACITIES.get(capacity);
            button(270,299,90,tr("slots",size),false,()->capacity=(capacity+1)%Logistics.CAPACITIES.size());
            button(366,299,219,tr("open",List.of(80,40,20,6,2).get(capacity)),true,
                    view.manager() || board.kit().equals("engineer")?()->{send("store create "+size);newDepot=false;}:null);
            button(591,299,75,tr("cancel"),false,()->newDepot=false);
            hint(tr("radius"));
        }
    }
    private void orders() {
        left(tr("orders"),view.orders().size());
        int n=0;
        for (var o:view.orders()) row(n++,o.id(),tr("order",o.id(),name(o.item()),o.target(),o.priority()),
                tr("need",o.paused()?tr("haulPaused"):o.status(),o.need()),o.id()==order,()->order=o.id());
        var picked=view.orders().stream().filter(o->o.id()==order).findFirst().orElse(null);
        int id=picked==null?-1:picked.id();
        boolean paused=picked!=null && picked.paused();
        heading(tr("route"));
        var policies=ru.lastbahmut.economy.Freight.Policy.values();
        button(344,72,158,tr("policy",tr("policy."+view.policy().name().toLowerCase(Locale.ROOT))),false,view.manager()?()->
                send("request policy "+policies[(view.policy().ordinal()+1)%policies.length]):null);
        tooltip(344,72,view.policy().items.isEmpty()?tr("policy_hint"):
                tr("restock",String.join(", ",view.policy().items.stream().map(PlanText::name).toList())),hit(mx,my,344,72,158,20));
        if (mode==2) button(509,72,157,tr("interval",interval),false,()->interval=switch(interval) {
            case 15->30; case 30->60; case 60->120; case 120->300; case 300->600; default->15;
        });
        else if(picked!=null) {
            int current=picked.path().ordinal();
            var next=Logistics.Path.values()[(current+1)%PATHS.length];
            button(509,72,157,"№"+id+" · "+tr(PATHS[current]),false,view.manager()?()->
                    send("request "+next.name().toLowerCase(java.util.Locale.ROOT)+" "+id):null);
            tooltip(509,72,tr("path_hint",id),hit(mx,my,509,72,157,20));
        }
        number(270,102,185,tr("mode"),tr(MODES[mode]),d->{
            mode=Math.floorMod(mode+d,4);
            if (mode!=0 && source<0) source=target==0?1:0;
        });
        number(468,102,198,tr("cargo"),name(item),d->choose(ITEMS[Math.floorMod(item.ordinal()+d,ITEMS.length)]));
        number(270,139,185,tr("sender"),label(source),d->source=cycle(source,d,mode==0));
        number(468,139,198,tr("receiver"),label(target),d->target=cycle(target,d,false));
        number(270,176,120,mode==0?tr("goal"):tr("units"),""+quantity,d->{
            quantity=Math.clamp(quantity+d*step,1,128000); minimum=Math.min(quantity,minimum);
        });
        if (mode==0) number(399,176,122,tr("minimum"),""+minimum,d->minimum=Math.clamp(minimum+d*step,1,quantity));
        else number(399,176,122,tr("path"),tr(PATHS[path]),d->path=Math.floorMod(path+d,3));
        number(530,176,136,tr("priority"),tr("rank",priority),d->priority=1+Math.floorMod(priority-1+d,5));
        number(270,213,185,tr("transport"),vehicle(VEHICLES[vehicle]),d->vehicle=Math.floorMod(vehicle+d,VEHICLES.length));
        number(468,213,198,tr("guards"),guards<0?tr("auto"):""+guards,d->guards=Math.floorMod(guards+1+d,5)-1);
        if (mode!=0) number(270,250,185,tr("return"),back==null?tr("blank"):name(back),d->{
            int i=Math.floorMod((back==null?0:back.ordinal()+1)+d,ITEMS.length+1); back=i==0?null:ITEMS[i-1];
        });
        else if(selected(target)!=null) {
            var dst=selected(target);
            text(g,tr("incoming",dst.incoming().getOrDefault(item,0)),270,253,SEA);
            text(g,tr("available",dst.available().getOrDefault(item,0)),270,268,SOFT);
        }
        button(468,262,92,tr("step",step),false,()->step=switch(step){case 1->4;case 4->16;case 16->64;default->1;});
        int slots=Math.ceilDiv(quantity,Logistics.units(item));
        String lock=selected(target)==null || source>=0 && selected(source)==null?tr("no_match"):
                source==target?tr("same"):slots>selected(target).slots()?tr("over",slots):"";
        button(565,262,101,tr("submit"),true,view.manager() && lock.isEmpty()?this::request:null);
        box(g,270,292,396,1,LINE);
        if(picked==null)text(g,tr("choose"),270,306,SOFT);
        else button(270,301,136,tr("urgent",id),false,view.manager() && picked.priority()!=1?
                ()->send("request urgent "+id):null);
        button(412,301,125,paused?tr("resume"):tr("pause"),false,picked!=null && view.manager()?
                ()->send("request "+(paused?"resume ":"pause ")+id):null);
        button(544,301,122,tr("cancel"),false,picked!=null && view.manager()?()->send("request cancel "+id):null);
        hint(!lock.isEmpty()?lock:picked==null?tr("request_hint"):
                tr("request_status",picked.paused()?tr("haulPaused"):picked.status(),picked.need(),picked.incoming(),picked.goal()));
    }
    private void request() {
        String prefix=switch(mode) { case 0->"request add"; case 1->"route once"; case 2->"route regular"; default->"route lead"; };
        send(prefix+" "+(source<0?"auto":source)+" "+target+" "+item+" "+minimum+" "+quantity+" "+priority+" "+
            (vehicle==0?"auto":VEHICLES[vehicle])+" "+(guards<0?"auto":guards)+
            (mode==0?"":" "+Logistics.Path.values()[path]+" "+(back==null?"none":back)+" "+interval));
    }
    private static String leg(TripView trip) {
        if(trip.paused())return tr("haulPaused");
        return switch(trip.motion()) {
            case CALCULATING -> tr("haulPlot");
            case NO_PATH -> tr("haulBlocked");
            case ARRIVED -> tr("haulArrived");
            case READY -> tr("haulEta",ProductionPlan.time(trip.seconds()));
        };
    }

    private void trips() {
        left(tr("road"),view.trips().size());
        number(270,289,193,tr("repair_depot"),label(store),d->store=cycle(store,d,false));
        button(470,301,196,tr("refit"),false,view.manager()?()->send("route refit "+store):null);
        hint(view.vehicle());
        int n=0;
        for (var t:view.trips()) row(n++,t.id(),"№"+t.id()+" · "+vehicle(t.type())+" → №"+t.target(),
            leg(t),trip==t.id(),()->trip=t.id());
        var t=view.trips().stream().filter(v->trip==v.id()).findFirst().orElse(null);
        if (t==null) {
            heading(tr("manage"));
            text(g,tr("trip_hint"),270,120,SOFT);
            button(270,146,190,tr("open_requests"),true,()->{tab=1;scroll=0;});
            return;
        }
        heading(tr("convoy",t.id())+" · "+vehicle(t.type()));
        FieldIcon.transport(t.type()).draw(g,650,75);
        String eta=leg(t);
        text(g,fit(label(t.source())+"   →   "+label(t.target()),387-len(eta)),270,109,GOLD);
        end(g,eta,666,109,t.motion()==Routing.Status.NO_PATH?RED:SEA);
        text(g,fit(t.label(),395),270,127,PAPER);
        String height=t.y()>0?"   Y "+(int)Math.floor(t.y()):"";
        text(g,fit(tr("trip_status",t.boxes(),t.type().slots(),t.crew(),t.x(),t.z())+height,395),270,146,SOFT);
        button(270,171,193,t.paused()?tr("continue"):tr("pause"),true,view.manager()?
            ()->send("route "+(t.paused()?"resume ":"pause ")+t.id()):null);
        button(470,171,196,tr("pilot"),false,view.manager()?()->send("route auto "+t.id()):null);
        number(270,207,193,tr("redirect_target"),label(target),d->target=cycle(target,d,false));
        button(470,219,196,tr("redirect"),false,view.manager()?()->send("route redirect "+t.id()+" "+target):null);
        button(270,260,193,tr("supply_map"),false,()->focus(t.x(),t.z(),tr("convoy",t.id())));
        button(470,260,196,tr("recall"),false,view.manager()?()->send("route recall "+t.id()):null);
    }
    private static String shiftState(Shift job) {
        if(job.waiting()>0 && job.detail().trip()==0)return tr("batchPickup");
        if(job.limit()>0 && job.completed()>=job.limit())return tr("batchCompleted");
        if(job.workers()==0 && job.waiting()==0)return tr("batchIdle");
        return job.status();
    }

    private void production() {
        left(tr("plants"),RECIPES.length);
        for(var s:view.production()) {
            var r=s.recipe();
            row(r.ordinal(),r.ordinal(),name(r.product)+" · "+s.workers()+" / "+r.team,
                    shiftState(s)+" · "+label(s.recipient()),r==recipe,()->select(r));
        }
        if(recipe==null)select(RECIPES[0]);
        var job=view.production().get(recipe.ordinal());
        var d=job.detail();
        var plan=SupplyForecast.batch(recipe,batches,job.workers(),view.reserve(),workers,
                d.seconds(),d.left(),d.reserved());
        heading(site(job.site())+"  ·  "+name(recipe.product));
        button(546,72,120,tr("hundred"),false,()->{
            batches=Math.ceilDiv(100,recipe.quantity);
            if(workers==0)workers=Math.min(recipe.team,view.reserve()+job.workers());
        });
        text(g,fit(tr("shift_status",job.workers(),recipe.team,shiftState(job)),275),270,102,PAPER);
        if(hit(mx,my,270,99,275,14))tip=job.status();
        end(g,d.workers()>0?tr("left",ProductionPlan.time(d.left())):tr("full",ProductionPlan.time(d.seconds())),666,102,SOFT);
        box(g,270,115,396,3,DEEP);box(g,270,115,396*job.progress()/100,3,SEA);
        boolean mill=recipe==Recipe.MILL && "long".equals(board.profile());
        String shipment=d.trip()>0?tr("convoy",d.trip())+" "+(d.loaded()?tr("loaded",d.destination()):tr("collecting"))+
                " · "+(mill && !d.loaded() && d.eta()==0?tr("grind"):"~"+ProductionPlan.time(d.eta())):
                tr("made",d.made(),d.rear(),job.waiting());
        text(g,fit(shipment,395),270,125,GOLD);
        if(mill)text(g,fit(tr("flour",(long)d.rear()*recipe.quantity,d.lost()),395),270,137,SOFT);
        int y=mill?150:140;
        Recipe supplier=null;
        if(plan.inputs().isEmpty())text(g,tr("batchDry"),270,y,SOFT);
        for(var cost:plan.inputs().entrySet().stream().sorted(Map.Entry.comparingByKey()).toList()) {
            var k=cost.getKey();
            int stock=selected(0).available().getOrDefault(k,0);
            boolean shortfall=stock<cost.getValue();
            text(g,fit(cost.getValue()==0?tr("paid",name(k)):tr("cost",name(k),cost.getValue(),stock),220),
                    270,y,shortfall?RED:SOFT);
            if(shortfall && supplier==null)for(var r:RECIPES)if(r.product==k)supplier=r;
            y+=13;
        }
        if(supplier!=null) {
            var r=supplier;
            button(495,144,171,tr("to_recipe",name(r.product)),false,()->{
                select(r);scroll=Math.max(0,r.ordinal()-4);
            });
        } else {
            for(var step:view.materials())if(step.recipe()==recipe) {
                int x=d.trip()>0?d.x():step.open()?step.x():step.flagX();
                int z=d.trip()>0?d.z():step.open()?step.z():step.flagZ();
                button(495,144,171,tr("supply_map"),false,()->focus(x,z,d.trip()>0?tr("convoy",d.trip()):site(step.site())));
            }
        }
        // The depot shares one cycle across recipes except for accelerated opening batches.
        int regular=view.production().stream().mapToInt(s->s.detail().seconds()).max().orElse(d.seconds());
        int duration=SupplyForecast.productionSeconds(plan,recipe,workers,regular);
        String output=batches==0?tr("one_batch",recipe.quantity,workers==0?"—":ProductionPlan.time(plan.firstSeconds())):
                tr("units_per_batch",recipe.quantity,batches,plan.output());
        String total=workers==0?tr("batchNoStaff"):batches==0?"":tr("batchTime",ProductionPlan.time(duration));
        text(g,fit(output,386-len(total)),270,177,PAPER);
        end(g,total,666,177,workers==0 || supplier!=null?GOLD:SEA);
        if(hit(mx,my,270,173,396,16))tip=output+" · "+(workers==0?tr("batchHold"):tr("batchRisk"));
        number(270,198,193,tr("workers"),""+workers,n->workers=Math.clamp(workers+n,0,recipe.team));
        number(470,198,196,tr("receiver"),label(recipient),n->recipient=cycle(recipient,n,false));
        number(270,238,193,tr("limit"),batches==0?tr("unlimited"):""+batches,
                n->batches=Math.clamp(batches+n*(hasShiftDown()?10:1),0,999));
        number(470,238,196,tr("priority"),tr("rank",jobPriority),n->jobPriority=1+Math.floorMod(jobPriority-1+n,5));
        String lock=!view.manager()?tr("manager"):workers==0 && job.workers()==0?tr("add_staff"):
                plan.staffLeft()<0?tr("low_staff"):selected(recipient)==null?tr("no_match"):
                recipient!=job.recipient() && (d.reserved() || d.waiting()>0)?tr("transfer"):"";
        String action=workers==0?tr("dismiss"):tr("assign",plan.output(),recipient,ProductionPlan.time(plan.firstSeconds()));
        button(270,282,396,lock.isEmpty()?action:lock,true,lock.isEmpty()?
                ()->send("store production "+recipe+" "+workers+" "+recipient+" "+batches+" "+jobPriority):null);
        var dest=selected(recipient);
        if(dest!=null && workers>0) {
            int free=dest.slots()-dest.used();
            int slots=Math.ceilDiv(plan.output(),Logistics.units(recipe.product));
            text(g,fit(tr("batchFree",recipient,free,slots),395),270,305,slots>free?GOLD:SOFT);
        }
        text(g,fit(tr("staff",view.reserve(),plan.staffLeft()),395),270,318,SOFT);
        hint(plan.staffLeft()==0?tr("no_driver"):supplier!=null?tr("batchDelay"):
                mill?tr("mill_hint"):batches>0?tr("batchRisk"):tr("plan_hint"));
    }

    private void focus(int x,int z,String title) {
        var screen=parent instanceof OperationsScreen ops?ops:new OperationsScreen();
        screen.focusSite=new Board.Mark(x,z,title,GOLD);
        minecraft.setScreen(screen);
    }

    private void field(int x,int y,String line,int color) {
        text(g,fit(line,193),x+11,y,color);
        if(len(line)>193 && hit(mx,my,x+10,y-2,197,13))tip=line;
    }

    private void materialCard(int x,ProductionPlan.Step step,Balance rear) {
        var r=step.recipe();
        var job=view.production().get(r.ordinal());
        var d=job.detail();
        var inputs=Recipe.WORKSHOP.inputs();
        int need=inputs.getOrDefault(r.product,r.quantity);
        int count=rear.available().getOrDefault(r.product,0);
        boolean workshop=r==Recipe.WORKSHOP;
        boolean enough=count>=need;
        var alternate=view.stores().stream().filter(s->s.id()!=0 && s.available().getOrDefault(r.product,0)>0).findFirst().orElse(null);
        int shade=step.open()?SEA:SOFT;
        panel(g,x,106,216,198,PANEL,step.open()?EDGE:LINE);
        box(g,x+1,107,214,24,step.open()?SURFACE:INK);
        (workshop?FieldIcon.BUILD:r==Recipe.LUMBER?FieldIcon.WOOD:FieldIcon.STONE).draw(g,x+8,112);
        bold(g,fit(site(step.site()),172),x+27,114,PAPER);
        field(x,139,workshop?tr("material_count",count):name(r.product)+" · "+count+" / "+need,enough?SEA:GOLD);
        box(g,x+11,152,194,3,DEEP);
        box(g,x+11,152,Math.min(194,194*count/need),3,enough?SEA:GOLD);
        String status,phase;
        if(d.trip()>0) {
            status=d.loaded()?tr("going",d.trip(),d.destination()):tr("loading",d.trip());
            phase=d.eta()==0?tr("unload"):(d.loaded()?tr("to_store"):tr("to_shop"))+"  ~"+ProductionPlan.time(d.eta());
            shade=BLUE;
        } else if(!step.open()) {
            status=step.access();
            phase=tr("flag_pos",step.flagX(),step.flagZ());
        } else if(d.waiting()>0) {
            status=tr("stock_wait",d.waiting(),d.destination());
            phase=view.reserve()==0?tr("driver"):tr("within");
        } else if(d.workers()>0) {
            status=job.status();
            phase=tr("shift_workers",d.workers(),r.team,job.recipient());
            if(!d.reserved() && !r.inputs().isEmpty())shade=GOLD;
        } else {
            status=step.lock().isEmpty()?tr("ready"):step.lock();
            phase=tr("output",r.quantity,ProductionPlan.time(d.seconds()));
        }
        field(x,163,status,shade);
        field(x,177,phase,PAPER);
        String credit=d.rear()>0?tr("delivered",(long)d.rear()*r.quantity):tr("total",(long)d.made()*r.quantity);
        field(x,192,credit+(d.lost()>0?" · "+tr("lost",(long)d.lost()*r.quantity):""),d.lost()>0?RED:SOFT);
        String position=d.trip()>0?tr("wagon"):step.open()?tr("building"):tr("banner");
        int tx=d.trip()>0?d.x():step.open()?step.x():step.flagX();
        int tz=d.trip()>0?d.z():step.open()?step.z():step.flagZ();
        button(x+10,209,196,tr("map",position,tx,tz),false,()->focus(tx,tz,position));
        boolean waiting=Util.getMillis()<pending;
        boolean canStart=view.manager() && step.lock().isEmpty() && !waiting;
        String action=!view.manager()?tr("manager"):waiting?tr("sending"):
                !step.lock().isEmpty()?step.lock():tr("order_batch",r.quantity,r.team);
        if(!step.open() && board.field().canOpenFront()) {
            button(x+10,234,196,tr("front"),true,()->{
                var screen=parent instanceof OperationsScreen ops?ops:new OperationsScreen();
                screen.select(7);
                minecraft.setScreen(screen);
            });
        } else button(x+10,234,196,action,canStart,canStart?()->send("store batch "+r+" "+d.made()):null);
        if(!enough && alternate!=null && view.manager()) {
            int amount=alternate.available().get(r.product);
            button(x+10,258,196,tr("take",alternate.id(),Math.min(amount,need-count)),false,()->{
                choose(r.product);mode=1;source=alternate.id();target=0;vehicle=0;back=null;
                quantity=Math.min(amount,need-count);minimum=quantity;guards=-1;path=0;tab=1;scroll=0;
            });
        } else button(x+10,258,196,tr("edit"),false,()->{
            select(r);tab=3;scroll=Math.max(0,r.ordinal()-4);
        });
        int coming=rear.incoming().getOrDefault(r.product,0),held=rear.held().getOrDefault(r.product,0);
        field(x,286,coming>0 || held>0?tr("reserve_goods",coming,held):tr("batch",r.quantity,r.team,ProductionPlan.time(d.seconds())),SOFT);
    }

    private String nextStep(Balance rear) {
        var workshop=view.production().get(Recipe.WORKSHOP.ordinal());
        var made=workshop.detail();
        if(made.trip()>0 || made.waiting()>0)return tr("await",made.destination());
        if(made.reserved() && made.workers()==0)return tr("resume_forge");
        if(made.reserved())return tr("forge");
        if(made.rear()>0 && rear.available().getOrDefault(Item.MATERIAL,0)>0)
            return tr("accepted");
        for(var step:view.materials()) {
            var r=step.recipe();
            if(r==Recipe.WORKSHOP || rear.available().getOrDefault(r.product,0)>=Recipe.WORKSHOP.inputs().get(r.product))continue;
            var d=view.production().get(r.ordinal()).detail();
            if(d.trip()>0)return tr("protect",d.trip());
            if(!step.open())return tr("find",site(step.site()),step.access());
            if(d.waiting()>0)return view.reserve()==0?tr("free_driver"):
                    tr("dispatch");
            if(d.workers()>0)return tr("await_batch",site(step.site()));
            if(d.lost()>0)return tr("lost_cargo");
            return tr("order_raw",site(step.site()));
        }
        return made.workers()==0?tr("order_forge"):tr("smith",workshop.status());
    }

    private void materials() {
        var rear=selected(0);
        var made=view.production().get(Recipe.WORKSHOP.ordinal()).detail();
        bold(g,tr("material_title"),16,71,GOLD);
        end(g,tr("rear_title",rear.status(),rear.x(),rear.z()),672,71,SOFT);
        text(g,tr("formula",Recipe.WORKSHOP.inputs().get(Item.TIMBER),Recipe.WORKSHOP.inputs().get(Item.STONE),Recipe.WORKSHOP.quantity),17,88,PAPER);
        if(made.rear()>0)end(g,tr("receipt",made.lastStock()-Recipe.WORKSHOP.quantity,made.lastStock(),Recipe.WORKSHOP.quantity),672,88,SEA);
        int x=14;
        for(var step:view.materials()) { materialCard(x,step,rear);x+=224; }
        panel(g,14,311,664,40,DEEP,LINE);
        text(g,fit(nextStep(rear),478),23,319,GOLD);
        text(g,tr("explain"),23,334,SOFT);
        button(512,321,156,tr("open_rear"),false,()->{tab=0;store=scroll=0;item=Item.MATERIAL;});
    }
    private void rear() {
        left(tr("supply_title"),5);
        for (var s:Logistics.Shipment.values()) row(s.ordinal(),s.ordinal(),title(s),
            view.shipment()==s?tr("approved"):tr("manifest"),shipment==s.ordinal(),()->shipment=s.ordinal());
        var selected=Logistics.Shipment.values()[shipment];
        heading(tr("next",Board.time((board.ticks()/36000+1)*36000)));
        Map<Item,Integer> goods=view.shipment()==selected?view.goods():Logistics.supplies(selected,view.players());
        int y=106;
        for (var k:ITEMS) if (goods.containsKey(k)) {
            text(g,name(k),270,y,SOFT);end(g,""+goods.get(k),421,y,PAPER);y+=15;
        }
        text(g,tr("slots",Logistics.slots(goods)),270,231,GOLD);
        text(g,tr("quartermaster"),465,105,SOFT);
        text(g,fit(view.roster().contains(view.quartermaster())?view.quartermaster():tr("noOfficer"),195),465,120,PAPER);
        String modeName=Texts.get("rear."+view.mode().name().toLowerCase(Locale.ROOT));
        text(g,fit(tr("modeSummary",modeName,view.goals().size()),201),465,217,GOLD);
        if(!view.goals().isEmpty()) {
            var next=view.goals().getFirst();
            String goal=Texts.get("rear."+next.request().goal().name().toLowerCase(Locale.ROOT));
            text(g,fit(tr("rank",next.request().priority())+" · "+goal,201),465,230,PAPER);
            String state=RearDesk.status(next);
            text(g,fit(state,201),465,243,SOFT);
            if(hit(mx,my,465,228,201,27))tip=goal+" · "+state;
        }
        number(465,143,201,tr("candidate"),candidate==null?tr("remove"):candidate,d->{
            int i=Math.floorMod((candidate==null?-1:view.roster().indexOf(candidate))+1+d,view.roster().size()+1)-1;
            candidate=i<0?null:view.roster().get(i);
            removedCandidate=false;
        });
        button(465,186,201,tr("confirm"),false,view.commander() && !removedCandidate?()->send("quartermaster "+
                (candidate==null?"off":candidate)):null);
        text(g,tr("accept",title(view.shipment())),270,255,SEA);
        button(270,284,396,tr("hq_request",title(selected)),true,view.manager()?
                ()->send("shipment "+selected):null);
        hint(view.bonus()?tr("bonus"):tr("hq_hint"));
    }

    @Override public void render(GuiGraphics graphics,int x,int y,float delta) {
        g=graphics;
        box(g,0,0,width,height,0xda071014);
        controls.invalidate();
        tips.clear();
        tip="";
        if(!available()) {
            cancelInput();
            mid(g,tr("offline"),width/2,height/2,PAPER); return;
        }
        if(revision!=board.revision() && !snapshot.equals(board.logistics()))pending=0;
        revision=board.revision();
        if (!snapshot.equals(board.logistics())) {
            snapshot=board.logistics();
            var next=JSON.fromJson(snapshot,SupplyView.class);
            if(view!=null && (view.manager()!=next.manager() || view.commander()!=next.commander()
                    || selected(store)!=null && next.stores().stream().noneMatch(s->s.id()==store))) {
                cancelInput();
                newDepot=false;
            }
            view=next;
            if(initialRecipe!=null) {
                select(initialRecipe);
                scroll=Math.max(0,initialRecipe.ordinal()-4);
                initialRecipe=null;
            }
            if(candidate!=null && !view.roster().contains(candidate)) {
                candidate=null;
                removedCandidate=true;
                cancelInput();
                feedback(tr("changed"));
            }
            if (view.orders().size()==1 && order<0) order=view.orders().getFirst().id();
            if (view.trips().size()==1 && trip<0) trip=view.trips().getFirst().id();
        }
        if(selected(0)==null) {cancelInput();mid(g,tr("offline"),width/2,height/2,PAPER);return;}
        mx=(int)(x/scale)-left; my=(int)(y/scale)-top;
        g.pose().pushPose();
        g.pose().scale(scale,scale,1);
        g.pose().translate(left,top,0);
        brass(g,0,0,W,H);
        box(g,1,1,W-2,30,DEEP);
        FieldIcon.CARGO.draw(g,14,10);
        bold(g,tr("service"),34,12,PAPER);
        text(g,tr("summary",view.reserve(),view.production().stream().filter(s->s.workers()>0).count(),Board.time(board.ticks())),231,12,SOFT);
        button(579,6,101,tr("back"),false,this::onClose);
        for (int i=0;i<TABS.length;i++) {
            int idx=i;
            button(13+i*112,38,106,tr(TABS[i]),i==tab,()->{tab=idx;scroll=0;newDepot=false;});
        }
        if(tab==MATERIALS) {maxScroll=0;materials();}
        else {
            panel(g,12,64,238,285,DEEP,LINE);
            panel(g,256,64,424,285,PANEL,LINE);
            switch(tab) { case 0->stores(); case 1->orders(); case 2->trips(); case 3->production(); default->rear(); }
        }
        SupplyInput.outline(g,controls);
        var focused=controls.current();
        if(focused!=null)tip=tips.getOrDefault(focused.y()*W+focused.x(),tip);
        boolean fresh=Util.getMillis()<until;
        String note=fresh?toast:!tip.isBlank()?tip:tab==MATERIALS?tr("estimate"):view.manager()?tr("input"):
            tr("watch");
        text(g,fit(note,655),15,362,fresh?GOLD:SOFT);
        g.pose().popPose();
    }

    private void checkFrame() {
        if(!current())controls.invalidate();
    }

    @Override public boolean keyPressed(int key,int scan,int mods) {
        checkFrame();
        if(key==GLFW.GLFW_KEY_UP || key==GLFW.GLFW_KEY_DOWN || key==GLFW.GLFW_KEY_LEFT || key==GLFW.GLFW_KEY_RIGHT)
            return controls.key(DeskFocus.Key.TAB,key==GLFW.GLFW_KEY_UP || key==GLFW.GLFW_KEY_LEFT,
                    SupplyInput.active(this),n->scroll=n);
        if(key==GLFW.GLFW_KEY_PAGE_UP || key==GLFW.GLFW_KEY_PAGE_DOWN) {
            controls.reset();
            if(SupplyInput.active(this))scroll=Math.clamp(scroll+(key==GLFW.GLFW_KEY_PAGE_UP?-9:9),0,maxScroll);
            return true;
        }
        return SupplyInput.key(this,controls,key,scan,mods,n->scroll=n) || super.keyPressed(key,scan,mods);
    }

    @Override public boolean keyReleased(int key,int scan,int mods) {
        controls.release(SupplyInput.local(key));
        return super.keyReleased(key,scan,mods);
    }

    @Override public boolean mouseClicked(double x,double y,int button) {
        if(button!=0 || !SupplyInput.active(this))return false;
        checkFrame();
        return controls.click(x/scale-left,y/scale-top);
    }
    @Override public boolean mouseScrolled(double x,double y,double horizontal,double vertical) {
        if(!SupplyInput.active(this))return false;
        controls.reset();
        scroll=Math.clamp(scroll-(int)Math.signum(vertical),0,maxScroll);
        return true;
    }
}
