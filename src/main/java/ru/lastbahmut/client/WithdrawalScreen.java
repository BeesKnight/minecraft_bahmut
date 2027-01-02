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
import ru.lastbahmut.economy.Logistics;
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
    private final List<Area> areas=new ArrayList<>();
    private record Area(int x,int y,int w,String label,Runnable click){}
    private static final WithdrawalMemory memory=new WithdrawalMemory();
    private int focus=-1;
    private boolean pressed;
    private long rendered=-1;
    private List<Long> roster=List.of();
    private Draft requested;
    private long previousPreview;
    private Preview review;
    private Panel state;
    private String previous="",notice="",confirm="";
    private long noticeUntil,confirmUntil,selection;
    private int selectedItem;
    private int from,to=1,count=1,seconds=180,priority,limit=20,mx,my,markX=-1,markZ=-1;
    private long guard;
    private boolean heavy,ford;
    private float scale,ox,oy;
    private GuiGraphics g;

    WithdrawalScreen(OperationsScreen parent){
        super(Component.literal("Приказ об отходе"));
        this.parent=parent;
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
        if(state!=null && state.canCommand() && !state.active() && bay(to)!=null)
            memory.remember(campaign,member,draft());
        minecraft.setScreen(parent);
    }

    @Override protected void init(){
        scale=(float)Math.min(width/(W+6.),height/(H+6.));
        ox=(width-W*scale)*.5f;
        oy=(height-H*scale)*.5f;
    }
    private void update(){
        if(board==null || board.withdrawal()==null || board.withdrawal().isEmpty())return;
        if(!board.withdrawal().equals(previous)){
            var fresh=JSON.fromJson(board.withdrawal(),Panel.class);
            boolean initial=state==null;
            boolean newOrder=fresh.active() && (initial || !state.active() || state.started()!=fresh.started());
            if(initial && !fresh.active() && !fresh.sites().isEmpty()) {
                var p=minecraft.player;
                int nearby=fresh.sites().stream().filter(s->p.distanceToSqr(s.x()+.5,64,s.z()+.5)<=24*24)
                        .min(java.util.Comparator.comparingDouble(s->p.distanceToSqr(s.x()+.5,64,s.z()+.5)))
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
                focus=0;
                noticeUntil=0;
                confirm="";
            }
        }
    }
    private void dismiss() {
        requested=null;
        review=null;
        confirm="";
        focus=-1;
        areas.clear();
    }
    private void decline() {
        var old=review;
        dismiss();
        if(old!=null && board!=null && campaign.equals(board.campaignId())
                && member==board.field().number() && board.ticks()<old.expires())send(old.dismiss());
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
        requested=draft;
        previousPreview=state.preview()==null?0:state.preview().id();
        send("base "+draft.options());
    }
    private String route(){return ford?"ford":"bridge";}
    private Item item(){return priority==0?null:Item.values()[priority-1];}
    private String goods(){return priority==0?"auto":item().name().toLowerCase(Locale.ROOT);}
    private void send(String command){
        if(state==null || !state.canCommand())return;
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
        if(state==null || !state.canCommand() || requested!=null)click=null;
        control(value,x,y,w,color,click);
    }
    private void control(String value,int x,int y,int w,int color,Runnable click){
        boolean selected=click!=null && focus==areas.size();
        boolean over=click!=null && (selected || hit(mx,my,x,y,w,19));
        panel(g,x,y,w,19,over?HOVER:click==null?INK:SURFACE,over?color:LINE);
        if(selected)corners(g,x,y,w,19);
        mid(g,fit(value,w-8),x+w/2,y+6,click==null?EDGE:over?PAPER:color);
        if(click!=null)areas.add(new Area(x,y,w,value,click));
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
        var ids=state.sites().stream().map(Bay::id).toList();
        boolean edit=!state.active();
        Bay src=bay(from),dst=bay(to);
        int slots=heavy?40:20;
        row(0,"Склад отправки",src==null?"Нет склада №"+from:label(src),edit,d->from=WithdrawalMemory.cycle(ids,from,d));
        String issue=dst==null?"Нет склада":dst.destinationIssue(from);
        row(1,"Склад приёма",issue.isEmpty()?label(dst):"№"+to+" · "+issue,true,d->to=WithdrawalMemory.cycle(ids,to,d));
        row(2,"Крайний срок",(edit?seconds:state.seconds())+" с",edit,d->seconds=WithdrawalMemory.cycle(TIMES,seconds,d));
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
        var guards=new ArrayList<>(List.of(0L));
        for(var id:board.squads()) {
            var detail=board.field().commands().get(id);
            if(detail!=null && !detail.demobilizing())guards.add(id);
        }
        String cover=state.guards().isEmpty()?"Нет":"Отряды "+state.guards();
        String choice=guard==0?"Гарнизон при отходе":guards.contains(guard)?"Отряд №"+guard:"Нет отряда №"+guard;
        row(7,"Прикрытие",edit?choice:cover,edit && (guard!=0 || guards.size()>1),d->guard=WithdrawalMemory.cycle(guards,guard,d));
        var draft=draft();
        row(8,"Сбор",edit?(markX>=0?"Метка ":"Склад ")+draft.x()+" "+draft.z():state.x()+" "+state.z(),
                edit && (markX>=0 || parent.map.tx>=0),d->{
                    if(markX>=0)markX=markZ=-1;
                    else {markX=parent.map.tx;markZ=parent.map.tz;}
                });
        boolean available=issue.isEmpty();
        if(edit){
            boolean ready=available && src!=null && (src.open() || src.evacuated()) && guards.contains(guard);
            var saved=state.drafts().stream().filter(d->d.from()==from).findFirst().orElse(null);
            button("Вывезти имущество",21,298,148,SEA,ready && count>0?()->send("move "+draft.options()):null);
            button("Расчёт отхода",174,298,155,GOLD,ready && src.open() && requested==null?()->preview(draft):null);
            if(src!=null && src.evacuated())
                button("Открыть склад №"+from,21,323,148,GOLD,()->send("reopen "+from));
            else button(saved==null?"Сохранить план":"Обновить план",21,323,148,GOLD,
                    ready && !draft.equals(saved)?()->send("draft "+draft.options()):null);
            button("Взять план №"+from,174,323,155,SEA,saved!=null && !draft.equals(saved)?()->restore(saved,state):null);
        } else {
            button("Изменить путь и склад",21,298,160,SEA,available?()->send("route "+route()+" "+to):null);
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
                boolean command=state.canCommand();
                var store=bay(state.to());
                int reserve=board.field().workshop().reserve();
                boolean travelling=state.wagons().stream().anyMatch(w->w.relief() && w.id()==100+c.id());
                String issue=travelling?"В пути":store==null?"Нет склада":store.reliefIssue(reserve,true);
                String missing=issue.isEmpty()?store.reliefIssue(reserve,false):issue;
                String repair="repair "+c.id(),tow="tow "+c.id();
                boolean ordered=transfer!=null && transfer.ordered();
                button(missing.isEmpty()?"Мастер":missing,365,y+38,82,SEA,!missing.isEmpty()?null:ordered?
                        ()->confirm(repair,"Отменить перегрузку и выслать мастера?"):()->send(repair));
                button(issue.isEmpty()?"Буксир":issue,452,y+38,82,GOLD,!issue.isEmpty()?null:ordered?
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
    private void confirmation(Preview offer) {
        brass(g,0,0,W,H);
        bold(g,"ОСТАВИТЬ БАЗУ",25,17,RED);
        end(g,"Проверка условий · ещё "+Math.ceilDiv(offer.expires()-board.ticks(),20)+" с",W-24,17,GOLD);
        panel(g,20,40,W-40,243,PANEL,LINE);
        int y=54;
        for(var line:offer.lines()) {
            text(g,fit(line,W-68),34,y,y==54?GOLD:PAPER);
            y+=17;
        }
        text(g,"Повторная проверка перед отправкой. Если условия изменились, нужен новый расчёт.",27,296,SOFT);
        button("Отмена · Esc",40,325,244,PAPER,this::decline);
        button("Подтвердить закрытие №"+offer.draft().from(),372,325,292,RED,()->{
            dismiss();
            send(offer.confirm());
        });
        text(g,"Tab · выбор     Enter · подтвердить выбранную кнопку",26,360,SOFT);
    }

    @Override public void render(GuiGraphics graphics,int mouseX,int mouseY,float delta){
        if(board==null || !board.member() || !board.phase().equals("ACTIVE") || minecraft.player==null
                || !campaign.equals(board.campaignId()) || member!=board.field().number() || board.withdrawal().isBlank()) {
            minecraft.setScreen(null);
            return;
        }
        var old=focus>=0 && focus<areas.size()?areas.get(focus):null;
        update();
        if(review!=null && (board.ticks()>=review.expires() || !minecraft.isWindowActive()))decline();
        areas.clear();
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
            g.pose().popPose();
            return;
        }
        brass(g,0,0,W,H);
        panel(g,10,35,330,317,PANEL,LINE);
        panel(g,347,35,347,317,PANEL,LINE);
        icon(g,"wagon",22,17,GOLD);
        bold(g,"ЭВАКУАЦИЯ БАЗЫ",35,13,PAPER);
        text(g,Board.time(board.ticks()),192,13,SOFT);
        if(state!=null && !state.sites().isEmpty()){
            if(state.field()<0){
                var dest=bay(to);
                if(dest!=null)button("Лазарет №"+dest.id()+" · "+(dest.ward().isEmpty()?
                        "8 строймат. + 2 бинта":dest.ward()),259,8,318,GOLD,dest.ward().isEmpty()?
                        ()->confirm("ward "+dest.id(),"Оборудовать две койки у склада №"+dest.id()+"?"):null);
            }else{
                button(state.preferField()?"Сначала лазарет":"Сначала госпиталь",239,8,133,SEA,
                        ()->send("ward "+(state.preferField()?"main":"field")));
                String caption="Лазарет №"+state.field()+" · "+(state.open()?
                        "своб. "+state.free()+"/2 · бинты "+state.bandages():"закрыт");
                text(g,fit(caption,202),381,13,state.open() && state.bandages()>0?PAPER:RED);
            }
        }
        control("К штабу",589,8,105,PAPER,this::onClose);
        text(g,"ПРИКАЗ",21,44,GOLD);
        text(g,"СВОДКА КОЛОННЫ",359,44,GOLD);
        if(state!=null && state.sites().size()>=2){form();report();}
        else text(g,"Нужны два склада",22,67,SOFT);
        boolean show=System.currentTimeMillis()<noticeUntil;
        String help=state==null || !state.canCommand()?"Только просмотр · приказы доступны действующему командиру и заместителю":
                requested!=null?"Штаб рассчитывает последствия отхода…":
                "Tab · выбор   Enter · действие   Shift · шаг 5 мест   Раненые · 6 с   Ящик · 2 с";
        text(g,fit(show?notice:help,665),17,363,show?GOLD:SOFT);
        g.pose().popPose();
        if(old!=null && (focus>=areas.size() || focus<0 || old.x!=areas.get(focus).x
                || old.y!=areas.get(focus).y || !old.label.equals(areas.get(focus).label)))focus=-1;
    }
    private void activate(Area area) {
        if(!minecraft.isWindowActive() || board==null || rendered!=board.revision()
                || !campaign.equals(board.campaignId()) || member!=board.field().number()
                || !roster.equals(board.squads()) || !previous.equals(board.withdrawal()))return;
        rendered=-1;
        area.click.run();
    }
    @Override public boolean mouseClicked(double x,double y,int button){
        if(button==0)for(var a:areas)if(hit((x-ox)/scale,(y-oy)/scale,a.x,a.y,a.w,19)){
            focus=-1;
            activate(a);return true;
        }
        return false;
    }
    private static boolean actionKey(int key) {
        return key==GLFW.GLFW_KEY_ENTER || key==GLFW.GLFW_KEY_KP_ENTER || key==GLFW.GLFW_KEY_SPACE;
    }
    @Override public boolean keyPressed(int key,int scan,int mods) {
        if(key==GLFW.GLFW_KEY_ESCAPE){onClose();return true;}
        if(key==GLFW.GLFW_KEY_TAB || key==GLFW.GLFW_KEY_LEFT || key==GLFW.GLFW_KEY_RIGHT
                || key==GLFW.GLFW_KEY_UP || key==GLFW.GLFW_KEY_DOWN) {
            boolean reverse=key==GLFW.GLFW_KEY_LEFT || key==GLFW.GLFW_KEY_UP || key==GLFW.GLFW_KEY_TAB && ((mods&GLFW.GLFW_MOD_SHIFT)!=0 || hasShiftDown());
            if(!areas.isEmpty())focus=Math.floorMod((focus<0 && reverse?0:focus)+(reverse?-1:1),areas.size());
            return true;
        }
        if(actionKey(key)) {
            if(!pressed && focus>=0 && focus<areas.size())activate(areas.get(focus));
            pressed=true;
            return true;
        }
        if(FrontClient.OPEN.matches(key,scan)){if(!FieldBindings.blocked(FrontClient.OPEN))onClose();return true;}
        if(FrontClient.MAP.matches(key,scan)){if(!FieldBindings.blocked(FrontClient.MAP))FrontClient.toggle();return true;}
        return super.keyPressed(key,scan,mods);
    }
    @Override public boolean keyReleased(int key,int scan,int mods) {
        if(actionKey(key))pressed=false;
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
