package ru.lastbahmut.client;

import net.minecraft.client.gui.GuiGraphics;
import ru.lastbahmut.api.Board;
import ru.lastbahmut.engineering.Blueprint.Kind;
import java.util.List;
import net.minecraft.network.chat.Component;
import static ru.lastbahmut.client.Ink.*;
import static ru.lastbahmut.client.FrontClient.board;

final class CommandPanel {
    private static final String[] MAPS={"mill","blitz","normal","long"};
    private static final String[] SIZES={"288 × 480","500 × 600","500 × 1200","500 × 2000"};
    private static final String[] SCENES={"Учения","Перекрытие","Обрыв моста","Оборона"};
    private static final String[] VARIANTS={"normal","close-entry","break-bridge","raid"};
    private static final String[] JOBS={"farm","mill","bakery","lumber","quarry","coal","iron","smelter","workshop","smith","arrows","reinforced"};
    private static final String[] NAMES={"Ферма","Мельница","Пекарня","Лесопилка","Карьер","Уголь","Рудник","Печь","Мастерская","Кузница","Стрелы","Усиление"};
    private static final int[] MAX={6,3,3,4,6,6,8,4,4,4,4,4};
    private static final String[] CHANS={"all","hq","intel","supply","engineer","guns","west","center","east","sos"};
    private static final String[] CHANNELS={"Общий","Штаб","Разведка","Снабжение","Инженеры","Артиллерия","Запад","Центр","Восток","Бедствие"};
    private final OperationsScreen screen;
    String profile="mill";
    int squad,limit;
    private int scenario,difficulty=1,job,size=3;
    private boolean mobs;
    private int x,y,w,start,bottom;
    private GuiGraphics g;
    private static final int DEFAULT=0, ACTIVE=1, PRIMARY=2, DANGER=3, LOCKED=4;
    CommandPanel(OperationsScreen screen){this.screen=screen;}
    private void send(String s){screen.send(s);}
    private void label(String s,int color) {
        text(g,fit(s,w-3),x,y,color);
        if(len(s)>w-3 && screen.hot(x,y,w,12) && screen.my>start && screen.my<bottom)screen.tooltip(s);
        y+=13;
    }
    private void wrap(String s,int color) {
        if(s.isBlank())return;
        for(var line:FONT.split(Component.literal(s),w-4)) {
            g.drawString(FONT,line,x,y,color,false);y+=11;
        }
        y+=3;
    }
    private void key(String s){
        y+=5;
        text(g,s,x,y,GOLD);
        box(g,x+len(s)+8,y+4,w-len(s)-8,1,LINE);
        y+=15;
    }
    private void progress(int value,int total,int color) {
        box(g,x,y,w,4,LINE);
        box(g,x,y,w*Math.clamp(value,0,total)/total,4,color);
        y+=9;
    }
    private void line(String left,String right,int color) {
        text(g,fit(left,w-len(right)-8),x,y,PAPER);
        end(g,right,x+w,y,color);y+=14;
    }
    private void tile(int i,int n,String name,int type,Runnable click) {
        int u=x+(w+4)*i/n, tw=x+(w+4)*(i+1)/n-4-u;
        boolean over=false;
        if(y>=start && y+20<=bottom && type!=LOCKED)over=screen.area(u,y,tw,20,len(name)>tw-8?name:"",click);
        int bg=switch(type){
            case PRIMARY -> over?0xffffda96:GOLD;
            case ACTIVE -> over?0xff35564f:0xff25473f;
            case DANGER -> over?0xff703832:0xff3d2929;
            case LOCKED -> INK;
            default -> over?HOVER:SURFACE;
        };
        int ink=switch(type){case PRIMARY->DEEP;case ACTIVE->SEA;case DANGER->RED;case LOCKED->EDGE;default->over?GOLD:PAPER;};
        int border=switch(type){case PRIMARY->bg;case ACTIVE->0xff618f82;case DANGER->0xff875249;default->over?GOLD:LINE;};
        panel(g,u,y,tw,20,bg,border);
        mid(g,fit(name,tw-7),u+tw/2,y+6,ink);
        if(i==n-1)y+=24;
    }
    private void cmd(int i,int n,String name,String command){
        tile(i,n,name,DEFAULT,()->send(command));
    }
    private void primary(String name,String command){
        tile(0,1,name,PRIMARY,()->send(command));
    }
    private void counter(String title,int number,Runnable less,Runnable more){
        tile(0,5,"-",DEFAULT,less);
        mid(g,title+"   "+number,x+w/2,y+6,PAPER);
        tile(4,5,"+",DEFAULT,more);
    }
    void render(GuiGraphics graphics,int left,int top,int width,int end,float scale){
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
        String title=empty?"Новая операция":building?"Развёртывание":lobby||!board.member()?"Сбор отряда":pages.get(screen.tab);
        String symbol=switch(title){
            case "Снабжение","Груз"->"crate"; case "Эвакуация","Маршрут"->"wagon";
            case "Медицина"->"care"; case "Связь"->"radio"; case "Работы"->"work";
            case "Разведка"->"intel";case "Журнал"->"paper";default->"squad";
        };
        icon(g,symbol,x+5,top+12,GOLD);
        bold(g,title,x+18,top+8,PAPER);
        if(board.member()) {
            int channel=List.of(CHANS).indexOf(board.radio());
            String name=channel<0?board.radio():CHANNELS[channel];
            icon(g,"radio",x+w-len(name)-11,top+12,SEA);
            end(g,name,x+w,top+8,SEA);
        }
        clip(g,left+1,start,width-2,bottom-start,scale);
        y=start+2-screen.scroll;
        if(empty)create();
        else if(building){
            label(board.detail(),PAPER);
            label(board.headline(),GOLD);
            var pct=java.util.regex.Pattern.compile("(\\d+)%").matcher(board.headline());
            if(pct.find())progress(Integer.parseInt(pct.group(1)),100,SEA);
            wrap(board.advice(),SOFT);
            cmd(0,1,"Обновить","view");
        } else if(!board.member() || lobby)lobby(ended);
        else if(title.equals("Журнал")) journal();
        else if(ended) results(mill);
        else switch(title) {
            case "Эвакуация"->evacuate();
            case "Груз"->cargo();
            case "Маршрут"->road();
            case "Связь"->radio();
            case "Работы"->work();
            case "Снабжение"->supply();
            case "Разведка"->intel();
            case "Медицина"->medics();
            default ->squads();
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
    private void create(){
        if(!board.leader()){
            wrap(board.detail(),PAPER);wrap(board.advice(),SOFT);
            cmd(0,1,"Обновить","view");return;
        }
        key("Карта");
        for(int i=0;i<4;i++){
            int k=i;boolean on=MAPS[i].equals(profile);
            boolean over=y>=start && y+21<=bottom && screen.area(x,y,w,21,"",()->profile=MAPS[k]);
            box(g,x,y,w,21,over?HOVER:on?0xff27423f:SURFACE);
            if(on)box(g,x,y,3,21,SEA);
            icon(g,i==0?"mill":"flag",x+13,y+10,on?SEA:SOFT);
            text(g,Board.title(MAPS[i]),x+25,y+6,on?PAPER:SOFT);
            end(g,SIZES[i],x+w-7,y+6,on?SEA:SOFT);
            y+=24;
        }
        boolean mill=profile.equals("mill");
        key(mill?"Условия эвакуации":"Сложность");
        for(int i=0;i<4;i++) {
            int k=i;
            tile(i%2,2,mill?SCENES[i]:Board.DIFFICULTIES.get(i),(mill?scenario:difficulty)==i?ACTIVE:DEFAULT,
                    ()->{if(mill)scenario=k;else difficulty=k;});
        }
        if(mill){
            tile(0,2,"Люди",!mobs?ACTIVE:DEFAULT,()->mobs=false);
            tile(1,2,"Мобы",mobs?ACTIVE:DEFAULT,()->mobs=true);
        }
        primary("Создать  ·  "+Board.title(profile),"create "+profile+" "+
                (mill?VARIANTS[scenario]+(mobs?" mobs":""):difficulty));
        y+=3;
        wrap(mill?switch(scenario){
            case 1->"На 40-й секунде закроется въезд. Обозу понадобится объезд.";
            case 2->"На 40-й секунде рухнет мост. Успейте вывезти раненых за 3 минуты.";
            case 3->"Защитите погрузку и удержите дорогу до выхода обоза.";
            default->"Вывезите шестерых раненых, ящики и орудие на двух повозках.";
        }:"Захватите три магнетита в крепости противника. На подготовку "+
                (profile.equals("blitz")?10:profile.equals("normal")?15:20)+" мин.",SOFT);
        wrap("Одна карта на сохранение.",GOLD);
    }
    private void lobby(boolean ended){
        label(board.detail(),PAPER);progress(board.readyCount(),Math.max(1,board.players()),SEA);
        if(!board.rows().isEmpty())wrap(board.rows().getFirst(),SOFT);
        if(!board.member()){
            if(!ended)primary("Вступить в отряд","join");
            else label("Партия завершена",GOLD);
        } else {
            key("Снаряжение");
            for(int i=0;i<9;i++){
                String kit=Board.KITS.get(i);
                tile(i%3,3,Board.ROLES.get(i),board.kit().equals(kit)?ACTIVE:DEFAULT,()->send("kit "+kit));
            }
            tile(0,board.leader()?2:1,board.ready()?"Снять готовность":"Готов",board.ready()?ACTIVE:PRIMARY,
                    ()->send(board.ready()?"ready no":"ready yes"));
            if(board.leader())tile(1,2,"Начать",board.players()==board.readyCount()?PRIMARY:LOCKED,()->send("start"));
        }
        key("Участники");
        for(int i=1;i<board.rows().size();i++) label(board.rows().get(i),board.rows().get(i).startsWith("✓")?SEA:SOFT);
    }
    private void evacuate(){
        label(board.headline(),GOLD);
        label(board.detail(),SOFT);
        for(var cart:board.field().wagons()){
            y+=4;
            int k=cart.used();
            box(g,x,y,w,41,SURFACE);
            box(g,x,y,2,41,cart.detour()?GOLD:SEA);
            icon(g,"wagon",x+12,y+10,cart.detour()?GOLD:SEA);
            text(g,cart.id()+"   "+cart.stage(),x+23,y+6,PAPER);
            end(g,k+" / 20",x+w-7,y+6,SEA);
            text(g,"Раненых "+cart.wounded()+"   Ящиков "+cart.boxes()+(cart.gun()?"   Орудие":""),x+8,y+20,SOFT);
            for(int i=0;i<20;i++) {
                int a=(w-14)*i/20,b=(w-14)*(i+1)/20;
                box(g,x+7+a,y+33,b-a-1,3,i<k?GOLD:EDGE);
            }
            y+=43;
        }
        y+=6;
        for(int i=2;i<board.rows().size();i++)label(board.rows().get(i),PAPER);
        progress((int)board.ticks(),3600,board.ticks()>3000?RED:GOLD);
        if(board.leader()) {
            cmd(0,2,"Выход A","send A");cmd(1,2,"Выход B","send B");
            cmd(0,2,"Стоп погрузки","cancel");cmd(1,2,"Продолжить","resume");
            tile(0,1,"Срочный выход",DANGER,()->send("urgent"));
        }
        wrap(board.advice(),SOFT);
    }
    private void cargo(){
        label(board.detail(),PAPER);
        if(board.leader()){
            key("Загрузить в первую очередь");
            cmd(0,2,"Лекарства","priority medicine");cmd(1,2,"Снаряды","priority shells");
            cmd(0,2,"Пайки","priority rations");cmd(1,2,"Камень","priority stone");
            key("Место под ящики");
            counter("Ящиков",limit,()->limit=Math.max(0,limit-1),()->limit=Math.min(20,limit+1));
            primary("Применить лимит","limit "+limit);
        }
        wrap("В двух повозках 40 мест. Носилки занимают два места, орудие восемь.",SOFT);
        for(var c:board.field().wagons())line("Повозка "+c.id(),"Свободно  "+(20-c.used()),SEA);
    }
    private void road(){
        label(board.detail(),PAPER);
        for(var c:board.field().wagons())line(c.id()+"  "+(c.detour()?"Объезд":"Прямой путь"),c.eta()<0?"—":Board.time(c.eta()),SEA);
        key("Хронометраж");
        for(var s:board.ledger())label(s,SOFT);
        if(!board.leader())return;
        key("Управление");
        cmd(0,2,"Прикрытие","cover");cmd(1,2,"Связь","link");
        cmd(0,2,"Перекрыть","close-entry");cmd(1,2,"Сломать мост","break");
        cmd(0,2,"Ремонт","repair");cmd(1,2,"Сохранить","save");
    }

    private void squads(){
        label(board.headline(),GOLD);
        label(board.detail(),PAPER);
        if(!board.rows().isEmpty())label(board.rows().getFirst(),SOFT);
        if(squad>board.squads().size())squad=0;
        long id=squad==0?0:board.squads().get(squad-1);
        String selected=id==0?"Все отряды":"Отряд "+id;
        key("Командование");
        tile(0,2,selected+"  ›",ACTIVE,()->squad=(squad+1)%(board.squads().size()+1));
        tile(1,2,"Нанять  "+size,PRIMARY,()->send("recruit "+size));
        for(int i=0;i<OrderWheel.ORDERS.size();i++){
            var order=OrderWheel.ORDERS.get(i);
            tile(i%2,2,order.label(),board.squads().isEmpty()?LOCKED:DEFAULT,()->send(order.command(id,screen.target())));
        }
        if(board.squads().isEmpty())wrap("Наймите бойцов. Выберите рубеж на карте и отдайте приказ.",SOFT);
        else if(id!=0) {
            key("Состояние отряда");
            for(var row:board.field().squads().getOrDefault(id,List.of()))label(row,SOFT);
        } else wrap("Общий приказ действует на ваши отряды. Нажмите «Все отряды», чтобы выбрать один.",SOFT);
        counter("Набор",size,()->size=Math.max(3,size-1),()->size=Math.min(16,size+1));
        if(id!=0) {
            key("Порядок отхода");
            cmd(0,3,"Беречь","order "+id+" cautious "+screen.target());
            cmd(1,3,"Обычно","order "+id+" balanced "+screen.target());
            cmd(2,3,"Стоять","order "+id+" laststand "+screen.target());
            tile(0,1,"Распустить у казармы",DANGER,()->send("disband "+id));
        }
    }
    int page;
    private int ammo,shots=1,delay,entry;
    private static final String[] TOOLS={"Окоп","Траншея","Перекрытие","Бруствер","Бункер","Бункер XL","Склад","Орудие"};
    private static final Kind[] TYPES={Kind.TRENCH,Kind.DITCH,Kind.ROOF,Kind.WALL,Kind.BUNKER,Kind.FORT,Kind.STORE,Kind.GUN};
    private static final String[] SHELLS={"he","siege","smoke"};
    private void work(){
        String[] pages={"Чертёж","Бригада","Огонь"};
        for(int i=0;i<pages.length;i++){
            int tab=i;
            tile(i,3,pages[i],page==i?ACTIVE:DEFAULT,()->{page=tab;screen.scroll=0;if(tab==2 && screen.map.draft.gun()!=null)screen.map.draft.focusGun(screen.map.draft.gun());});
        }
        var state=board.field().workshop();
        var draft=screen.map.draft;
        if(page==2){
            var gun=draft.gun();
            if(gun==null)wrap("Постройте орудие на вкладке «Чертёж».",GOLD);
            else {
                var p=gun.plan();
                tile(0,1,"Батарея №"+gun.id()+"   ·   "+p.x()+" / "+p.z()+"    ›",ACTIVE,draft::nextGun);
                line(gun.staffed()?"Расчёт на месте":"Нужен расчёт","Снаряды "+gun.ammo()+" / 6",gun.staffed()?SEA:GOLD);
                if(gun.ready()>board.ticks())label("Перезарядка · "+Board.time(gun.ready()-board.ticks()),GOLD);
            }
            key("Боеприпасы");
            String[] types={"Фугас","Осадный","Дым"};
            for(int i=0;i<3;i++) {
                int type=i;
                tile(i,3,types[i],ammo==i?ACTIVE:DEFAULT,()->ammo=type);
            }
            counter("Выстрелов",shots,()->shots=Math.max(1,shots-1),()->shots=Math.min(6,shots+1));
            counter("Задержка, с",delay,()->delay=Math.max(0,delay-5),()->delay=Math.min(300,delay+5));
            boolean point=screen.map.tx>=0;
            String reason=gun==null?"Нет орудий":!point?"Укажите цель на карте":state.preparation()?"Идёт подготовка":
                    shots>gun.ammo()?"Недостаточно снарядов":draft.range(gun,screen.map.tx,screen.map.tz);
            if(gun!=null && !point)wrap("Выберите точку между красной и золотой дугами. Сектор ±60°.",GOLD);
            if(gun!=null && !gun.staffed())wrap("Встаньте в 6 блоках от орудия или подведите двух бойцов.",GOLD);
            if(gun!=null && point)line("До цели",Math.round(Math.hypot(gun.plan().x()-screen.map.tx,
                    gun.plan().z()-screen.map.tz))+" бл.",PAPER);
            tile(0,1,reason.isEmpty()?"Огонь   ·   "+screen.target():reason,reason.isEmpty()?DANGER:LOCKED,
                    ()->send("fire "+screen.target()+" "+SHELLS[ammo]+" "+shots+" "+delay+" "+gun.id()));
            cmd(0,2,"Отмена огня","fire cancel");cmd(1,2,"Ремонт карты","fire clear");
            key("Огневые задачи");
            for(String s:state.battery())wrap(s,SOFT);
            wrap("Дальность 40–240 блоков. Дальняя цель требует свежих разведданных. Перезарядка 12 с.",SOFT);
            return;
        }
        if(page==1){
            line("Строители  "+state.crew()+" / 6","Резерв  "+state.reserve(),SEA);
            tile(0,2,"Отозвать",state.canPlan() && state.crew()>0?DEFAULT:LOCKED,()->send("works crew "+(state.crew()-1)));
            tile(1,2,"Назначить",state.canPlan() && state.reserve()>0 && state.crew()<6?PRIMARY:LOCKED,
                    ()->send("works crew "+(state.crew()+1)));
            cmd(0,2,"Помочь рядом","works join");cmd(1,2,"Ремонт","repair");
            cmd(0,1,"Окоп перед собой","build trench");
            key("Задачи  ·  "+board.jobs().size());
            if(!board.jobs().isEmpty()){
                entry=Math.min(entry,board.jobs().size()-1);
                var selected=board.jobs().get(entry);
                var number=selected.substring(1,selected.indexOf(' '));
                tile(0,1,selected+"  ›",ACTIVE,()->entry=(entry+1)%board.jobs().size());
                cmd(0,3,"Помочь","works join "+number);
                cmd(1,3,"Срочно","works priority "+number+" 1");
                cmd(2,3,"Отменить","works cancel "+number);
                for(String s:board.jobs())label(s,SOFT);
            } else label("Участки свободны",SOFT);
            wrap("Для работы встаньте в 8 блоках и держите ПКМ с лопатой. Для укрепления и ремонта нужен топор.",SOFT);
            return;
        }
        Board.Storage stock=draft.stock();
        tile(0,1,(stock.id()==0?"Тыл":"Склад №"+stock.id())+"  ·  "+stock.basic()+" обыч.  "+stock.steel()+" усил.  ›",
                state.stores().size()>1?ACTIVE:DEFAULT,draft::cycle);
        for(int i=0;i<TYPES.length;i++) {
            Kind k=TYPES[i];
            tile(i%2,2,TOOLS[i],draft.tool==k?ACTIVE:DEFAULT,()->{
                if(draft.tool==k)draft.stop();else draft.choose(k);
            });
        }
        if(draft.tool!=null) {
            var k=draft.tool;
            tile(0,2,draft.facing()+"   R",DEFAULT,draft::rotate);
            tile(1,2,"Сбросить",DEFAULT,draft::clear);
            counter("Приоритет",draft.priority,()->draft.priority=Math.max(1,draft.priority-1),
                    ()->draft.priority=Math.min(5,draft.priority+1));
            var q=draft.quote;
            if(q!=null) {
                line(draft.placed()?draft.dimensions():"Предпросмотр","Секций  "+q.accepted()+" / "+q.parts().size(),SEA);
                line("Расход  "+q.basic()+" + "+q.steel()+" усил.","Работа  "+Board.time(q.ticks()),PAPER);
                if(q.missingBasic()+q.missingSteel()>0)label("Нужно ещё  "+q.missingBasic()+" + "+q.missingSteel()+" усил.",GOLD);
                if(!q.reason().isBlank())label(q.reason(),RED);
            } else {
                line(k.title,"Цена  "+k.cost+" + "+k.reinforced()+" усил.",GOLD);
                label(k.line()?"Протяните линию по карте":"Укажите место на карте",PAPER);
            }
            boolean ok=state.canPlan() && draft.placed() && q!=null && q.accepted()>0;
            tile(0,1,!state.canPlan()?"Нет прав на утверждение":ok?"Утвердить  ·  "+q.accepted()+" секц.":"Утвердить",
                    ok?PRIMARY:LOCKED,()->send(draft.command()));
            if(k.cut())wrap("Золотой квадрат — огневая ступень. Спрыгните в окоп, запрыгните на жёлтую отметку и стреляйте стоя.",GOLD);
            if(k==Kind.GUN)wrap("Стрелка показывает направление ствола. ПКМ по готовой пушке открывает прицел.",GOLD);
            wrap("Бирюзовый — доступно. Красный — занято. Золотой — нехватка. ПКМ по секции исключает её из плана.",SOFT);
        } else {
            wrap("Выберите инструмент. Проведите линию или поставьте объект. Цену и свободные места увидите до утверждения.",SOFT);
            line("Строители  "+state.crew(),"Резерв  "+state.reserve(),SEA);
        }
        if(stock.id()!=0){
            key("Пополнить склад №"+stock.id());
            cmd(0,2,"Обычные +5","works load "+stock.id()+" basic");cmd(1,2,"Усиленные +5","works load "+stock.id()+" steel");
        }
    }
    private void supply(){
        String shift=JOBS[job]+" ";
        key("Производство");
        tile(0,5,"<",DEFAULT,()->job=Math.floorMod(job-1,JOBS.length));
        mid(g,NAMES[job],x+w/2,y+6,PAPER);
        tile(4,5,">",DEFAULT,()->job=(job+1)%JOBS.length);
        label(board.ledger().stream().filter(s->s.startsWith(shift)).findFirst()
                .map(s->"Смена  "+s.substring(shift.length())).orElse("Смена не назначена"),SEA);
        if(board.leader())for(int i=0;i<3;i++){
            int count=i*MAX[job]/2;
            cmd(i,3,count+" чел.","work "+JOBS[job]+" "+count);
        }
        key("Полевой склад");
        for(int i=0;i<Math.min(16,board.ledger().size());i+=2) {
            text(g,board.ledger().get(i),x,y,PAPER);
            if(i+1<board.ledger().size()) text(g,board.ledger().get(i+1),x+w/2,y,SOFT);
            y+=13;
        }
        key("Трофеи");
        cmd(0,2,"Осмотреть","inspect");cmd(1,2,"Вывезти","salvage");
        wrap("Инженер осматривает трофеи у флага. Подойдите к обломкам на 5 блоков для вывоза груза.",SOFT);
        if(board.rows().size()>3)wrap(board.rows().get(3),SEA);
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
            if(ids.size()>=8){screen.feedback("За раз можно выбрать до восьми меток.");return;}
            ids.add(letter.id());
        }
    }
    private void post(Board.Post post) {
        key("Голубиная почта");
        wrap(post.status(),SEA);
        outbound.removeIf(id->post.entries().stream().noneMatch(r->r.id()==id && r.action()==1));
        inbox.removeIf(id->post.entries().stream().noneMatch(r->r.id()==id && r.action()==2));
        if(address>0 && !post.addresses().contains(address))address=0;
        var options=new java.util.ArrayList<>(List.of(0,-1));
        options.addAll(post.addresses());
        String destination=address==0?"Этот штаб":address<0?"Все штабы":"Штаб №"+address;
        tile(0,2,destination+"  ›",ACTIVE,()->address=options.get((options.indexOf(address)+1)%options.size()));
        tile(1,2,"Опубликовать"+(inbox.isEmpty()?"":" · "+inbox.size()),post.atDesk()?DEFAULT:LOCKED,()->
                send("publish"+(address==0?"":address<0?" all":" to "+address)+numbers(inbox)));
        if(board.kit().equals("scout") || board.kit().equals("sniper")){
            String note=comment.isEmpty() && !editing?"Комментарий к донесению":comment+(editing?"_":"");
            if(editing && len(note)>w-10)note="…"+FONT.plainSubstrByWidth(note,w-20,true);
            tile(0,1,note,editing?ACTIVE:DEFAULT,()->editing=true);
            tile(0,1,"Отправить "+(outbound.isEmpty()?"последнюю метку":" · "+outbound.size()),PRIMARY,()->{
                String ids=numbers(outbound);
                if(ids.isEmpty())for(var r:post.entries())if(r.action()==1){ids=" "+r.id();break;}
                if(ids.isEmpty()){screen.feedback("Нет свежих личных отметок.");return;}
                String cmd="dispatch"+ids+" "+comment.trim();
                if(cmd.length()>160){screen.feedback("Сократите комментарий или выберите меньше меток.");return;}
                send(cmd.trim());
            });
        }
        cmd(0,2,"Учебный полёт","loft train");
        tile(1,2,"Со слов",screen.map.tx>=0?DEFAULT:LOCKED,()->send("spot word "+screen.target()));
        if(post.entries().isEmpty())wrap("Разведчик или снайпер удерживает цель в подзорной трубе от 2 до 8 с.",SOFT);
        else {
            key("Письма  ·  "+post.entries().size());
            for(var letter:post.entries()){
                if(letter.action()==0)wrap(letter.title(),SOFT);
                else {
                    boolean checked=(letter.action()==1?outbound:inbox).contains(letter.id());
                    tile(0,1,(checked?"✓  ":"")+letter.title(),checked?ACTIVE:DEFAULT,()->selectLetter(letter));
                }
                if(!letter.comment().isBlank())wrap(letter.comment(),GOLD);
            }
        }
        key("Голубятни");
        cmd(0,2,"Развернуть","loft build");cmd(1,2,"Приписаться","loft bind");
        cmd(0,2,"Ремонт","loft repair");cmd(1,2,"Список","loft list");
    }
    private void intel(){
        key("Прогноз штаба");
        wrap(board.field().forecast(),PAPER);
        post(board.field().mail());
        key("Наблюдения");
        for(var m:board.marks())if(m.kind().equals("intel")||m.kind().equals("stale")){
            line(fit(m.label(),w-70),m.x()+" / "+m.z(),m.color());
        }
        wrap("Отметьте письма и опубликуйте их у действующего штаба. Без выбора публикуется вся свежая почта.",SOFT);
    }
    private void medics(){
        key("Помощь рядом");
        cmd(0,2,"Перевязка","aid");cmd(1,2,"Носилки","carry");
        wrap("Медик может поднять стабилизированного бойца. Следующий подъём доступен после визита в госпиталь.",SOFT);
        if(!board.profile().equals("mill")){
            key("Санитарная служба");
            primary("Запросить вывоз","rescue");
            for(String s:board.field().rescue())wrap(s,PAPER);
        }
        if(board.headline().startsWith("Ранение"))tile(0,1,"Отказаться от помощи",DANGER,()->send("giveup"));
    }
    private void radio(){
        key("Частота");
        for(int i=0;i<CHANS.length;i++){
            String channel=CHANS[i];
            tile(i%2,2,CHANNELS[i],channel.equals(board.radio())?ACTIVE:channel.equals("sos")?DANGER:DEFAULT,()->send("channel "+channel));
        }
        wrap("Текст  /lb radio сообщение",SOFT);
        wrap("Голос  R и кнопка речи Simple Voice Chat. Дождитесь зелёного индикатора.",SOFT);
        key("Командование");
        line("Командующий",board.field().leader(),SEA);
        line("Заместитель",board.field().deputy(),PAPER);
        if(board.leader()) for(String name:board.field().roster()) {
            if(name.equals(board.field().leader()))continue;
            label(name,SOFT);
            cmd(0,2,"Назначить замом","deputy "+name);
            cmd(1,2,"Передать штаб","lead "+name);
        }
        if(board.leader())cmd(0,1,"Сохранить кампанию","save");
        if(board.profile().equals("mill"))post(board.field().mail());
    }
    private void journal(){
        if(board.journal().isEmpty())label("Пока нет событий.",SOFT);
        for(var s:board.journal()) {
            y+=3;wrap(s,PAPER);box(g,x,y,w,1,LINE);y+=6;
        }
    }
    private void results(boolean mill) {
        key("Исход");
        label(board.headline(),SEA);label(board.detail(),PAPER);
        wrap(board.advice(),GOLD);
        if(mill && board.leader()){
            key("Повторить сценарий");
            for(int i=0;i<4;i++)cmd(i%2,2,SCENES[i],"replay "+VARIANTS[i]);
        }
        key("Сводка");
        for(var s:board.rows())label(s,SOFT);
    }
}
