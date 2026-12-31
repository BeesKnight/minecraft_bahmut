package ru.lastbahmut.client;

import com.google.gson.Gson;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.IntConsumer;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import ru.lastbahmut.api.Board;
import ru.lastbahmut.economy.Depot.Item;
import ru.lastbahmut.economy.Depot.Recipe;
import ru.lastbahmut.economy.Logistics;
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
    private static final String[] TABS={"Склады","Заявки","Обозы","Производство","Штаб"};
    private static final String[] MODES={"До нормы","Разовый","По расписанию","Веду сам"};
    private static final String[] PATHS={"Быстрее","Только мост","Через брод"};
    private static final Item[] ITEMS=Item.values();
    private static final Recipe[] RECIPES=Recipe.values();
    private static final Transport[] VEHICLES={null,Transport.PORTER,Transport.PACK_ANIMAL,Transport.HANDCART,
        Transport.WAGON,Transport.HEAVY_WAGON,Transport.SLED};
    private final Screen parent;
    private record Area(int x,int y,int w,int h,Runnable press) {}
    private final List<Area> areas=new ArrayList<>();
    private GuiGraphics g;
    private String snapshot="",toast="",tip="";
    private SupplyView view;
    private float scale;
    private int mx,my,left,top,tab,scroll,maxScroll;
    private int store,target=1,source=-1,mode,priority=3,vehicle,guards=-1,path,capacity=2;
    private int quantity=128,minimum=64,step=16,member=-1,shipment,workers,batches,jobPriority=3,recipient,order=-1,interval=60;
    private long trip=-1,until;
    private Item item=Item.ARROWS,back;
    private Recipe recipe;

    LogisticsScreen(Screen parent) {
        super(Component.literal("Штаб снабжения"));
        this.parent=parent;
    }
    LogisticsScreen(Screen parent,int page) {
        this(parent);
        tab=Math.clamp(page,0,TABS.length-1);
    }
    void feedback(String response) { toast=response; until=System.currentTimeMillis()+4500; }
    private void send(String line) { Link.command(board.revision(),line); }
    @Override public boolean isPauseScreen() { return false; }
    @Override public void onClose() { minecraft.setScreen(parent); }
    @Override public void renderBackground(GuiGraphics g,int mx,int my,float delta) {}
    @Override protected void init() {
        double unit=minecraft.getWindow().getGuiScale();
        scale=(float)Math.min(Math.max(1,Math.floor(Math.min(width*unit/W,height*unit/H)))/unit,
                Math.min(width/(double)W,height/(double)H));
        left=Math.round((width/scale-W)*.5f);
        top=Math.round((height/scale-H)*.5f);
    }

    private boolean area(int x,int y,int w,int h,Runnable action) {
        if (action!=null) areas.add(new Area(x,y,w,h,action));
        return hit(mx,my,x,y,w,h);
    }
    private void button(int x,int y,int w,String label,boolean primary,Runnable action) {
        boolean hot=area(x,y,w,19,action);
        panel(g,x,y,w,19,action==null?INK:hot?HOVER:primary?0xff40583b:SURFACE,
                action==null?LINE:hot?GOLD:primary?SEA:EDGE);
        mid(g,fit(label,w-8),x+w/2,y+6,action==null?SOFT:primary?SEA:PAPER);
        if (hot && len(label)>w-8) tip=label;
    }
    private void number(int x,int y,int w,String label,String value,IntConsumer change) {
        text(g,label,x,y,SOFT);
        button(x,y+12,21,"−",false,()->change.accept(-1));
        panel(g,x+21,y+12,w-42,19,DEEP,LINE);
        mid(g,fit(value,w-48),x+w/2,y+18,PAPER);
        if (hit(mx,my,x+21,y+12,w-42,19)) tip=label+" · "+value;
        button(x+w-21,y+12,21,"+",false,()->change.accept(1));
    }
    private void left(String title,int size) {
        text(g,title,24,76,GOLD);
        end(g,size==0?"—":(scroll+1)+"–"+Math.min(size,scroll+9)+" / "+size,240,76,SOFT);
        maxScroll=Math.max(0,size-9);
        scroll=Math.min(scroll,maxScroll);
        if (maxScroll>0) box(g,246,92+(scroll*219/maxScroll),2,30,SEA);
    }
    private void row(int n,String label,String detail,boolean chosen,Runnable action) {
        if (n<scroll || n>=scroll+9) return;
        int y=91+(n-scroll)*28;
        boolean hot=area(18,y,225,27,action);
        box(g,18,y,225,27,hot?HOVER:chosen?SURFACE:INK);
        if (chosen) box(g,18,y,2,27,GOLD);
        text(g,fit(label,207),26,y+4,chosen?GOLD:PAPER);
        text(g,fit(detail,207),26,y+15,SOFT);
        if (hot) tip=label+" · "+detail;
    }
    private void heading(String label) {
        bold(g,fit(label,393),270,78,PAPER);
        box(g,270,94,396,1,LINE);
    }
    private void hint(String text) { text(g,fit(text,395),270,331,SOFT); }
    private Balance selected(int id) {
        for (var s:view.stores()) if (s.id()==id) return s;
        return view.stores().getFirst();
    }
    private int cycle(int id,int delta,boolean automatic) {
        var list=view.stores();
        int n=list.size()+(automatic?1:0),i=0;
        while (i<list.size() && list.get(i).id()!=id) i++;
        i=Math.floorMod(i+delta,n);
        return i==list.size()?-1:list.get(i).id();
    }
    private static String label(int id) { return id<0?"Автовыбор":"Склад №"+id; }
    private void choose(Item chosen) { item=chosen; quantity=Logistics.units(item); minimum=Math.max(1,quantity/2); }
    private void select(Recipe chosen) {
        var s=view.production().get(chosen.ordinal());
        recipe=chosen; workers=s.workers(); recipient=s.recipient(); batches=s.limit(); jobPriority=s.priority();
    }
    private void stores() {
        left("СКЛАДЫ  /  МЕСТА",view.stores().size());
        int n=0;
        for (var s:view.stores()) row(n++,label(s.id())+"  ·  "+s.used()+" / "+s.slots(),
                s.status()+"    X "+s.x()+"   Z "+s.z(),s.id()==store,()->store=s.id());
        var s=selected(store);
        heading(label(s.id())+"   "+s.used()+" / "+s.slots()+" мест  ·  "+s.status()+"  ·  Восстановлено "+s.wagons());
        text(g,"Доступно  /  в пути  /  бронь",270,102,SOFT);
        end(g,"Выберите груз",666,102,SOFT);
        for (int i=0;i<ITEMS.length;i++) {
            var k=ITEMS[i];
            int x=270+(i/9)*201,y=116+i%9*17;
            int units=s.available().getOrDefault(k,0),incoming=s.incoming().getOrDefault(k,0),held=s.held().getOrDefault(k,0);
            boolean hot=area(x,y,195,16,()->choose(k));
            box(g,x,y,195,16,hot?HOVER:k==item?SURFACE:INK);
            text(g,fit(Logistics.name(k),98),x+4,y+4,k==item?GOLD:units>0?PAPER:SOFT);
            end(g,units+" / "+incoming+" / "+held,x+191,y+4,incoming>0?SEA:units>0?PAPER:SOFT);
            if (hot) tip=Logistics.name(k)+" · "+Logistics.units(k)+" ед. в ящике";
        }
        button(270,274,192,"Получить · "+Logistics.name(item),true,()->send("store issue "+s.id()+" "+item));
        button(469,274,197,"Оформить заявку",false,view.manager()?()->{
            target=s.id(); source=-1; mode=0; tab=1; scroll=0;
        }:null);
        int size=Logistics.CAPACITIES.get(capacity);
        button(270,300,120,"Мест · "+size,false,()->capacity=(capacity+1)%5);
        button(397,300,269,"Открыть склад · "+List.of(80,40,20,6,2).get(capacity)+" строймат.",false,
                ()->send("store create "+size));
        hint("Выдача в радиусе 8 блоков. Новый склад в трёх блоках перед вами.");
    }
    private void orders() {
        left("ЗАЯВКИ  /  МАРШРУТЫ",view.orders().size());
        int n=0;
        for (var o:view.orders()) row(n++,"№"+o.id()+" · "+Logistics.name(o.item())+" → №"+o.target()+" · П"+o.priority(),
                o.status()+" · нужно "+o.need(),o.id()==order,()->order=o.id());
        var picked=view.orders().stream().filter(o->o.id()==order).findFirst().orElse(null);
        int id=picked==null?-1:picked.id();
        boolean paused=picked!=null && picked.paused();
        heading("Новый маршрут");
        if (mode==2) button(509,72,157,"Раз в "+interval+" с",false,()->interval=switch(interval) {
            case 15->30; case 30->60; case 60->120; case 120->300; case 300->600; default->15;
        });
        number(270,102,185,"Режим",MODES[mode],d->{
            mode=Math.floorMod(mode+d,4);
            if (mode!=0 && source<0) source=target==0?1:0;
        });
        number(468,102,198,"Груз",Logistics.name(item),d->choose(ITEMS[Math.floorMod(item.ordinal()+d,ITEMS.length)]));
        number(270,139,185,"Отправитель",label(source),d->source=cycle(source,d,mode==0));
        number(468,139,198,"Получатель",label(target),d->target=cycle(target,d,false));
        number(270,176,120,mode==0?"Цель, ед.":"Груз, ед.",""+quantity,d->{
            quantity=Math.clamp(quantity+d*step,1,128000); minimum=Math.min(quantity,minimum);
        });
        if (mode==0) number(399,176,122,"Минимум",""+minimum,d->minimum=Math.clamp(minimum+d*step,1,quantity));
        else number(399,176,122,"Путь",PATHS[path],d->path=Math.floorMod(path+d,3));
        number(530,176,136,"Приоритет","П"+priority,d->priority=1+Math.floorMod(priority-1+d,5));
        number(270,213,185,"Транспорт",Logistics.vehicle(VEHICLES[vehicle]),d->vehicle=Math.floorMod(vehicle+d,VEHICLES.length));
        number(468,213,198,"Охрана",guards<0?"Автовыбор":""+guards,d->guards=Math.floorMod(guards+1+d,5)-1);
        if (mode!=0) number(270,250,185,"Обратный груз",back==null?"Порожняком":Logistics.name(back),d->{
            int i=Math.floorMod((back==null?0:back.ordinal()+1)+d,ITEMS.length+1); back=i==0?null:ITEMS[i-1];
        });
        else {
            text(g,"В пути  ·  "+selected(target).incoming().getOrDefault(item,0),270,253,SEA);
            text(g,"Запас  ·  "+selected(target).available().getOrDefault(item,0),270,268,SOFT);
        }
        button(468,262,92,"Шаг "+step,false,()->step=switch(step){case 1->4;case 4->16;case 16->64;default->1;});
        button(565,262,101,"Создать",true,view.manager()?this::request:null);
        box(g,270,292,396,1,LINE);
        text(g,picked==null?"Выберите заявку слева":"Заявка №"+id,270,306,picked==null?SOFT:GOLD);
        button(412,301,125,paused?"Возобновить":"Остановить",false,picked!=null && view.manager()?
                ()->send("request "+(paused?"resume ":"pause ")+id):null);
        button(544,301,122,"Отменить",false,picked!=null && view.manager()?()->send("request cancel "+id):null);
        hint(picked==null?"П1 отправляется первым. Ручной рейс следует за вами.":picked.status()+
            " · нужно "+picked.need()+" · в пути "+picked.incoming()+" · цель "+picked.goal());
    }
    private void request() {
        String prefix=switch(mode) { case 0->"request add"; case 1->"route once"; case 2->"route regular"; default->"route lead"; };
        send(prefix+" "+(source<0?"auto":source)+" "+target+" "+item+" "+minimum+" "+quantity+" "+priority+" "+
            (vehicle==0?"auto":VEHICLES[vehicle])+" "+(guards<0?"auto":guards)+
            (mode==0?"":" "+Logistics.Path.values()[path]+" "+(back==null?"none":back)+" "+interval));
    }
    private void trips() {
        left("В ПУТИ",view.trips().size());
        number(270,289,193,"Склад с ремкомплектом",label(store),d->store=cycle(store,d,false));
        button(470,301,196,"Восстановить повозку",false,view.manager()?()->send("route refit "+store):null);
        hint(view.vehicle());
        int n=0;
        for (var t:view.trips()) row(n++,"№"+t.id()+" · "+Logistics.vehicle(t.type())+" → №"+t.target(),
            t.label(),trip==t.id(),()->trip=t.id());
        var t=view.trips().stream().filter(v->trip==v.id()).findFirst().orElse(null);
        if (t==null) {
            heading("Управление обозом");
            text(g,"Выберите активный рейс слева или создайте заявку.",270,120,SOFT);
            button(270,146,190,"Открыть заявки",true,()->{tab=1;scroll=0;});
            return;
        }
        heading("Обоз №"+t.id()+" · "+Logistics.vehicle(t.type()));
        text(g,label(t.source())+"   →   "+label(t.target()),270,109,GOLD);
        text(g,t.label(),270,127,PAPER);
        text(g,"Мест "+t.boxes()+"/"+t.type().slots()+"   ·   Экипаж "+t.crew()+"   ·   X "+t.x()+"   Z "+t.z(),270,146,SOFT);
        button(270,171,193,t.paused()?"Продолжить":"Остановить",true,view.manager()?
            ()->send("route "+(t.paused()?"resume ":"pause ")+t.id()):null);
        button(470,171,196,"Автопилот",false,view.manager()?()->send("route auto "+t.id()):null);
        number(270,207,193,"Новый получатель",label(target),d->target=cycle(target,d,false));
        button(470,219,196,"Перенаправить",false,view.manager()?()->send("route redirect "+t.id()+" "+target):null);
        button(270,260,396,"Вернуть груз отправителю",false,view.manager()?()->send("route recall "+t.id()):null);
    }
    private void production() {
        left("ПРЕДПРИЯТИЯ",RECIPES.length);
        for (var s:view.production()) {
            var r=s.recipe();
            row(r.ordinal(),Logistics.name(r.product)+" · "+s.workers()+" / "+r.team,
                s.status()+" · склад №"+s.recipient(),r==recipe,()->select(r));
        }
        if (recipe==null) select(RECIPES[0]);
        var job=view.production().get(recipe.ordinal());
        heading(Logistics.name(recipe.product)+" · "+recipe.quantity+" ед. за 10 мин");
        text(g,"Смена · "+job.workers()+"/"+recipe.team+"    "+job.status(),270,106,PAPER);
        box(g,270,122,396,5,DEEP);box(g,270,122,396*job.progress()/100,5,SEA);
        int y=141;
        for (var cost:recipe.inputs().entrySet()) {
            int inStock=selected(0).available().getOrDefault(cost.getKey(),0);
            text(g,Logistics.name(cost.getKey())+" · нужно "+cost.getValue()+" / в тылу "+inStock,270,y,inStock>=cost.getValue()?SOFT:RED);
            y+=13;
        }
        text(g,"Готово партий "+job.completed()+"   ·   ждёт вывоза "+job.waiting()+" ед.",270,174,GOLD);
        number(270,198,193,"Рабочих",""+workers,d->workers=Math.clamp(workers+d,0,recipe.team));
        number(470,198,196,"Получатель",label(recipient),d->recipient=cycle(recipient,d,false));
        number(270,238,193,"Партии",batches==0?"Без лимита":""+batches,d->batches=Math.clamp(batches+d,0,999));
        number(470,238,196,"Приоритет","П"+jobPriority,d->jobPriority=1+Math.floorMod(jobPriority-1+d,5));
        button(270,289,396,"Назначить смену и начать заказ",true,view.manager()?
            ()->send("store production "+recipe+" "+workers+" "+recipient+" "+batches+" "+jobPriority):null);
        hint("Нулевая смена остановит работу. После последней партии штат вернётся.");
    }
    private void rear() {
        left("ТЫЛОВАЯ ПОСТАВКА",5);
        for (var s:Logistics.Shipment.values()) row(s.ordinal(),Logistics.title(s),
            view.shipment()==s?"Подтверждена":"Выбрать состав",shipment==s.ordinal(),()->shipment=s.ordinal());
        var selected=Logistics.Shipment.values()[shipment];
        heading("Следующий въезд  ·  "+Board.time((board.ticks()/36000+1)*36000));
        Map<Item,Integer> goods=view.shipment()==selected?view.goods():Logistics.supplies(selected,view.players());
        int y=106;
        for (var k:ITEMS) if (goods.containsKey(k)) {
            text(g,Logistics.name(k),270,y,SOFT);end(g,""+goods.get(k),421,y,PAPER);y+=15;
        }
        text(g,"Мест · "+Logistics.slots(goods),270,231,GOLD);
        text(g,"Интендант",465,105,SOFT);
        text(g,fit(view.quartermaster(),195),465,120,PAPER);
        number(465,143,201,"Кандидат",member<0?"Снять":view.roster().get(member),d->
            member=Math.floorMod(member+1+d,view.roster().size()+1)-1);
        button(465,186,201,"Подтвердить",false,view.commander()?()->send("quartermaster "+
                (member<0?"off":view.roster().get(member))):null);
        text(g,"Принята · "+Logistics.title(view.shipment()),270,255,SEA);
        button(270,284,396,"Запросить через штаб · "+Logistics.title(selected),true,view.manager()?
                ()->send("shipment "+selected):null);
        hint(view.bonus()?"Бонус сводки · дополнительные пайки и материалы.":"Для изменения поставки подойдите к действующему штабу.");
    }

    @Override public void render(GuiGraphics graphics,int x,int y,float delta) {
        g=graphics;
        box(g,0,0,width,height,0xda071014);
        areas.clear(); tip="";
        if (board==null || board.logistics()==null || board.logistics().isBlank()) {
            mid(g,"Снабжение недоступно · Esc",width/2,height/2,PAPER); return;
        }
        if (!snapshot.equals(board.logistics())) {
            snapshot=board.logistics(); view=JSON.fromJson(snapshot,SupplyView.class);
            if (member>=view.roster().size()) member=-1;
            if (view.orders().size()==1 && order<0) order=view.orders().getFirst().id();
            if (view.trips().size()==1 && trip<0) trip=view.trips().getFirst().id();
        }
        mx=(int)(x/scale)-left; my=(int)(y/scale)-top;
        g.pose().pushPose();
        g.pose().scale(scale,scale,1);
        g.pose().translate(left,top,0);
        brass(g,0,0,W,H);
        box(g,1,1,W-2,30,DEEP);
        icon(g,"crate",20,16,GOLD);
        bold(g,"СЛУЖБА СНАБЖЕНИЯ",34,12,PAPER);
        text(g,"Резерв "+view.reserve()+"   ·   В пути "+view.trips().size()+"   ·   "+Board.time(board.ticks()),231,12,SOFT);
        button(579,6,101,"В штаб   Esc",false,this::onClose);
        for (int i=0;i<TABS.length;i++) {
            int idx=i;
            button(13+i*134,38,130,TABS[i],i==tab,()->{tab=idx;scroll=0;});
        }
        panel(g,12,64,238,285,DEEP,LINE);
        panel(g,256,64,424,285,PANEL,LINE);
        switch(tab) { case 0->stores(); case 1->orders(); case 2->trips(); case 3->production(); default->rear(); }
        boolean fresh=System.currentTimeMillis()<until;
        String note=fresh?toast:!tip.isBlank()?tip:view.manager()?"Приказы доступны · прокрутите список колёсиком":
            "Наблюдение · запросите полномочия интенданта у командующего";
        text(g,fit(note,655),15,362,fresh?GOLD:SOFT);
        g.pose().popPose();
    }
    @Override public boolean mouseClicked(double x,double y,int button) {
        if (button!=0) return false;
        for (var a:areas) if (hit(x/scale-left,y/scale-top,a.x,a.y,a.w,a.h)) {
            a.press.run(); return true;
        }
        return false;
    }
    @Override public boolean mouseScrolled(double x,double y,double horizontal,double vertical) {
        scroll=Math.clamp(scroll-(int)Math.signum(vertical),0,maxScroll);
        return true;
    }
}
