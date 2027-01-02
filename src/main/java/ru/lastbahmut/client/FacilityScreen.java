package ru.lastbahmut.client;

import ru.lastbahmut.client.planning.LedgerScreen;
import static ru.lastbahmut.client.planning.PlanText.tr;
import java.util.function.IntConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import ru.lastbahmut.api.Facility;
import ru.lastbahmut.api.Facility.Entry;
import ru.lastbahmut.economy.ProductionPlan;
import ru.lastbahmut.network.FacilityLink;
import ru.lastbahmut.network.Link;
import static ru.lastbahmut.client.Ink.*;

/** Field ledger. Every displayed amount comes from the current server session. */
final class FacilityScreen extends LedgerScreen {
    private static final int W=526,H=326,VISIBLE=8;
    private static final int BRASS=0xffd5a354,BRIGHT=0xffffd78b,WOOD=0xff765530,
        GREEN=0xff203b32,SHADE=0xff111e1b,LEAF=0xff335343,OXIDE=0xff57705c,
        SHEET=0xfff0dfb8,TAN=0xffe6d2a8,PRINT=0xff352e24,FAINT=0xff746344,RULE=0xffc5ac7d;
    private String tip="";
    private final Screen previous;
    private Facility view;
    private Entry selected;
    private GuiGraphics g;
    private String toast="";
    private float scale;
    private int mx,my,left,top,first,crew,dest,batches,priority;
    private long until,pending;
    private boolean edited,review;
    @Override protected long version() { return view.revision(); }
    @Override protected boolean current() {
        var b=FrontClient.board;
        return b!=null && b.member() && view.campaign().equals(b.campaignId()) && b.phase().equals("ACTIVE");
    }

    private FacilityScreen(Facility next) {
        super(Component.literal(next.title()));
        previous=Minecraft.getInstance().screen instanceof OperationsScreen screen ? screen : null;
        update(next);
    }
    @Override public void onClose() { minecraft.setScreen(previous); }
    static void receive(Facility next,boolean open) {
        var mc=Minecraft.getInstance();
        if(mc.player==null)return;
        if(next==null) {
            if(mc.screen instanceof FacilityScreen)mc.setScreen(null);
        } else if(open)mc.setScreen(new FacilityScreen(next));
        else if(mc.screen instanceof FacilityScreen screen && next.station().equals(screen.view.station()))
            screen.update(next);
    }
    @Override public boolean isPauseScreen() {return false;}
    @Override public void removed() {
        if(Minecraft.getInstance().getConnection()!=null)FacilityLink.close(view.station());
    }
    @Override public void renderBackground(GuiGraphics g,int mx,int my,float delta) {}
    @Override protected void init() {
        cancelInput();
        double physical=minecraft.getWindow().getGuiScale();
        double fit=Math.min((width-8d)/W,(height-8d)/H);
        scale=(float)Math.min(fit,Math.max(1,Math.floor(fit*physical))/physical);
        left=Math.round((width/scale-W)/2);
        top=Math.round((height/scale-H)/2);
    }
    void cancelInput() { input.reset();input.release();review=false; }
    void feedback(String response) {
        toast=response.replace('\n',' ');
        until=System.currentTimeMillis()+5000;
    }
    private void update(Facility next) {
        if(view!=null && (!view.campaign().equals(next.campaign()) || next.revision()<view.revision()))return;
        if(view!=null && view.revision()!=next.revision())review=false;
        if(view!=null && (view.online()!=next.online() || view.reserve()!=next.reserve() || !view.stores().equals(next.stores())))
            input.begin(next.revision());
        view=next;
        if(view.entries().isEmpty()) {
            selected=null;
            input.reset();
            return;
        }
        var active=view.entries().stream().filter(e->selected!=null && selected.id().equals(e.id()))
                .findFirst().orElse(null);
        if(active!=null && !active.lock().equals(selected.lock()))input.reset();
        if(active==null) {
            if(selected!=null)feedback(tr("changed"));
            input.reset();
            choose(view.entries().getFirst());
            first=0;
        } else if(edited && selected.batch()!=null && active.batch()!=null) {
            var a=active.batch();
            var b=selected.batch();
            if(a.workers()!=b.workers() || a.destination()!=b.destination() || a.priority()!=b.priority()
                    || a.orders()!=b.orders()) {
                if(a.workers()!=crew || a.destination()!=dest || a.priority()!=priority || a.orders()!=batches)
                    feedback(tr("changed"));
                input.reset();
                choose(active);
            } else selected=active;
        } else selected=active;
        first=Math.clamp(first,0,Math.max(0,view.entries().size()-VISIBLE));
        if(!edited) {
            boolean checking=review;
            choose(selected);
            review=checking;
        }
    }
    private void choose(Entry e) {
        selected=e;edited=false;review=false;
        var b=e.batch();
        if(b==null)return;
        crew=b.workers();dest=b.destination();batches=b.workers()==0 && b.orders()==0?1:b.orders();priority=b.priority();
    }
    private boolean area(int x,int y,int w,int h,Runnable action) {
        input.add(x,y,w,h,action);
        return input.focused(x,y) || hit(mx,my,x,y,w,h);
    }
    private void key(int x,int y,int w,int h,String label,boolean primary,Runnable action) {
        boolean over=area(x,y,w,h,action);
        if(over && len(label)>w-6)tip=label;
        boolean on=over && action!=null;
        int fill=action==null?SHADE:primary?(on?BRIGHT:BRASS):on?OXIDE:LEAF;
        panel(g,x,y,w,h,fill,on?BRIGHT:primary?WOOD:OXIDE);
        if(primary && action!=null)box(g,x+1,y+1,w-2,1,BRIGHT);
        mid(g,fit(label,w-6),x+w/2,y+(h-8)/2,action==null?SOFT:primary?PRINT:SHEET);
    }

    private void list() {
        int n=view.entries().size();
        text(g,selected.batch()!=null?tr("goods"):tr("actions"),20,64,BRIGHT);
        end(g,(first+1)+"–"+Math.min(n,first+VISIBLE)+" / "+n,189,64,SOFT);
        for(int i=first;i<Math.min(n,first+VISIBLE);i++) {
            var e=view.entries().get(i);
            int y=79+(i-first)*24;
            boolean hot=input.add(e.id(),15,y,179,23,()->choose(e)) || hit(mx,my,15,y,179,23);
            if(hot)tip=e.title();
            boolean current=selected==e;
            box(g,15,y,179,23,current?LEAF:hot?GREEN:SHADE);
            box(g,15,y,3,23,current?BRASS:hot?OXIDE:SHADE);
            text(g,fit(e.title(),164-len(e.value())),23,y+7,current?BRIGHT:PAPER);
            end(g,e.value(),187,y+7,current?SHEET:SOFT);
            if(e.batch()!=null && e.batch().progress()>0)
                box(g,21,y+20,e.batch().progress()*167/100,1,BRASS);
        }
        if(n>VISIBLE) {
            int max=n-VISIBLE;
            key(15,275,37,20,"‹",false,first==0?null:()->first=Math.max(0,first-VISIBLE));
            box(g,61,284,88,2,OXIDE);
            box(g,61+first*68/max,283,20,4,BRASS);
            key(157,275,37,20,"›",false,first==max?null:()->first=Math.min(max,first+VISIBLE));
        }
    }

    private void stepper(int x,int y,String label,String value,boolean less,boolean more,IntConsumer change) {
        text(g,label,x,y,FAINT);
        int start=y+11;
        panel(g,x,start,137,19,TAN,RULE);
        mid(g,value,x+68,start+6,PRINT);
        key(x,start,22,19,"−",false,less?()->{change.accept(-1);edited=true;}:null);
        key(x+115,start,22,19,"+",false,more?()->{change.accept(1);edited=true;}:null);
    }

    private void order() {
        String cmd="facility "+view.station()+" "+selected.id();
        if(selected.batch()!=null)cmd+=" "+crew+" "+dest+" "+batches+" "+priority;
        var snapshot=FrontClient.board;
        if(!current() || snapshot.paused() || snapshot.field().casualty() || !input.send(net.minecraft.Util.getMillis()))return;
        Link.command(view.revision(),cmd);
        pending=System.currentTimeMillis()+1500;
    }
    private void ledger() {
        panel(g,203,58,309,238,TAN,WOOD);
        panel(g,205,56,309,238,SHEET,BRASS);
        box(g,212,59,1,231,0xffca9876);
        for(int hole=0;hole<3;hole++)badge(g,209,77+hole*94,2,SHADE,FAINT);
        var b=selected.batch();
        bold(g,fit(selected.title(),213),222,68,PRINT);
        if(b!=null)end(g,b.progress()+"%",501,68,FAINT);
        box(g,222,82,279,b!=null?4:1,RULE);
        if(b!=null)box(g,222,82,b.progress()*279/100,4,LEAF);
        int y=93;
        for(var line:selected.lines()) {
            if(hit(mx,my,222,y-2,278,12))tip=line;
            text(g,fit(line,278),222,y,PRINT);
            if(b==null)box(g,222,y+13,279,1,RULE);
            y+=b==null?22:12;
        }
        String lock=selected.lock(),cta=selected.action();
        if(b!=null) {
            int capacity=Math.min(b.max(),view.reserve()+b.workers());
            stepper(222,162,tr("workers"),crew+" / "+b.max(),crew>0,crew<capacity,v->crew+=v);
            stepper(365,162,tr("batches"),batches==0?tr("continuous"):""+batches,batches>0,batches<999,
                v->batches=Math.clamp(batches+v*(hasShiftDown()?10:1),0,999));
            var stores=view.stores();
            int idx=stores.indexOf(dest);
            stepper(222,198,tr("destination"),idx<0?tr("closed"):dest==0?tr("rear"):tr("store",dest),
                idx>0,idx+1<stores.size(),v->dest=stores.get(idx+v));
            stepper(365,198,tr("priority"),priority==1?tr("high"):priority==5?tr("low"):""+priority,
                priority>1,priority<5,v->priority+=v);
            int seconds=crew==0?b.seconds():Math.ceilDiv(b.max()*b.seconds(),crew);
            text(g,tr(crew==0?"full":"each",ProductionPlan.time(seconds)),222,237,FAINT);
            if(ProductionPlan.CHAIN.stream().anyMatch(recipe->recipe.name().equals(selected.id())))
                key(378,231,123,18,tr("materials"),false,()->
                        minecraft.setScreen(new LogisticsScreen(previous,LogisticsScreen.MATERIALS)));
            if(!selected.lock().isEmpty())lock=selected.lock();
            else if(idx<0)lock=tr("other");
            else if(crew>capacity)lock=tr("low_staff");
            else if(crew==0 && b.workers()==0)lock=capacity>0?tr("add_staff"):tr("no_staff");
            else if(crew==0)cta=tr("dismiss");
            else if(!edited && b.workers()>0 && !review) {
                key(222,254,279,28,tr("reassign"),false,()->review=true);
                return;
            }
        } else {
            box(g,223,227,278,1,RULE);
            if(selected.id().startsWith("supply_MATERIAL_"))
                key(222,231,279,18,tr("details"),false,()->
                        minecraft.setScreen(new LogisticsScreen(previous,LogisticsScreen.MATERIALS)));
            else {
                text(g,tr("location"),223,236,FAINT);
                end(g,view.location(),501,236,PRINT);
            }
        }
        if(view.objective()!=null && (selected.id().equals("sector") || selected.id().equals("wood"))) {
            key(222,254,279,28,selected.id().equals("sector")?tr("flag"):tr("sawmill"),true,()->{
                var map=new OperationsScreen();
                map.focusSite=view.objective();
                minecraft.setScreen(map);
            });
            return;
        }
        boolean wait=System.currentTimeMillis()<pending;
        key(222,254,279,28,wait?tr("sending"):lock.isEmpty()?cta:lock,true,
                wait || !lock.isEmpty()?null:this::order);
    }

    @Override public void render(GuiGraphics graphics,int x,int y,float delta) {
        g=graphics;input.begin(version());tip="";
        mx=(int)(x/scale)-left;my=(int)(y/scale)-top;
        box(g,0,0,width,height,0x91070e0a);
        g.pose().pushPose();g.pose().scale(scale,scale,1);g.pose().translate(left,top,0);
        box(g,3,4,W,H,0x77000000);
        panel(g,0,0,W,H,SHADE,WOOD);
        panel(g,3,3,W-6,H-6,GREEN,BRASS);
        panel(g,9,53,191,246,SHADE,OXIDE);
        for(int u:new int[]{8,W-9})for(int v:new int[]{8,H-9}) {
            badge(g,u,v,2,BRASS,WOOD);box(g,u-1,v,3,1,PRINT);
        }
        badge(g,32,28,16,SHADE,BRASS);
        g.pose().pushPose();g.pose().scale(2,2,1);
        icon(g,view.icon(),12,10,BRIGHT);
        g.pose().popPose();
        bold(g,fit(view.title(),250),58,17,SHEET);
        text(g,tr("position",view.location()),58,31,SOFT);
        end(g,fit(view.status(),173),467,17,view.online()?BRIGHT:RED);
        end(g,tr("reserve",view.reserve()),467,31,PAPER);
        key(481,16,27,24,previous==null?"×":"←",false,this::onClose);
        if(selected!=null) {list();ledger();}
        else text(g,tr("empty"),23,70,SHEET);
        String hint=previous!=null?tr("telegraph"):selected==null || selected.batch()==null?tr("close"):tr("facility_hint");
        text(g,fit(until>System.currentTimeMillis()?toast:tip.isEmpty()?hint:tip,491),17,305,until>System.currentTimeMillis()?BRIGHT:SOFT);
        focusRing(g);
        g.pose().popPose();
    }
    @Override public boolean mouseClicked(double x,double y,int button) {
        return click(x/scale-left,y/scale-top,button);
    }
    @Override protected void page(int direction) {
        first=Math.clamp(first+direction*VISIBLE,0,Math.max(0,view.entries().size()-VISIBLE));
    }
    @Override public boolean mouseScrolled(double x,double y,double horizontal,double vertical) {
        input.reset();
        first=Math.clamp(first-(int)Math.signum(vertical),0,Math.max(0,view.entries().size()-VISIBLE));
        return true;
    }
}
