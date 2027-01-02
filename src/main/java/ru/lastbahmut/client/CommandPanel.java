package ru.lastbahmut.client;

import ru.lastbahmut.maps.Grid;
import net.minecraft.client.gui.GuiGraphics;
import ru.lastbahmut.api.Board;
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
    private static final String[] SCENES={"Учения","Перекрытие","Обрыв моста","Оборона"};
    private static final String[] VARIANTS={"normal","close-entry","break-bridge","raid"};
    private static final String[] JOBS={"farm","mill","bakery","lumber","quarry","coal","iron","smelter","workshop","smith","arrows","reinforced"};
    private static final String[] NAMES={"Ферма","Мельница","Пекарня","Лесопилка","Карьер","Уголь","Рудник","Печь","Мастерская","Кузница","Стрелы","Усиление"};
    private static final int[] MAX={6,3,3,4,6,6,8,4,4,4,4,4};
    private static final String[] CHANS={"all","hq","intel","supply","engineer","guns","west","center","east","sos"};
    private static final String[] CHANNELS={"Общий","Штаб","Разведка","Снабжение","Инженеры","Артиллерия","Запад","Центр","Восток","Бедствие"};
    final OperationsScreen screen;
    String profile="long";
    int squad,limit;
    private int scenario,difficulty=1,job,size=3;
    private boolean mobs;
    private String decision="";
    private long decisionRevision=-1;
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
        text(g,s,x,y,GOLD);
        box(g,x+len(s)+8,y+4,w-len(s)-8,1,LINE);
        y+=15;
    }
    void progress(int value,int total,int color) {
        box(g,x,y,w,4,LINE);
        box(g,x,y,w*Math.clamp(value,0,total)/total,4,color);
        y+=9;
    }
    void line(String left,String right,int color) {
        text(g,fit(left,w-len(right)-8),x,y,PAPER);
        end(g,right,x+w,y,color);y+=14;
    }
    void tile(int i,int n,String name,int type,Runnable click) {
        int u=x+(w+4)*i/n, tw=x+(w+4)*(i+1)/n-4-u;
        boolean over=false;
        if(y>=start && y+20<=bottom && type!=LOCKED)over=screen.area(u,y,tw,20,len(name)>tw-8?name:"",name,click);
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
        if(type==ACTIVE)box(g,u,y,3,20,SEA);
        if(type==PRIMARY) {
            box(g,u+1,y+1,tw-2,1,0xffffe0a9);
            box(g,u+1,y+18,tw-2,1,BRASS);
        }
        if(type==LOCKED && screen.hot(u,y,tw,20) && y>=start && y+20<=bottom)screen.tooltip(name);
        mid(g,fit(name,tw-7),u+tw/2,y+6,ink);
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
            case "Штаб"->"desk";case "Дорога"->"wagon";case "Медицина"->"care"; case "Связь"->"radio"; case "Работы"->"work";
            case "Разведка"->"intel";case "Журнал"->"paper";default->"squad";
        };
        icon(g,symbol,x+5,top+12,GOLD);
        bold(g,title,x+18,top+8,PAPER);
        if(board.member()) {
            int channel=List.of(CHANS).indexOf(board.radio());
            String name=channel<0?board.radio():CHANNELS[channel];
            if(RadioKey.interrupted())name="Эфир завершён";
            int color=RadioKey.interrupted()?GOLD:SEA;
            icon(g,"radio",x+w-len(name)-11,top+12,color);
            end(g,name,x+w,top+8,color);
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
        else if(board.field().stalled()) deadlock();
        else if(board.paused()) intermission();
        else switch(title) {
            case "Штаб"->headquarters();
            case "Дорога"->guide.road();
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
    void focus(int u,int v) {
        var map=screen.map;
        if(map.lens==null)return;
        map.tx=u;
        map.tz=v;
        map.lens.near(u,v,300);
    }

    void logistics(int page) {
        net.minecraft.client.Minecraft.getInstance().setScreen(new LogisticsScreen(screen,page));
    }

    private boolean telegraph;
    private final FieldGuide guide=new FieldGuide(this);
    ru.lastbahmut.api.TransportView.Option tripPreview() {return screen.tab==8?guide.preview():null;}
    private java.util.List<String> offices;
    private void telegraph() {
        var map=screen.map.chart.map;
        if(offices==null) offices=ru.lastbahmut.maps.Workstations.all(map).stream()
                .map(ru.lastbahmut.maps.Workstations.Stop::id).distinct()
                .filter(id->java.util.Arrays.stream(ru.lastbahmut.economy.Depot.Recipe.values())
                        .anyMatch(r->ru.lastbahmut.economy.Logistics.produces(map,id,r)))
                .sorted(java.util.Comparator.comparingInt(id->map.point(id).z())).toList();
        tile(0,1,"←   К сводке",DEFAULT,()->{telegraph=false;screen.scroll=0;});
        key("Штабной телеграф");
        int prev=-1;
        for(var id:offices) {
            var at=map.point(id);
            if(prev!=Grid.sector(at.z(),map.length())) {
                prev=Grid.sector(at.z(),map.length());
                key("Сектор "+(prev+1));
            }
            int flag=Grid.slot(at.x(),at.z(),map);
            boolean ready=(board.field().workshop().control() & 1<<flag)!=0;
            tile(0,2,ru.lastbahmut.maps.Workstations.title(id),DEFAULT,()->focus(at.x(),at.z()));
            tile(1,2,ready?"Открыть смены":"Нет связи",ready?ACTIVE:LOCKED,()->send("telegraph "+id));
        }
    }

    private void decision(String command,String offer,String warning) {
        boolean confirm=decision.equals(command) && decisionRevision==board.revision();
        tile(0,1,confirm?warning:offer,confirm?DANGER:DEFAULT,()->{
            if(confirm) {
                decision="";
                send(command);
            } else {
                decision=command;
                decisionRevision=board.revision();
            }
        });
    }

    private void deadlock() {
        key("Нет сил для продолжения");
        wrap("Нет доступных отрядов, смен и пополнения. Продолжить наступление некому. Победителя нет.",PAPER);
        if(!board.leader()) {
            wrap("Выбор за ведущим · "+board.field().leader(),SEA);
            return;
        }
        wrap("Возврат отменит события после последней играбельной точки. Потребуется тот же состав.",GOLD);
        decision("recover","Восстановить партию…","Подтвердить возврат");
        decision("close","Завершить без победителя…","Подтвердить завершение");
        if(!decision.isEmpty())tile(0,1,"Отмена",DEFAULT,()->decision="");
    }

    private void relief() {
        if(board.field().relief().isEmpty())return;
        key("Пополнение · резерв пуст");
        wrap("Освободите одного человека для возвращения бойца. На выбранной работе станет на одного меньше.",GOLD);
        for(var slot:board.field().relief())
            tile(0,1,slot.source()+" · "+slot.workers()+" → "+(slot.workers()-1),DEFAULT,()->send(slot.command()));
    }

    private void intermission() {
        key("Перерыв · время остановлено");
        if(board.leader())tile(0,1,"Продолжить операцию",PRIMARY,()->send("pause off"));
        else wrap("Продолжит ведущий · "+board.field().leader(),SEA);
        tile(0,1,"Выйти из игры до продолжения",DEFAULT,()->{
            var mc=net.minecraft.client.Minecraft.getInstance();
            if(mc.level==null || !board.paused())return;
            mc.level.disconnect();
            mc.disconnect();
            mc.setScreen(new net.minecraft.client.gui.screens.TitleScreen());
        });
        wrap("Рейсы и лечение сохранены. Вернитесь до снятия паузы, чтобы остаться в повозке.",SOFT);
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
        bold(g,d.here()?"ОПЕРАТИВНАЯ СВОДКА":"ПОЛЕВАЯ КАРТА",x+25,y+7,color);
        text(g,d.here()?"Крепость   ·   "+board.field().leader():"Штабной стол    "+desk.x()+" / "+desk.z(),x+9,y+21,color);
        y+=40;
        if(d.here() && board.field().workshop().preparation() && board.field().hamlet()!=null)
            HamletPanel.report(this);
        council();
        if(board.field().respite() && board.leader()) {
            key("Затишье · время для перерыва");
            tile(0,1,"Сохранить и поставить на паузу",PRIMARY,()->send("pause on"));
        }
        if(board.field().operation()!=null)guide.headquarters();
        else if(board.field().hamlet()!=null)HamletPanel.draw(this,board.field().hamlet());
        if(!d.here()) {
            tile(0,1,"Показать штаб",PRIMARY,()->focus(desk.x(),desk.z()));
            label("У стола доступны сводка и общая цель.",SOFT);
        }
        if(d.here()) {
            line("В строю   "+d.troops(),"Резерв   "+d.reserve(),SEA);
            line("Пайки   "+d.food(),"Материалы   "+d.material(),GOLD);
            line("Снаряды   "+d.shells(),"Раненые   "+d.wounded(),d.wounded()>0?RED:SOFT);
            line(sky.now().title,sky.next().title+" через "+Board.time(sky.remaining()),BLUE);
        }
        if(board.field().operation()==null && board.field().workshop().preparation())guide.previewFront();
        key("Секторы   •   запад / центр / восток");
        int cell=(w+2)/10;
        for(int i=0;i<10;i++) {
            int u=x+cell*i;
            int sector=i;
            boolean over=y>=start && y+36<=bottom && screen.area(u,y,cell-2,36,"Сектор "+(i+1)+"   ·   перейти к рубежу",()->focus(board.width()/2,sector*depth+depth/2));
            panel(g,u,y,cell-2,36,over?HOVER:INK,over?GOLD:LINE);
            mid(g,""+(i+1),u+(cell-2)/2,y+5,over?GOLD:PAPER);
            for(var flag:board.marks())if(flag.kind().equals("flag") && flag.z()/depth==i) {
                int lane=Grid.lane(flag.x(),board.width());
                box(g,u+3,y+17+lane*6,cell-8,4,flag.color());
            }
        }
        y+=40;
        if(marked) {
            tile(0,d.command()?2:1,"Цель   "+d.x()+" / "+d.z(),ACTIVE,()->focus(d.x(),d.z()));
            if(d.command())cmd(1,2,"Снять цель","priority clear");
        }
        if(d.command()) {
            if(screen.map.tx<0)tile(0,1,"Выберите точку на карте",LOCKED,null);
            else primary("Общая цель    "+screen.map.tx+" / "+screen.map.tz+"   ·   5 мин","priority "+screen.target());
        }
        key("Приказы и службы");
        tile(0,1,FrontClient.showHints?"Подсказки у объектов · вкл":"Подсказки у объектов · выкл",
                DEFAULT,()->FrontClient.showHints=!FrontClient.showHints);
        tile(0,2,"Отряды",DEFAULT,()->screen.select(0));
        tile(1,2,"Огонь   ·   "+board.field().workshop().guns().size(),DEFAULT,()->{screen.select(1);page=2;});
        tile(0,2,"Склады",DEFAULT,()->logistics(0));
        tile(1,2,"Обозы"+(d.here()?"   ·   "+d.deliveries():""),DEFAULT,()->logistics(2));
        if(d.manager())tile(0,2,"Телеграф цехов",ACTIVE,()->{telegraph=true;screen.scroll=0;});
        else tile(0,2,"Смены и заказы",DEFAULT,()->logistics(3));
        tile(1,2,"Тыловая поставка",DEFAULT,()->logistics(4));
        tile(0,2,"Госпиталь",DEFAULT,()->screen.select(4));
        tile(1,2,"Вывод базы",DEFAULT,()->net.minecraft.client.Minecraft.getInstance().setScreen(new WithdrawalScreen(screen)));
        tile(0,2,"Разведка"+(d.here()?"   ·   "+d.mail():""),DEFAULT,()->screen.select(3));
        tile(1,2,"Приём и передача",DEFAULT,()->screen.select(5));
        if(!board.field().forecast().isBlank()) {
            key("Сведения с фронта");
            wrap(board.field().forecast(),SOFT);
        }
        if(d.here() && d.mail()>0)cmd(0,1,"Опубликовать донесения","publish all");
        if(!board.journal().isEmpty()) {
            key("Последние события");
            board.journal().stream().limit(3).forEach(s->wrap(FrontClient.assigned(s),SOFT));
        }
    }

    private void create(){
        if(!board.leader()){
            wrap(board.detail(),PAPER);wrap(board.advice(),SOFT);
            cmd(0,1,"Обновить","view");return;
        }
        key("Театр военных действий");
        for(int i=0;i<4;i++){
            int k=i;boolean on=MAPS[i].equals(profile);
            boolean over=y>=start && y+21<=bottom && screen.area(x,y,w,21,"",()->profile=MAPS[k]);
            box(g,x,y,w,21,over?HOVER:on?0xff27423f:SURFACE);
            if(on)box(g,x,y,3,21,SEA);
            icon(g,i==0?"mill":i==3?"frost":"flag",x+13,y+10,on?SEA:SOFT);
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
        // Keep the party in view while choosing gear. Long rosters follow the ready button.
        boolean party=board.profile().equals("long") && board.players()>=2 && board.players()<=4;
        if(party)participants();
        if(!board.member()){
            if(!ended)primary("Вступить в отряд","join");
            else label("Партия завершена",GOLD);
        } else {
            var suggested=board.field().recommendation();
            if(board.profile().equals("long") && Board.KITS.contains(suggested)) {
                String role=Board.ROLES.get(Board.KITS.indexOf(suggested));
                if(suggested.equals(board.kit()))label("Рекомендуем · "+role+" · уже надет",SEA);
                else tile(0,1,"Взять рекомендуемый · "+role,PRIMARY,()->send("kit "+suggested));
            }
            key("Снаряжение");
            for(int i=0;i<9;i++){
                String kit=Board.KITS.get(i);
                tile(i%3,3,Board.ROLES.get(i),board.kit().equals(kit)?ACTIVE:DEFAULT,()->send("kit "+kit));
            }
            tile(0,board.leader()?2:1,board.ready()?"Снять готовность":"Готов",board.ready()?ACTIVE:PRIMARY,
                    ()->send(board.ready()?"ready no":"ready yes"));
            if(board.leader())tile(1,2,board.players()==board.readyCount()?"Начать":"Готовы "+board.readyCount()+" / "+board.players(),board.players()==board.readyCount()?PRIMARY:LOCKED,()->send("start"));
            if(!board.profile().equals("mill"))wrap(CampaignMenu.role(board.kit()),GOLD);
        }
        FieldBindings.warning(this);
        if(!party)participants();
    }
    private void participants() {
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

    private final java.util.Set<Long> picked=new java.util.LinkedHashSet<>();
    private boolean all;
    private int section,stageAction=1;
    private Gate gate=Gate.ARRIVAL;
    private String operation="";
    boolean rosterPage() {return section==3;}
    void rosterPage(boolean roster) {section=roster?3:0;}

    boolean commanding() {
        return screen.tab==0 && board.member() && board.phase().equals("ACTIVE") && !board.profile().equals("mill")
                && !board.squads().isEmpty();
    }

    boolean chosen(long id) { return all?board.squads().contains(id):picked.contains(id); }

    void pick(long id) {
        all=id==0;
        if(id==0) picked.clear();
        else if(board.squads().contains(id) && !picked.add(id)) picked.remove(id);
        squad=picked.size()==1?board.squads().indexOf(picked.iterator().next())+1:0;
        if(squad>0)OrderWheel.remember(picked.iterator().next());
        screen.scroll=0;
    }

    private String selection() {
        return all?"0":String.join(",",picked.stream().map(Object::toString).toList());
    }

    private void issue(String op,String target) {
        if(!all && picked.isEmpty() || !board.squads().containsAll(picked)) {
            screen.feedback("Сначала выберите отряд");
            return;
        }
        send("command "+selection()+" "+op+(op.equals("follow")?"":" "+target));
        if(all) {
            all=false;
            if(OrderWheel.selected()>0)pick(OrderWheel.selected());
        }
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
            picked.clear();all=false;gate=Gate.ARRIVAL;stageAction=1;
            if(OrderWheel.selected()>0)picked.add(OrderWheel.selected());
        }
        var ids=board.squads();
        var ranks=board.field().recruitment();
        if(ranks!=null) {
            int role=Board.KITS.indexOf(board.kit());
            line(ranks.summary(),role<0?"":Board.ROLES.get(role),GOLD);
            if(ranks.escort()>0)label("№"+ranks.escort()+"  ·  Охранение",SEA);
            if(ranks.controlled()!=ranks.owned())line("Под командованием "+ranks.controlled(),"Набрано "+ranks.owned(),PAPER);
        }
        String commander=board.field().leader();
        for(var e:board.field().commands().entrySet()) {
            if(ids.contains(e.getKey()))continue;
            var contact=e.getValue();
            if(!contact.delegated() && !contact.temporary())continue;
            var player=net.minecraft.client.Minecraft.getInstance().player;
            if(board.leader() && player!=null && !player.getGameProfile().getName().equals(contact.owner()))continue;
            wrap("№"+e.getKey()+(contact.temporary()?" временно ведёт ":" ведёт ")+contact.controller()+
                    (contact.temporary()?". При возвращении командира управление вернётся.":
                    ". Для отзыва обратитесь к "+(commander.isBlank()?"командующему":commander)+"."),GOLD);
        }
        if(!ids.containsAll(picked))picked.clear();
        squad=picked.size()==1?ids.indexOf(picked.iterator().next())+1:0;
        long id=squad>0?ids.get(squad-1):0;
        if(!ids.isEmpty()) {
            int n=ids.size()+1;
            tile(0,n,"Все",all?ACTIVE:DEFAULT,()->pick(0));
            for(int i=0;i<ids.size();i++) {
                long k=ids.get(i);
                tile(i+1,n,"№"+k,picked.contains(k)?ACTIVE:DEFAULT,()->pick(k));
            }
            String[] tabs={"Приказ","Маршрут","Строй","Состав"};
            for(int i=0;i<tabs.length;i++){
                int k=i;
                tile(i,4,tabs[i],section==i?ACTIVE:DEFAULT,()->{section=k;screen.scroll=0;});
            }
            var detail=board.field().commands().get(id);
            if(id!=0) {
                var card=board.field().squads().getOrDefault(id,List.of());
                if(card.size()>1)wrap(card.get(1),SEA);
            }
            if(section!=3)for(long k:ids)if(section==2?chosen(k):orderTarget(k)) {
                var alert=board.marks().stream().filter(m->m.kind().equals("straggler/"+k)).findFirst().orElse(null);
                if(alert==null)continue;
                tile(0,1,alert.label()+"  ›",ACTIVE,()->{
                    pick(0);pick(k);section=3;TacticalMap.forces=true;
                    screen.map.lens.near(alert.x()+.5,alert.z()+.5,64);
                });
            }
            if(section==0 || section==1) {
                String group=all?"Все · без гарнизонов":picked.isEmpty()?"Выберите отряд":id!=0?"Отряд №"+id:"Выбрано "+picked.size();
                line(group,screen.map.tx<0?"У меня":screen.map.tx+" / "+screen.map.tz,GOLD);
                if(all && ids.stream().noneMatch(this::orderTarget))
                    wrap("Нет свободных отрядов. Для гарнизона выберите его номер.",GOLD);
            }
            switch(section) {
                case 0 -> immediate();
                case 1 -> stages();
                case 2 -> formations(detail);
                default -> roster(id,detail);
            }
        }
        if(ids.isEmpty() || section==3 || section==0) {
            key("Казарма");
            counter("Бойцов",size,()->size=Math.max(3,size-1),()->size=Math.min(16,size+1));
            String staff=size<6?"":size<8?" • медик":" • медик и инженер";
            String reason=ranks==null?"":ranks.reason(size);
            if(reason.isEmpty())primary("Нанять  "+size+staff,"recruit "+size);
            else {
                tile(0,1,reason,LOCKED,null);
                if(Math.max(ranks.controlled(),ranks.owned())>=ranks.limit())
                    wrap("Выберите номер → Состав → Вернуть и распустить."+
                            (ranks.limit()==3?" Офицер ведёт до 5 отрядов.":""),GOLD);
            }
            if(ids.isEmpty()) wrap("Наймите отряд и укажите рубеж на карте. От шести бойцов в отряде есть медик, от восьми — инженер.",SOFT);
            if(rosterPage()) {
                key("Управление в поле");
                String wheel=FrontClient.WHEEL.getTranslatedKeyMessage().getString();
                tile(0,1,wheel+(OrderWheel.toggleOnly?" · Только щелчок":" · Жест или щелчок"),ACTIVE,
                        ()->OrderWheel.toggleOnly=!OrderWheel.toggleOnly);
                tile(0,1,"Круг и подсказка · "+FrontClient.textScale+"%",DEFAULT,
                        ()->FrontClient.textScale=FrontClient.textScale==130?100:FrontClient.textScale+15);
                subtitleControls();
                tile(0,1,"Подсказки у объектов · "+(FrontClient.showHints?"вкл":"выкл"),DEFAULT,
                        ()->FrontClient.showHints=!FrontClient.showHints);
                FieldBindings.list(this);
            }
            label(board.headline(),GOLD);
            label(board.detail(),PAPER);
            if(!board.rows().isEmpty())label(board.rows().getFirst(),SOFT);
        }
    }

    private boolean orderTarget(long id) {
        var plan=board.field().commands().get(id);
        return chosen(id) && plan!=null && (!all || !plan.demobilizing()
                && !plan.action().equals("hold") && !plan.action().equals("cover"));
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
        boolean available=board.squads().stream().anyMatch(this::orderTarget);
        if(stages>0)wrap("Прямой приказ снимет этапов: "+stages+". Shift сохранит маршрут.",GOLD);
        for(int i=0;i<OrderWheel.ORDERS.size();i++){
            var order=OrderWheel.ORDERS.get(i);
            boolean missing=screen.map.tx<0 && !order.name().equals("follow");
            tile(i%2,2,missing?order.label()+" · цель?":order.label(),missing || !available?LOCKED:DEFAULT,()->issue(net.minecraft.client.gui.screens.Screen.hasShiftDown()
                    ?append(order.name()):order.name(),screen.target()));
        }
        if(signalling())tile(0,1,"Подать сигнал",PRIMARY,()->issue("signal"));
        line("Добавить этап","Shift + приказ",SOFT);
        line("Выбрать на карте","Ctrl + ЛКМ",SOFT);
    }

    private void stages() {
        var order=OrderWheel.ORDERS.get(stageAction);
        tile(0,2,order.label()+"   ›",ACTIVE,()->stageAction=(stageAction+1)%OrderWheel.ORDERS.size());
        tile(1,2,gate.label+"   ›",ACTIVE,()->gate=Gate.values()[(gate.ordinal()+1)%Gate.values().length]);
        boolean missing=screen.map.tx<0 && !order.name().equals("follow");
        boolean available=board.squads().stream().anyMatch(this::orderTarget);
        tile(0,2,missing?"Укажите цель":"+ Этап",missing || !available?LOCKED:PRIMARY,()->issue(append(order.name()),screen.target()));
        tile(1,2,"Сигнал",signalling()?PRIMARY:LOCKED,()->issue("signal"));
        boolean queued=queuedStages()>0;
        tile(0,2,"Снять последний",queued?DEFAULT:LOCKED,()->issue("undo"));
        tile(1,2,"Очистить",queued?DANGER:LOCKED,()->issue("clear"));
        wrap("Shift + ЛКМ на карте добавляет цель. "+switch(gate){
            case ARRIVAL -> "Выход после прибытия основной группы.";
            case SIGNAL -> "Сержант ждёт сигнала на предыдущем рубеже.";
            case GROUP -> "Дождаться всех выбранных отрядов и их бойцов.";
            case QUIET -> "Пять секунд без разрывов у сбора и цели.";
        },SOFT);
        for (long id:board.squads()) if(orderTarget(id)) {
            var v=board.field().commands().get(id);
            if(v==null) continue;
            key("№"+id+"  ·  "+v.queue().size()+" / "+CommandPlan.LIMIT);
            label(v.queue().isEmpty()?"Дальнейших этапов нет":v.waiting(),v.queue().isEmpty()?SOFT:GOLD);
            int i=0;
            for(var step:v.queue()) {
                line(++i+"  "+OrderWheel.label(step.action())+"  "+step.x()+" / "+step.z(),step.gate().label,SEA);
            }
        }
    }

    private void formations(CommandPlan.View v) {
        var forms=Formation.values();
        for(int i=0;i<forms.length;i++){
            var form=forms[i];
            tile(i==4?0:i%2,i==4?1:2,form.label,v!=null && v.formation()==form?ACTIVE:DEFAULT,
                    ()->issue("form_"+form.name()));
        }
        if(v!=null && v.narrow()) wrap("В проходе отряд временно идёт колонной.",GOLD);
        key("Предел преследования");
        int[] ranges={2,4,7};
        String[] commands={"tight","normal","wide"};
        for(int i=0;i<3;i++) {
            int k=i;
            tile(i,3,ranges[i]+" бл.",v!=null && v.radius()==ranges[i]?ACTIVE:DEFAULT,()->issue(commands[k]));
        }
        wrap("У укрепления щиты держат вход, стрелки занимают бойницы. Охрана не уходит дальше двух блоков от поста.",SOFT);
        for(long id:board.squads()) if(chosen(id)) {
            var view=board.field().commands().get(id);
            if(view!=null)line("Отряд №"+id,view.formation().label+" · "+view.radius()+" бл.",SEA);
        }
    }

    private void roster(long id,CommandPlan.View v) {
        if(id!=0 && v!=null) {
            if(v.demobilizing()) {
                tile(0,1,"Отменить роспуск · За мной",ACTIVE,()->send("order "+id+" follow 0 0"));
                wrap("Отряд идёт к казарме. Когда прибудут все, бойцы вернутся в резерв.",GOLD);
            } else if(v.delegated() || v.temporary()) {
                wrap("Набрал отряд  "+v.owner()+" · "+(v.temporary()?"временное командование":"передан штабом"),GOLD);
                wrap(v.temporary()?"После возвращения командира отряд снова будет под его началом.":
                        "Для роспуска командующий "+board.field().leader()+" должен отозвать передачу. Роспуск подтверждает "+v.owner()+".",SOFT);
            } else tile(0,1,"Вернуть и распустить №"+id,DANGER,()->send("disband "+id));
            var card=board.field().squads().getOrDefault(id,List.of());
            for(int i=0;i<card.size();i++)if(i!=1)wrap(card.get(i),SOFT);
            var alerts=board.marks().stream().filter(m->m.kind().equals("straggler/"+id)).toList();
            if(!alerts.isEmpty()) {
                key("Нужна помощь · "+alerts.size());
                for(var a:alerts) {
                    wrap(a.label(),a.color());
                    tile(0,1,"На карте  "+a.x()+" / "+a.z()+"  ›",ACTIVE,()->{
                        TacticalMap.forces=true;
                        screen.map.lens.near(a.x()+.5,a.z()+.5,64);
                    });
                }
            }
            if(v.bandages()>0 || v.engineer()) line("Бинты "+v.bandages(),v.engineer()?"Инженер в строю":"",SEA);
            if(!v.posts().isEmpty()) {
                key("Боевые места");
                for(var post:v.posts()) line("№"+post.fighter()+"  "+post.role(),post.x()+" / "+post.z(),SEA);
            }
            key("Порядок отхода");
            cmd(0,3,"Беречь","order "+id+" cautious "+screen.target());
            cmd(1,3,"Обычно","order "+id+" balanced "+screen.target());
            cmd(2,3,"Стоять","order "+id+" laststand "+screen.target());
        } else {
            key("Состав и роспуск");
            for(long number:board.squads()) {
                var card=board.field().squads().getOrDefault(number,List.of());
                tile(0,1,"Отряд №"+number+"  ·  Открыть  ›",DEFAULT,()->{pick(0);pick(number);});
                if(card.size()>1)wrap(card.get(1),SOFT);
            }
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
        var stake=state.stake();
        if(page!=2 && stake!=null)
            cmd(0,1,"Снять начало окопа · "+stake.x()+" / "+stake.z(),"works unmark "+stake.expires());
        if(page!=2 && screen.map.tx>=0)for(var plot:state.plots()) {
            if(!plot.ready() || !plot.plan().covers(screen.map.tx,screen.map.tz) || plot.garrison().isBlank())continue;
            wrap(plot.plan().kind().title+" · "+plot.garrison(),SEA);
            break;
        }
        if(page==2){
            var gun=draft.gun();
            if(gun==null && !state.guns().isEmpty()) {
                wrap("Выбранное орудие недоступно. Укажите другое и заново выберите цель.",GOLD);
                tile(0,1,"Выбрать орудие",PRIMARY,draft::nextGun);
            }
            else if(gun==null)wrap("Постройте орудие на вкладке «Чертёж».",GOLD);
            else {
                var p=gun.plan();
                tile(0,1,"Батарея №"+gun.id()+"   ·   "+p.x()+" / "+p.z()+"    ›",ACTIVE,draft::nextGun);
                line(gun.staffed()?"Расчёт на месте":"Нужен расчёт","Снаряды "+gun.ammo()+" / 6",gun.staffed()?SEA:GOLD);
                if(gun.mission()!=0) {
                    label("Задача №"+gun.mission()+" · осталось "+gun.remaining()+" выстр.",GOLD);
                    if(gun.canCancel())cmd(0,1,"Отменить задачу №"+gun.mission(),"fire cancel "+gun.mission());
                }
                if(gun.ammo()<6) {
                    label("Доступно на одном складе до 24 м · "+gun.supply(),SOFT);
                    if(gun.refill()>0)cmd(0,1,"Пополнить · до "+gun.refill()+" снар.",
                            "repair gun "+gun.id()+" "+gun.refill());
                    else wrap("Инженеру · подойдите к исправной пушке на 8 м. Для работы удерживайте "+
                            FrontClient.useKey()+" с топором.",SOFT);
                }
                if(gun.ready()>board.ticks())label("Перезарядка · "+Board.time(gun.ready()-board.ticks()),GOLD);
            }
            for(var request:board.field().mail().requests()) {
                var age=Board.time(board.ticks()-request.seen());
                tile(0,1,"Запрос · "+request.label()+" · "+age,ACTIVE,()->focus(request.x(),request.z()));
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
            String reason=gun==null?"Нет орудий":gun.mission()!=0?"Занята задачей №"+gun.mission():!point?"Укажите цель на карте":state.preparation()?"Идёт подготовка":
                    board.field().transport().aboard()?"Сначала высадитесь":!gun.staffed()?"Нужен расчёт":
                    !gun.canFire()?"Подойдите к орудию":shots>gun.ammo()?"Недостаточно снарядов":draft.range(gun,screen.map.tx,screen.map.tz);
            if(gun!=null && !point)wrap("Выберите точку между красной и золотой дугами. Сектор ±60°.",GOLD);
            if(gun!=null && !gun.staffed())wrap("Встаньте в 6 блоках от орудия или подведите двух бойцов.",GOLD);
            if(gun!=null && gun.staffed() && gun.mission()==0 && !gun.canFire())
                wrap("На расстоянии командуют ведущий или офицер. Для личного наведения подойдите на 6 блоков.",GOLD);
            if(gun!=null && point)line("До цели",Math.round(Math.hypot(gun.plan().x()-screen.map.tx,
                    gun.plan().z()-screen.map.tz))+" бл.",PAPER);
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
                wrap("Подлёт "+(shell.duration()/20.0)+" с · "+(smoke?"дым на "+
                        ru.lastbahmut.siege.BattleDamage.SMOKE_TICKS/20+" с":"разброс 0 м")+" · радиус "+radius+" м",SOFT);
                var fix=ru.lastbahmut.siege.FireSafety.latest(state.evidence(),tx,tz);
                if(fix!=null)wrap("Донесение · "+fix.label()+" · "+Board.time(board.ticks()-fix.seen())+" назад",GOLD);
                else wrap("Нет свежей метки. Нужен прямой обзор цели.",GOLD);
                if(friends)wrap(smoke?"Дым может закрыть обзор своим.":"В зоне огня могут быть свои. Проверьте цель.",RED);
            }
            tile(0,1,reason.isEmpty()?"Огонь   ·   "+screen.target():reason,reason.isEmpty()?DANGER:LOCKED,
                    ()->send("fire "+screen.target()+" "+SHELLS[ammo]+" "+shots+" "+delay+" "+gun.id()));
            cmd(0,1,"Ремонт воронки или бункера","fire clear");
            key("Огневые задачи");
            for(String s:state.battery())wrap(s,SOFT);
            wrap("Дальность 40–240 блоков. Дальняя цель требует свежих разведданных. Перезарядка 12 с.",SOFT);
            return;
        }
        if(page==1){
            line("Строители  "+state.crew()+" / 6","Резерв  "+state.reserve(),SEA);
            String reason=board.paused()?"Матч на паузе.":!state.canPlan()?"Бригаду назначает ведущий, инженер или офицер.":
                    state.crew()>=6?"Бригада в полном составе.":state.reserve()==0?"Нет свободных людей в резерве.":"";
            tile(0,2,"Отозвать −1",!board.paused() && state.canPlan() && state.crew()>0?DEFAULT:LOCKED,()->send("works crew "+(state.crew()-1)));
            tile(1,2,"Назначить +1",reason.isEmpty()?PRIMARY:LOCKED,
                    ()->send("works crew "+(state.crew()+1)));
            if(!reason.isBlank())wrap(reason,GOLD);
            else if(state.crew()==0)wrap("Назначьте строителей из резерва. Они сами возьмутся за работу.",GOLD);
            cmd(0,2,"Помочь рядом","works join");cmd(1,2,"Ремонт","repair");
            cmd(0,1,"Окоп перед собой","build trench");
            key("Задачи  ·  "+board.jobs().size());
            if(!board.jobs().isEmpty()){
                entry=Math.min(entry,board.jobs().size()-1);
                var selected=board.jobs().get(entry);
                var number=selected.substring(1,selected.indexOf(' '));
                tile(0,1,selected.replace("ПКМ",FrontClient.useKey())+"  ›",ACTIVE,()->entry=(entry+1)%board.jobs().size());
                cmd(0,3,"Помочь","works join "+number);
                cmd(1,3,"Срочно","works priority "+number+" 1");
                cmd(2,3,"Отменить","works cancel "+number);
                for(String s:board.jobs()) {
                    boolean blocked=s.contains("Нет подъезда") || s.contains("путь перекрыт") || s.contains("Нет доступа");
                    wrap(s.replace("ПКМ",FrontClient.useKey()),blocked?RED:s.equals(selected)?PAPER:SOFT);
                }
            } else label("Участки свободны",SOFT);
            wrap("Для работы встаньте в 8 блоках и держите "+FrontClient.useKey()+" с лопатой. Для укрепления и ремонта нужен топор.",SOFT);
            return;
        }
        if(!board.jobs().isEmpty()) {
            var blocked=board.jobs().stream().filter(s->s.contains("Нет подъезда") || s.contains("путь перекрыт")
                    || s.contains("Нет доступа")).findFirst().orElse(null);
            if(blocked!=null)wrap(blocked,RED);
            if(state.crew()==0 || blocked!=null)
                tile(0,1,state.crew()==0?"Нет строителей  ·  К бригаде ›":"Проверить очередь ›",PRIMARY,()->{
                    page=1;screen.scroll=0;
                    if(blocked!=null)entry=board.jobs().indexOf(blocked);
                });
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
                if(q.accepted()>0)label(draft.estimate(),SEA);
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
            if(k==Kind.GUN)wrap("Стрелка показывает направление ствола. "+FrontClient.useKey()+" по готовой пушке открывает прицел.",GOLD);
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
    private void council() {
        for(var line:board.field().council())wrap(line,GOLD);
    }

    private void supply(){
        if(CampaignMenu.yard(this))return;
        relief();
        council();
        var mill=board.field().millRepair();
        if(mill!=null) {
            key("Большая лесопилка");
            wrap((mill.working()?"Смена чинит цех · ":"Работа остановлена · ремонт ")+mill.seconds()+" с",GOLD);
            if(!mill.working()) {
                if(!mill.lock().isEmpty())wrap(mill.lock(),SOFT);
                else if(board.field().canManage())primary("Ремонт · 1 из резерва","sawmill "+mill.revision());
                else wrap("Запросите смену у командующего или интенданта.",SOFT);
            }
        }
        CampaignMenu.supply(this);
        String shift=JOBS[job]+" ";
        key("Производство");
        tile(0,5,"<",DEFAULT,()->job=Math.floorMod(job-1,JOBS.length));
        mid(g,NAMES[job],x+w/2,y+6,PAPER);
        tile(4,5,">",DEFAULT,()->job=(job+1)%JOBS.length);
        label(board.ledger().stream().filter(s->s.startsWith(shift)).findFirst()
                .map(s->"Смена  "+s.substring(shift.length())).orElse("Смена не назначена"),SEA);
        if(board.field().canManage())for(int i=0;i<3;i++){
            int count=i*MAX[job]/2;
            cmd(i,3,count+" чел.","work "+JOBS[job]+" "+count);
        }
        key("Полевой склад");
        for(int i=0;i<Math.min(16,board.ledger().size());i+=2) {
            text(g,board.ledger().get(i),x,y,PAPER);
            if(i+1<board.ledger().size()) text(g,board.ledger().get(i+1),x+w/2,y,SOFT);
            y+=13;
        }
        wrap("Заместитель · "+board.field().deputy(),SEA);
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
        if(post.canManage())tile(0,1,post.clerk()?"Снять дежурного":"Дежурный · 1 паёк за метку",
                post.clerk()?ACTIVE:DEFAULT,()->send(post.clerk()?"clerk off":"clerk on"));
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
            String ids=outbound.isEmpty()?post.entries().stream().filter(r->r.action()==1)
                    .findFirst().map(r->" "+r.id()).orElse(""):numbers(outbound);
            if(post.handDesk()>0)tile(0,1,"Сдать лично · стол №"+post.handDesk(),ids.isEmpty()?LOCKED:ACTIVE,
                    ()->send("dispatch hand "+post.handDesk()+ids));
            tile(0,1,"Отправить "+(outbound.isEmpty()?"последнюю метку":" · "+outbound.size()),PRIMARY,()->{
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
        if(!board.field().mail().contacts().isEmpty()) {
            key("Запросить огонь");
            for(var mark:board.field().mail().contacts().stream().limit(5).toList())
                cmd(0,1,mark.label()+" · "+mark.x()+" / "+mark.z()+" · "+Board.time(board.ticks()-mark.seen()),
                        "support "+mark.mark());
            wrap("Заявка действует минуту. Выстрел подтверждает расчёт.",SOFT);
        }
        post(board.field().mail());
        key("Наблюдения");
        for(var m:board.marks())if(m.kind().equals("intel")||m.kind().equals("stale")){
            line(fit(m.label(),w-70),m.x()+" / "+m.z(),m.color());
        }
        wrap("Отметьте письма и опубликуйте их у действующего штаба. Без выбора публикуется вся свежая почта.",SOFT);
    }
    private void medics(){
        var care=board.field().care();
        boolean casualty=board.field().casualty();
        if(casualty)wrap(board.headline(),PAPER);
        else {
            relief();
            key("Помощь рядом");
        }
        if(!care.aidHint().isEmpty())tile(0,1,FrontClient.AID.getTranslatedKeyMessage().getString()+" · "+care.aidHint(),care.aidCommand().isEmpty()?LOCKED:PRIMARY,
                ()->send(care.aidCommand()));
        if(!care.carryHint().isEmpty())tile(0,1,FrontClient.CARRY.getTranslatedKeyMessage().getString()+" · "+care.carryHint(),care.carryCommand().isEmpty()?LOCKED:DEFAULT,
                ()->send(care.carryCommand()));
        if(casualty) {
            var post=board.returnPoint();
            if(post!=null) {
                tile(0,1,post.label(),ACTIVE,()->focus(post.x(),post.z()));
                wrap(care.carryCommand().equals("carry front")?"Вы выбрали возвращение в крепости.":
                        "Место пополнения уточним перед высадкой. Если путь опасен, вас отправят в тыл.",SOFT);
            }
            if(!care.giveUpCommand().isEmpty()) {
                wrap(care.giveUpCost(),GOLD);
                // Keep confirmation away from the original click, including a fast double click.
                if(care.giveUpCommand().equals("giveup confirm")) {
                    primary("Продолжить ждать помощь","giveup cancel");
                    tile(0,1,"Подтвердить потерю жизни",DANGER,()->send(care.giveUpCommand()));
                } else tile(0,1,"Отказаться от помощи…",DANGER,()->send(care.giveUpCommand()));
            }
            relief();
            if(!care.giveUpCommand().isEmpty())wrap("Перевязка даёт 8 минут на эвакуацию. Медик может вернуть вас в строй в поле.",SOFT);
            return;
        }
        if(care.aidHint().isEmpty() && care.carryHint().isEmpty())wrap("Подойдите к раненому на четыре блока.",SOFT);
        wrap("Медик может поднять стабилизированного бойца. Следующий подъём доступен после визита в госпиталь.",SOFT);
        if(!board.profile().equals("mill")){
            key("Санитарная служба");
            primary("Запросить вывоз","rescue");
            for(String s:board.field().rescue())wrap(s,PAPER);
        }
    }
    private int recipient;
    private void delegate() {
        var roster=board.field().roster();
        if(roster.isEmpty() || board.field().commands().isEmpty())return;
        key("Подчинение отрядов");
        recipient=Math.floorMod(recipient,roster.size());
        var name=roster.get(recipient);
        tile(0,1,"Передать  ·  "+name+"    ›",ACTIVE,()->recipient=(recipient+1)%roster.size());
        wrap("Командир ведёт до трёх отрядов, офицер до пяти. Отзыв возвращает отряд набравшему его игроку.",SOFT);
        for(var e:board.field().commands().entrySet()) {
            long id=e.getKey();
            var detail=e.getValue();
            line("№"+id+"  ·  "+detail.owner(),detail.controller()+(detail.temporary()?" · временно":""),SEA);
            tile(0,2,"Передать",name.equals(detail.controller())?LOCKED:DEFAULT,()->send("delegate "+id+" "+name));
            tile(1,2,"Отозвать",detail.delegated() || detail.temporary()?DANGER:LOCKED,()->send("revoke "+id));
        }
    }

    private void subtitleControls() {
        tile(0,1,"Полевые субтитры · "+FieldSubtitles.setting()+"  ›",DEFAULT,FieldSubtitles::cycle);
        FieldSubtitles.preview(g,x,y,w-6);
        y+=20;
    }

    private void radio(){
        wrap(RadioKey.keyName()+(ru.lastbahmut.voice.RadioSwitch.available()
                ?" · удерживайте до подтверждения частоты. Потом нажмите кнопку речи Simple Voice Chat."
                :" · сигналы без голоса. Нажмите фразу для отправки."),SOFT);
        key("Сигнал с моей позицией");
        cmd(0,2,"Помощь","signal help");cmd(1,2,"Иду","signal go");
        cmd(0,2,"Держу","signal hold");cmd(1,2,"Отхожу","signal back");
        FieldBindings.warning(this);
        subtitleControls();
        key("Частота");
        for(int i=0;i<CHANS.length;i++){
            String channel=CHANS[i];
            tile(i%2,2,CHANNELS[i],channel.equals(board.radio())?ACTIVE:channel.equals("sos")?DANGER:DEFAULT,()->send("channel "+channel));
        }
        wrap("Текст  /lb radio сообщение",SOFT);
        key("Командование");
        line("Командующий",board.field().leader(),SEA);
        line("Заместитель",board.field().deputy(),PAPER);
        var me=net.minecraft.client.Minecraft.getInstance().player;
        if(board.leader() && me!=null && board.field().leader().equals(me.getGameProfile().getName()))delegate();
        if(board.leader()) for(String name:board.field().roster()) {
            if(name.equals(board.field().leader()))continue;
            label(name,SOFT);
            cmd(0,2,"Назначить замом","deputy "+name);
            cmd(1,2,"Передать штаб","lead "+name);
        }
        if(board.leader())cmd(0,1,"Сохранить кампанию","save");
        if(board.profile().equals("mill"))post(board.field().mail());
        CampaignMenu.radio(this);
    }
    private void journal(){
        if(board.journal().isEmpty())label("Пока нет событий.",SOFT);
        for(var s:board.journal()) {
            y+=3;wrap(FrontClient.assigned(s),PAPER);box(g,x,y,w,1,LINE);y+=6;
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
        for(var s:board.rows())if(mill)label(s,SOFT);else wrap(s,SOFT);
        if(!mill) CampaignMenu.results(this);
    }
}
