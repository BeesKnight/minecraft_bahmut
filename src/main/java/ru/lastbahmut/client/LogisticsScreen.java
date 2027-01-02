package ru.lastbahmut.client;

import com.google.gson.Gson;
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
import ru.lastbahmut.economy.ProductionPlan;
import ru.lastbahmut.maps.Workstations;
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
    private static final String[] TABS={"Склады","Заявки","Обозы","Производство","Штаб","Стройматериалы"};
    private static final String[] MODES={"До нормы","Разовый","По расписанию","Веду сам"};
    private static final String[] PATHS={"Быстрее","Только мост","Через брод"};
    private static final Item[] ITEMS=Item.values();
    private static final Recipe[] RECIPES=Recipe.values();
    private static final Transport[] VEHICLES={null,Transport.PORTER,Transport.PACK_ANIMAL,Transport.HANDCART,
        Transport.WAGON,Transport.HEAVY_WAGON,Transport.SLED};
    private final Screen parent;
    private final DeskFocus controls=new DeskFocus();
    private String campaign="";
    private long revision;
    private GuiGraphics g;
    private String snapshot="",toast="",tip="";
    private SupplyView view;
    private float scale;
    private int mx,my,left,top,tab,scroll,maxScroll;
    private int store,target=1,source=-1,mode,priority=3,vehicle,guards=-1,path,capacity=2;
    private int quantity=128,minimum=64,step=16,member=-1,shipment,workers,batches,jobPriority=3,recipient,order=-1,interval=60;
    private long trip=-1,until;
    private long pending;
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
    void feedback(String response) { toast=response; until=System.currentTimeMillis()+4500; pending=0; }
    private void send(String line) { Link.command(board.revision(),line); }
    @Override public boolean isPauseScreen() { return false; }
    @Override public void onClose() { minecraft.setScreen(parent); }
    @Override public void renderBackground(GuiGraphics g,int mx,int my,float delta) {}
    @Override protected void init() {
        controls.reset();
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
            case 4 -> y==186 && member>=0?view.roster().get(member):"rear";
            default -> "materials";
        };
    }
    private void button(int x,int y,int w,String label,boolean primary,Runnable action) {
        controls.add(context(y)+"/"+label,x,y,w,19,action);
        boolean hot=hit(mx,my,x,y,w,19);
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
    private void row(int n,long id,String label,String detail,boolean chosen,Runnable action) {
        int y=91+(n-scroll)*28;
        if(!controls.row(tab+"/"+id,n,scroll,9,18,y,225,27,action))return;
        boolean hot=hit(mx,my,18,y,225,27);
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
        for (var s:view.stores()) row(n++,s.id(),label(s.id())+"  ·  "+s.used()+" / "+s.slots(),
                s.status()+"    X "+s.x()+"   Z "+s.z(),s.id()==store,()->store=s.id());
        var s=selected(store);
        heading(label(s.id())+"   "+s.used()+" / "+s.slots()+" мест  ·  "+s.status()+"  ·  Восстановлено "+s.wagons());
        text(g,"Доступно  /  в пути  /  бронь",270,102,SOFT);
        end(g,"Выберите груз",666,102,SOFT);
        for (int i=0;i<ITEMS.length;i++) {
            var k=ITEMS[i];
            int x=270+(i/9)*201,y=116+i%9*17;
            int units=s.available().getOrDefault(k,0),incoming=s.incoming().getOrDefault(k,0),held=s.held().getOrDefault(k,0);
            controls.add("item/"+k,x,y,195,16,()->choose(k));
            boolean hot=hit(mx,my,x,y,195,16);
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
        for (var o:view.orders()) row(n++,o.id(),"№"+o.id()+" · "+Logistics.name(o.item())+" → №"+o.target()+" · П"+o.priority(),
                o.status()+" · нужно "+o.need(),o.id()==order,()->order=o.id());
        var picked=view.orders().stream().filter(o->o.id()==order).findFirst().orElse(null);
        int id=picked==null?-1:picked.id();
        boolean paused=picked!=null && picked.paused();
        heading("Маршрут");
        var policies=ru.lastbahmut.economy.Freight.Policy.values();
        button(344,72,158,"Нормы · "+view.policy().title,false,view.manager()?()->
                send("request policy "+policies[(view.policy().ordinal()+1)%policies.length]):null);
        if(hit(mx,my,344,72,158,20))tip=view.policy().items.isEmpty()?"Обычные пороги заявок. Нажмите для выбора норм.":
                "Пополнять до цели · "+String.join(", ",view.policy().items.stream().map(Logistics::name).toList());
        if (mode==2) button(509,72,157,"Раз в "+interval+" с",false,()->interval=switch(interval) {
            case 15->30; case 30->60; case 60->120; case 120->300; case 300->600; default->15;
        });
        else if(picked!=null) {
            int current=picked.path().ordinal();
            var next=Logistics.Path.values()[(current+1)%PATHS.length];
            button(509,72,157,"№"+id+" · "+PATHS[current],false,view.manager()?()->
                    send("request "+next.name().toLowerCase(java.util.Locale.ROOT)+" "+id):null);
            if(hit(mx,my,509,72,157,20))tip="Путь следующего рейса заявки №"+id+" · нажмите для смены";
        }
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
        if(picked==null)text(g,"Выберите заявку слева",270,306,SOFT);
        else button(270,301,136,"Срочно · №"+id,false,view.manager() && picked.priority()!=1?
                ()->send("request urgent "+id):null);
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
        for (var t:view.trips()) row(n++,t.id(),"№"+t.id()+" · "+Logistics.vehicle(t.type())+" → №"+t.target(),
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
            row(r.ordinal(),r.ordinal(),Logistics.name(r.product)+" · "+s.workers()+" / "+r.team,
                s.status()+" · склад №"+s.recipient(),r==recipe,()->select(r));
        }
        if (recipe==null) select(RECIPES[0]);
        var job=view.production().get(recipe.ordinal());
        var d=job.detail();
        heading(Workstations.title(job.site())+"  ·  "+Logistics.name(recipe.product)+" × "+recipe.quantity);
        String clock=d.workers()>0?"осталось "+ProductionPlan.time(d.left()):"полная смена "+ProductionPlan.time(d.seconds());
        text(g,fit("Смена "+job.workers()+"/"+recipe.team+" · "+job.status(),255),270,106,PAPER);
        end(g,clock,666,106,SOFT);
        box(g,270,122,396,5,DEEP);box(g,270,122,396*job.progress()/100,5,SEA);
        int y=141;
        for (var cost:recipe.inputs().entrySet()) {
            int inStock=selected(0).available().getOrDefault(cost.getKey(),0);
            text(g,Logistics.name(cost.getKey())+" · "+(d.reserved()?"списано ":"нужно ")+cost.getValue()+
                    " / в тылу "+inStock,270,y,d.reserved() || inStock>=cost.getValue()?SOFT:RED);
            y+=13;
        }
        boolean mill=recipe==Recipe.MILL && "long".equals(board.profile());
        if(mill)text(g,fit("В тыл доставлено "+(long)d.rear()*recipe.quantity+" муки · потеряно партий "+d.lost(),395),270,y,SOFT);
        String shipment=d.trip()>0?"Обоз №"+d.trip()+(d.loaded()?" везёт в №"+d.destination():" за грузом")+
                (mill && !d.loaded() && d.eta()==0?" · ждёт помол":" · ~"+ProductionPlan.time(d.eta())):
                "Выпущено партий "+d.made()+" · в тылу "+d.rear()+" · к вывозу "+job.waiting()+" ед.";
        text(g,fit(shipment,395),270,174,GOLD);
        number(270,198,193,"Рабочих",""+workers,n->workers=Math.clamp(workers+n,0,recipe.team));
        number(470,198,196,"Получатель",label(recipient),n->recipient=cycle(recipient,n,false));
        number(270,238,193,"Партии",batches==0?"Без лимита":""+batches,n->batches=Math.clamp(batches+n,0,999));
        number(470,238,196,"Приоритет","П"+jobPriority,n->jobPriority=1+Math.floorMod(jobPriority-1+n,5));
        button(270,289,396,workers>0?"Назначить смену · партия за "+ProductionPlan.time(Math.ceilDiv(recipe.team*d.seconds(),workers)):
                "Снять смену",true,view.manager() && (workers!=0 || job.workers()!=0)?
            ()->send("store production "+recipe+" "+workers+" "+recipient+" "+batches+" "+jobPriority):null);
        hint(mill?"На мельнице или по телеграфу → Вывоз муки → Подать повозку":
                "Партия пополнит выбранный склад. После заказа штат вернётся.");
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
        var alternate=view.stores().stream().filter(s->s.id()!=0 && s.status().equals("В сети") &&
                s.available().getOrDefault(r.product,0)>0).findFirst().orElse(null);
        int shade=step.open()?SEA:SOFT;
        panel(g,x,106,216,198,PANEL,step.open()?EDGE:LINE);
        box(g,x+1,107,214,24,step.open()?SURFACE:INK);
        icon(g,workshop?"work":r==Recipe.LUMBER?"mill":"crate",x+15,118,GOLD);
        bold(g,fit(step.title(),172),x+27,114,PAPER);
        field(x,139,workshop?"Стройматериалы в тылу · "+count:
                (r==Recipe.LUMBER?"Древесина":"Камень")+" · "+count+" / "+need,enough?SEA:GOLD);
        box(g,x+11,152,194,3,DEEP);
        box(g,x+11,152,Math.min(194,194*count/need),3,enough?SEA:GOLD);
        String status,phase;
        if(d.trip()>0) {
            status="Обоз №"+d.trip()+(d.loaded()?" → склад №"+d.destination():" → за грузом");
            phase=d.eta()==0?"У ворот · ждёт выгрузки":(d.loaded()?"До склада":"До предприятия")+"  ~"+ProductionPlan.time(d.eta());
            shade=BLUE;
        } else if(!step.open()) {
            status=step.access();
            phase="Знамя    X "+step.flagX()+"    Z "+step.flagZ();
        } else if(d.waiting()>0) {
            status="К вывозу "+d.waiting()+" → №"+d.destination();
            phase=view.reserve()==0?"Нужен возница из резерва":"Обоз выедет в течение 15 с";
        } else if(d.workers()>0) {
            boolean running=job.status().startsWith("в работе");
            status=running?"Смена "+d.workers()+"/"+r.team+" · "+job.status():job.status();
            phase=(running?"Осталось ":"Смена "+d.workers()+"/"+r.team+" · ")+ProductionPlan.time(d.left())+
                    " → склад №"+job.recipient();
            if(!running)shade=GOLD;
        } else {
            status=step.lock().isEmpty()?"Готово к запуску":step.lock();
            phase="Выпуск +"+r.quantity+" → тыл №0 · "+ProductionPlan.time(d.seconds());
        }
        field(x,163,status,shade);
        field(x,177,phase,PAPER);
        String credit=d.rear()>0?"В тыл доставлено "+(long)d.rear()*r.quantity:"Выпущено "+(long)d.made()*r.quantity;
        field(x,192,credit+(d.lost()>0?" · потери "+(long)d.lost()*r.quantity:""),d.lost()>0?RED:SOFT);
        String position=d.trip()>0?"Обоз":step.open()?"Здание":"Знамя";
        int tx=d.trip()>0?d.x():step.open()?step.x():step.flagX();
        int tz=d.trip()>0?d.z():step.open()?step.z():step.flagZ();
        button(x+10,209,196,position+" на карте  "+tx+" / "+tz,false,()->focus(tx,tz,position));
        boolean waiting=System.currentTimeMillis()<pending;
        boolean canStart=view.manager() && step.lock().isEmpty() && !waiting;
        String action=!view.manager()?"Нужен интендант":waiting?"Передача…":
                !step.lock().isEmpty()?step.lock():"Заказать +"+r.quantity+" · "+r.team+" чел.";
        if(!step.open() && board.field().canOpenFront()) {
            button(x+10,234,196,"Выбрать рубеж в штабе",true,()->{
                var screen=parent instanceof OperationsScreen ops?ops:new OperationsScreen();
                screen.select(7);
                minecraft.setScreen(screen);
            });
        } else button(x+10,234,196,action,canStart,canStart?()->{
            pending=System.currentTimeMillis()+1500;
            send("store batch "+r+" "+d.made());
        }:null);
        if(!enough && alternate!=null && view.manager()) {
            int amount=alternate.available().get(r.product);
            button(x+10,258,196,"Взять со склада №"+alternate.id()+" · "+amount,false,()->{
                choose(r.product);mode=1;source=alternate.id();target=0;vehicle=0;back=null;
                quantity=Math.min(amount,need-count);minimum=quantity;guards=-1;path=0;tab=1;scroll=0;
            });
        } else button(x+10,258,196,"Изменить смену и склад",false,()->{
            select(r);tab=3;scroll=Math.max(0,r.ordinal()-4);
        });
        int coming=rear.incoming().getOrDefault(r.product,0),held=rear.held().getOrDefault(r.product,0);
        field(x,286,coming>0 || held>0?"В пути "+coming+" · бронь "+held:
                "Партия +"+r.quantity+" · "+r.team+" чел. · "+ProductionPlan.time(d.seconds()),SOFT);
    }

    private String nextStep(Balance rear) {
        var workshop=view.production().get(Recipe.WORKSHOP.ordinal());
        var made=workshop.detail();
        if(made.trip()>0 || made.waiting()>0)return "Партия готова. Дождитесь выгрузки на склад №"+made.destination()+".";
        if(made.reserved() && made.workers()==0)return "Сырьё уже списано. Возобновите работу кузницы.";
        if(made.reserved())return "Кузница получила сырьё. Дождитесь выпуска партии.";
        if(made.rear()>0 && rear.available().getOrDefault(Item.MATERIAL,0)>0)
            return "Партия принята. Материалы доступны для строительства.";
        for(var step:view.materials()) {
            var r=step.recipe();
            if(r==Recipe.WORKSHOP || rear.available().getOrDefault(r.product,0)>=Recipe.WORKSHOP.inputs().get(r.product))continue;
            var d=view.production().get(r.ordinal()).detail();
            if(d.trip()>0)return "Прикройте обоз №"+d.trip()+". Его положение можно открыть на карте.";
            if(!step.open())return step.title()+" · "+step.access()+". Место отмечено кнопкой «Знамя».";
            if(d.waiting()>0)return view.reserve()==0?"Груз готов. Освободите одного человека для обоза.":
                    "Груз готов. За ним автоматически выедет обоз.";
            if(d.workers()>0)return step.title()+" · смена назначена. После выпуска груз заберёт обоз.";
            if(d.lost()>0)return "Обоз потерян. Вывезите уцелевший груз или закажите новую партию.";
            return step.title()+" · закажите одну партию сырья для склада №0.";
        }
        return made.workers()==0?"Сырьё готово. Закажите одну партию в кузнице.":"Кузница · "+workshop.status();
    }

    private void materials() {
        var rear=selected(0);
        var made=view.production().get(Recipe.WORKSHOP.ordinal()).detail();
        bold(g,"ВЫПУСК СТРОЙМАТЕРИАЛОВ",16,71,GOLD);
        end(g,"Тыловой склад №0   ·   "+rear.status()+"   ·   "+rear.x()+" / "+rear.z(),672,71,SOFT);
        text(g,"40 древесины  +  20 камня  →  кузница  →  40 стройматериалов",17,88,PAPER);
        if(made.rear()>0)end(g,"Последняя приёмка  "+(made.lastStock()-40)+" → "+made.lastStock()+"  (+40)",672,88,SEA);
        int x=14;
        for(var step:view.materials()) { materialCard(x,step,rear);x+=224; }
        panel(g,14,311,664,40,DEEP,LINE);
        text(g,fit(nextStep(rear),478),23,319,GOLD);
        text(g,"Сырьё заберёт обоз с одним возницей. Кузница берёт запасы со склада №0.",23,334,SOFT);
        button(512,321,156,"Открыть склад №0",false,()->{tab=0;store=scroll=0;item=Item.MATERIAL;});
    }
    private void rear() {
        left("ТЫЛОВАЯ ПОСТАВКА",5);
        for (var s:Logistics.Shipment.values()) row(s.ordinal(),s.ordinal(),Logistics.title(s),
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
        controls.invalidate(); tip="";
        if (board==null || board.logistics()==null || board.logistics().isBlank()) {
            controls.reset();
            mid(g,"Снабжение недоступно · Esc",width/2,height/2,PAPER); return;
        }
        if(!campaign.equals(board.campaignId())) {
            controls.reset();
            campaign=board.campaignId();
        }
        revision=board.revision();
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
        text(g,"Резерв "+view.reserve()+"   ·   Смены "+view.production().stream().filter(s->s.workers()>0).count()+
                "   ·   "+Board.time(board.ticks()),231,12,SOFT);
        button(579,6,101,"В штаб   Esc",false,this::onClose);
        for (int i=0;i<TABS.length;i++) {
            int idx=i;
            button(13+i*112,38,106,TABS[i],i==tab,()->{tab=idx;scroll=0;});
        }
        if(tab==MATERIALS) {maxScroll=0;materials();}
        else {
            panel(g,12,64,238,285,DEEP,LINE);
            panel(g,256,64,424,285,PANEL,LINE);
            switch(tab) { case 0->stores(); case 1->orders(); case 2->trips(); case 3->production(); default->rear(); }
        }
        boolean fresh=System.currentTimeMillis()<until;
        SupplyInput.outline(g,controls);
        String note=fresh?toast:!tip.isBlank()?tip:tab==MATERIALS?"Время указано для одной партии. Доставка учитывается отдельно.":view.manager()?"Tab / Shift+Tab · выбрать     Enter / пробел · нажать     Esc · в штаб":
            "Наблюдение · запросите полномочия интенданта у командующего";
        text(g,fit(note,655),15,362,fresh?GOLD:SOFT);
        g.pose().popPose();
    }

    private void checkFrame() {
        if(board==null || revision!=board.revision() || !snapshot.equals(board.logistics())
                || !campaign.equals(board.campaignId()))controls.invalidate();
    }

    @Override public boolean keyPressed(int key,int scan,int mods) {
        checkFrame();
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
