package ru.lastbahmut.client;

import com.google.gson.Gson;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import ru.lastbahmut.api.Board;
import ru.lastbahmut.economy.Depot.Item;
import ru.lastbahmut.economy.Logistics;
import ru.lastbahmut.evacuation.Withdrawal.Bay;
import ru.lastbahmut.evacuation.Withdrawal.Panel;
import static ru.lastbahmut.client.FrontClient.board;
import static ru.lastbahmut.client.Ink.*;

/** Planning and live control use the same permission-checked server orders as /lb withdraw. */
final class WithdrawalScreen extends Screen {
    private static final Gson JSON=new Gson();
    private static final int W=704,H=382;
    private static final int[] TIMES={30,60,90,120,180,240,300,450,600,900,1200,1800};
    private final OperationsScreen parent;
    private final List<Area> areas=new ArrayList<>();
    private record Area(int x,int y,int w,Runnable click){}
    private Panel state;
    private String previous="",notice="",confirm="";
    private long noticeUntil,confirmUntil,selection;
    private int selectedItem;
    private int from,to=1,count=1,timeout=4,priority,guard,limit=20,mx,my;
    private boolean heavy,ford,mark;
    private float scale,ox,oy;
    private GuiGraphics g;

    WithdrawalScreen(OperationsScreen parent){
        super(Component.literal("Приказ об отходе"));
        this.parent=parent;
    }
    void feedback(String msg){notice=msg;noticeUntil=System.currentTimeMillis()+4700;}
    @Override public boolean isPauseScreen(){return false;}
    @Override public void onClose(){minecraft.setScreen(parent);}
    @Override protected void init(){
        scale=(float)Math.min(width/(W+6.),height/(H+6.));
        ox=(width-W*scale)*.5f;
        oy=(height-H*scale)*.5f;
    }
    private void update(){
        if(board==null || board.withdrawal()==null || board.withdrawal().isEmpty())return;
        if(!board.withdrawal().equals(previous)){
            var fresh=JSON.fromJson(board.withdrawal(),Panel.class);
            boolean newOrder=fresh.active() && (state==null || !state.active() || state.started()!=fresh.started());
            if(newOrder){
                selection=0;
                from=index(fresh,fresh.from());
                to=index(fresh,fresh.to());
                ford=fresh.ford();
                heavy=fresh.heavy();
                count=fresh.count();
                limit=fresh.limit();
                for(int i=0;i<TIMES.length;i++)if(TIMES[i]==fresh.seconds())timeout=i;
            }
            if(newOrder || fresh.active() && fresh.preferred()!=state.preferred())
                priority=fresh.preferred()==null?0:fresh.preferred().ordinal()+1;
            state=fresh;
            previous=board.withdrawal();
        }
    }
    private static int index(Panel panel,int id){
        for(int i=0;i<panel.sites().size();i++)if(panel.sites().get(i).id()==id)return i;
        return 0;
    }
    private String route(){return ford?"ford":"bridge";}
    private Item item(){return priority==0?null:Item.values()[priority-1];}
    private String goods(){return priority==0?"auto":item().name().toLowerCase(Locale.ROOT);}
    private void send(String command){
        confirm="";
        parent.send("withdraw "+command);
    }
    private void confirm(String command,String prompt){
        long now=System.currentTimeMillis();
        if(confirm.equals(command) && now<=confirmUntil){send(command);return;}
        confirm=command;
        confirmUntil=now+4000;
        feedback(prompt+" • нажмите повторно");
    }
    private void button(String value,int x,int y,int w,int color,Runnable click){
        boolean over=click!=null && hit(mx,my,x,y,w,19);
        panel(g,x,y,w,19,over?HOVER:click==null?INK:SURFACE,over?color:LINE);
        mid(g,fit(value,w-8),x+w/2,y+6,click==null?EDGE:over?PAPER:color);
        if(click!=null)areas.add(new Area(x,y,w,click));
    }
    private void row(int i,String title,String value,boolean enable,java.util.function.IntConsumer swap){
        int y=59+i*25;
        text(g,title,21,y+6,SOFT);
        button("‹",123,y,19,GOLD,enable?()->swap.accept(-1):null);
        mid(g,fit(value,158),226,y+6,enable?PAPER:SOFT);
        button("›",310,y,19,GOLD,enable?()->swap.accept(1):null);
    }
    private static String label(Bay s){
        return "№"+s.id()+" · "+s.x()+" "+s.z()+" · "+(s.open()?s.used()+"/"+s.slots():s.evacuated()?"выведен":"закрыт");
    }
    private void form(){
        int n=state.sites().size();
        from=Math.floorMod(from,n);
        to=Math.floorMod(to,n);
        guard=Math.floorMod(guard,board.squads().size()+1);
        boolean edit=!state.active();
        Bay src=state.sites().get(from),dst=state.sites().get(to);
        int slots=heavy?40:20;
        row(0,"Склад отправки",label(src),edit,d->from=Math.floorMod(from+d,n));
        row(1,"Склад приёма",label(dst),true,d->to=Math.floorMod(to+d,n));
        row(2,"Крайний срок",(edit?TIMES[timeout]:state.seconds())+" с",edit,d->timeout=Math.floorMod(timeout+d,TIMES.length));
        row(3,"Транспорт",count==0?"Пешком • без груза":count+" × "+(heavy?"тяжёлая":"конная"),edit,d->{
            int i=Math.floorMod((count==0?6:count-1+(heavy?3:0))+d,7);
            count=i==6?0:i%3+1;
            heavy=i>=3 && i<6;
            limit=heavy?40:20;
        });
        row(4,"Мест на рейс",count==0?"—":limit+" / "+slots,edit && count>0,d->limit=1+Math.floorMod(limit-1+d*(hasShiftDown()?5:1),slots));
        row(5,"Первый путь",ford?"Западный брод":"Мост",true,d->ford=!ford);
        boolean pending=!state.queued().isEmpty();
        row(6,"После раненых",priority==0?"По срочности":Logistics.name(item()),edit || pending,d->{
            do priority=Math.floorMod(priority+d,Item.values().length+1);
            while(!edit && priority>0 && !state.queued().contains(item()));
        });
        long squad=guard==0?0:board.squads().get(guard-1);
        String cover=state.guards().isEmpty()?"Нет":"Отряды "+state.guards();
        row(7,"Прикрытие",edit?(guard==0?"Гарнизон при отходе":"Отряд №"+squad):cover,edit,
                d->guard=Math.floorMod(guard+d,board.squads().size()+1));
        boolean use=mark && parent.map.tx>=0;
        int rx=use?parent.map.tx:dst.x(),rz=use?parent.map.tz:dst.z();
        row(8,"Сбор",edit?(use?"Метка ":"Склад ")+rx+" "+rz:state.x()+" "+state.z(),
                edit && parent.map.tx>=0,d->mark=!mark);
        if(edit){
            String opts=" "+src.id()+" "+dst.id()+" "+TIMES[timeout]+" "+count+" "+route()+" "+limit+" "+goods()
                    +" "+squad+" "+rx+" "+rz+" "+(heavy?"heavy":"wagon");
            boolean ready=src.id()!=dst.id() && dst.open() && (src.open() || src.evacuated());
            button("Вывезти имущество",21,298,148,SEA,ready && count>0?()->send("move"+opts):null);
            button("Оставить базу",174,298,155,RED,ready?()->confirm("base"+opts,"Работы остановятся, рейсы сменят адрес"):null);
            button("Возобновить работу №"+src.id(),21,323,308,GOLD,src.evacuated()?()->send("reopen "+src.id()):null);
        } else {
            button("Изменить путь и склад",21,298,160,SEA,()->send("route "+route()+" "+dst.id()));
            button("Сменить приоритет",186,298,143,GOLD,pending && item()!=state.preferred()
                    && (priority==0 || state.queued().contains(item()))?()->send("priority "+goods()):null);
            button("Срочный выход",21,323,148,RED,()->confirm("rush","Новые погрузки прекратятся"));
            button("Отменить погрузку",174,323,155,GOLD,()->send("cancel"));
        }
    }
    private void report(){
        int y=61;
        for(var line:state.report()){
            text(g,fit(line,322),359,y,y==61?GOLD:PAPER);
            y+=14;
        }
        if(!state.active()){
            y=Math.max(y+8,137);
            for(String s:List.of("В первую очередь вывозим стабилизированных.",
                    "Носилки занимают два места. Приём в госпитале",
                    "зависит от контроля территории и свободных коек.",
                    "","Повозки идут со склада приёма к месту погрузки.",
                    "Заложите время на путь и две секунды на ящик.",
                    "Запасной лазарет можно развернуть у склада приёма.",
                    "","Чтобы выбрать свой рубеж сбора, отметьте его",
                    "в штабе до открытия этого окна.")){
                text(g,fit(s,321),359,y,SOFT);y+=14;
            }
            return;
        }
        y=137;
        for(var c:state.wagons()){
            if(c.relief())continue;
            panel(g,357,y,328,66,INK,c.broken()?RED:LINE);
            icon(g,"wagon",369,y+11,c.broken()?RED:SEA);
            String name="№"+c.id()+" · "+c.phase()+" · "+(c.boxes()+2*c.passengers())+" мест";
            text(g,fit(name,226),380,y+7,PAPER);
            end(g,c.seconds()<0?"стоит":c.seconds()+" с",677,y+7,GOLD);
            var transfer=state.transfers().stream().filter(t->t.wagon()==c.id()).findFirst().orElse(null);
            String cargo=c.manifest().isBlank()?"В очереди "+c.reserved()+" мест":c.manifest();
            if(transfer!=null)cargo=(transfer.ordered()?"В №":"Попутка №")+transfer.receiver()+" · "+transfer.boxes()
                    +" ящ. · ≈ "+transfer.seconds()+" с · "+transfer.first();
            if(transfer==null || transfer.ordered())text(g,fit(cargo,312),365,y+22,transfer==null?SOFT:GOLD);
            if(c.broken()){
                boolean command=!board.paused() && !board.field().casualty() && (board.leader()
                        || minecraft.player!=null && minecraft.player.getGameProfile().getName().equals(board.field().deputy()));
                boolean canHelp=command && state.wagons().stream().noneMatch(w->w.relief() && w.id()==100+c.id());
                String repair="repair "+c.id(),tow="tow "+c.id();
                boolean ordered=transfer!=null && transfer.ordered();
                button("Мастер",365,y+38,82,SEA,!canHelp?null:ordered?
                        ()->confirm(repair,"Отменить перегрузку и выслать мастера?"):()->send(repair));
                button("Буксир",452,y+38,82,GOLD,!canHelp?null:ordered?
                        ()->confirm(tow,"Отменить перегрузку и выслать буксир?"):()->send(tow));
                if(transfer==null || ordered) {
                    button(ordered?"Ждём №"+transfer.receiver():"Нет попутки",539,y+38,136,SEA,null);
                } else {
                    int choices=transfer.choices().size();
                    int pick=selection==transfer.incident()?selectedItem%choices:0;
                    var first=transfer.choices().get(pick);
                    String summary="До "+transfer.boxes()+" ящ. · ≈ "+transfer.seconds()+" с";
                    text(g,fit(summary,117),365,y+22,GOLD);
                    String label=choices>1?"Сначала · "+Logistics.name(first)+"  ›":transfer.first();
                    button(label,487,y+17,188,GOLD,command && choices>1?()->{
                        selection=transfer.incident();
                        selectedItem=(pick+1)%choices;
                    }:null);
                    button("Перегрузить в №"+transfer.receiver(),539,y+38,136,SEA,
                            command?()->send(transfer.command(first)):null);
                }
            } else {
                text(g,(int)c.x()+" "+(int)c.z()+" · "+(c.ford()?"брод":"дорога"),365,y+44,SEA);
                button("Отправить сейчас",523,y+38,152,GOLD,c.loading()?()->send("send "+c.id()):null);
            }
            y+=69;
        }
    }
    @Override public void render(GuiGraphics graphics,int mouseX,int mouseY,float delta){
        if(board==null || !board.member() || !board.phase().equals("ACTIVE")){onClose();return;}
        update();
        areas.clear();
        this.g=graphics;
        mx=(int)((mouseX-ox)/scale);my=(int)((mouseY-oy)/scale);
        box(g,0,0,width,height,0xda061014);
        g.pose().pushPose();
        g.pose().translate(ox,oy,0);
        g.pose().scale(scale,scale,1);
        brass(g,0,0,W,H);
        panel(g,10,35,330,317,PANEL,LINE);
        panel(g,347,35,347,317,PANEL,LINE);
        icon(g,"wagon",22,17,GOLD);
        bold(g,"ЭВАКУАЦИЯ БАЗЫ",35,13,PAPER);
        text(g,Board.time(board.ticks()),192,13,SOFT);
        if(state!=null && !state.sites().isEmpty()){
            if(state.field()<0){
                var dest=state.sites().get(Math.floorMod(to,state.sites().size()));
                button("Лазарет у склада №"+dest.id()+" · 8 строймат. + 2 бинта",259,8,318,GOLD,
                        dest.id()>0 && dest.open() && dest.slots()>=8 ?
                        ()->confirm("ward "+dest.id(),"Оборудовать две койки у склада №"+dest.id()+"?"):null);
            }else{
                button(state.preferField()?"Сначала лазарет":"Сначала госпиталь",239,8,133,SEA,
                        ()->send("ward "+(state.preferField()?"main":"field")));
                String caption="Лазарет №"+state.field()+" · "+(state.open()?
                        "своб. "+state.free()+"/2 · бинты "+state.bandages():"закрыт");
                text(g,fit(caption,202),381,13,state.open() && state.bandages()>0?PAPER:RED);
            }
        }
        button("К штабу",589,8,105,PAPER,this::onClose);
        text(g,"ПРИКАЗ",21,44,GOLD);
        text(g,"СВОДКА КОЛОННЫ",359,44,GOLD);
        if(state!=null && state.sites().size()>=2){form();report();}
        else text(g,"Нужны два склада",22,67,SOFT);
        boolean show=System.currentTimeMillis()<noticeUntil;
        text(g,fit(show?notice:"Раненые · 6 с на носилки     Ящики · 2 с на место     Shift + стрелка · менять лимит на 5",665),17,363,show?GOLD:SOFT);
        g.pose().popPose();
    }
    @Override public boolean mouseClicked(double x,double y,int button){
        if(button==0)for(var a:areas)if(hit((x-ox)/scale,(y-oy)/scale,a.x,a.y,a.w,19)){
            a.click.run();return true;
        }
        return false;
    }
}
