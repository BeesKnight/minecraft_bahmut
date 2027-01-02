package ru.lastbahmut.evacuation;

import ru.lastbahmut.maps.Grid;
import com.google.gson.Gson;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import ru.lastbahmut.economy.Depot;
import ru.lastbahmut.economy.Depot.Item;
import ru.lastbahmut.economy.Logistics;
import ru.lastbahmut.economy.Logistics.Store;
import ru.lastbahmut.front.Front;
import ru.lastbahmut.logistics.Transport;
import ru.lastbahmut.maps.BattleMap;
import ru.lastbahmut.medical.Rescue;
import ru.lastbahmut.military.Army;

/** One joint withdrawal order per team. Only the server tick transfers cargo or releases staff. */
public final class Withdrawal {
    private static final Gson JSON=new Gson();
    private static final int PATIENT=120, CRATE=40, REPAIR=600, RADIUS=32;
    private static final int SHIELD=12, REACH=2;
    private enum Stage {
        APPROACH("к погрузке"), LOAD("погрузка"), WARD("к госпиталю"), HANDOVER("носилки"),
        RETURN("на склад"), UNLOAD("выгрузка"), WAIT("нет приёмки"), DONE("прибыла");
        final String text;
        Stage(String text){this.text=text;}
    }
    private enum Help { NONE, KIT, TUG, TOWING }
    private record Box(Item item,int amount) {
        Map<Item,Integer> goods() {return Map.of(item,amount);}
    }
    private record Seat(long id,long deadline,double x,double z,int fetch,int carry) {
        int ticks(){return fetch+carry+PATIENT;}
    }
    private record Site(int x,int z) {}
    private record World(long now,BattleMap map,Front front,Army army,Depot depot,
                         Logistics stocks,Rescue rescue,Consumer<String> event) {
        Front.Point flag(int x,int z){return front.flag(Grid.slot(x,z,map));}
        boolean own(int x,int z){return flag(x,z).owner()==Front.HUMAN;}
        boolean usable(Store s){
            return s!=null && s.open() && own(s.x(),s.z()) && flag(s.x(),s.z()).ready(now);
        }
    }

    private static final class Cart {
        int id,work,crew,loaded,delivered,evacuated,fieldAdmissions,expired,repairs;
        final List<Long> crewIds = new ArrayList<>();
        transient ru.lastbahmut.maps.routing.Routing.Conditions clearance;
        long reliefId;
        boolean disabled,departed,destroy,toField;
        int lost;
        long secondHit;
        EvacRoute route,relief;
        Stage stage=Stage.APPROACH;
        Help help=Help.NONE;
        long protection;
        final List<Box> pending=new ArrayList<>(), onboard=new ArrayList<>();
        final List<Seat> waiting=new ArrayList<>(), riders=new ArrayList<>();
        long incident(){return secondHit*4+id;}
        int medical(){return id+100;}
        int used(){return onboard.size()+riders.size()*2;}
        int reserved(){return pending.size()+waiting.size()*2;}
        boolean loading(){return stage==Stage.APPROACH || stage==Stage.LOAD;}
        boolean active(){return stage!=Stage.DONE;}
        void staff(Army army) {
            for (int i = 0; i < crew; i++) crewIds.add(army.issueStaff("evacuation"));
        }
        void release(Army army) {
            for (long id : crewIds) army.releaseStaff(id);
            if (reliefId != 0) army.releaseStaff(reliefId);
            reliefId = 0;
        }
        String status(){
            if(!disabled)return help==Help.TOWING?"на буксире":stage.text;
            if(help==Help.KIT)return repairs>0?"ремонт "+((REPAIR-repairs+19)/20)+" с":"к месту поломки";
            return help==Help.TUG?"ждёт буксир":"повреждена";
        }
    }

    private final Map<Integer,Site> closed=new LinkedHashMap<>();
    private final List<Cart> carts=new ArrayList<>();
    private final Map<Integer,Integer> unloaded=new LinkedHashMap<>();
    private final List<Long> guards=new ArrayList<>(),escorts=new ArrayList<>();
    private int source,target,loadX,loadZ,rallyX,rallyZ,limit,remaining,excluded,planned,unassigned;
    private int assembled,injured,missing;
    private long recountUntil;
    private final List<Long> delayed=new ArrayList<>();
    private boolean base,ford,bridge,coverReleased,stopped;
    private Transport transport=Transport.WAGON;
    private Item preferred;
    private long started;
    private long deadline;
    private String outcome="";
    private transient long checkedAt;
    private transient ru.lastbahmut.campaign.Chronicle chronicle;
    private transient ru.lastbahmut.simulation.Navigation navigation;
    private long departure;
    private int initialTarget;
    private String dispatcher = "";

    public void chronicle(ru.lastbahmut.campaign.Chronicle value) {
        chronicle = value;
    }

    public void navigation(ru.lastbahmut.simulation.Navigation value) {
        navigation = java.util.Objects.requireNonNull(value);
    }
    // At most three carts per column. A pair always has exclusive use of both crews.
    private record Pickup(int from,int to,long incident,int work) {}
    private Pickup pickup;
    private long revision;

    /** A saved draft is not an order. It retains stable store and squad IDs across reloads. */
    public record Draft(int from,int to,int seconds,int count,boolean ford,int limit,Item preferred,
                        long cover,int x,int z,boolean heavy) {
        public String options() {
            return from+" "+to+" "+seconds+" "+count+" "+(ford?"ford":"bridge")+" "+limit
                    +" "+(preferred==null?"auto":preferred.name())+" "+cover+" "+x+" "+z+" "+(heavy?"heavy":"wagon");
        }
    }

    public record Preview(long id,long expires,Draft draft,List<String> lines) {
        public String confirm() {return "confirm "+id;}
        public String dismiss() {return "dismiss "+id;}
    }
    private record Guard(long id,List<Long> members,String order,double x,double z,
                         List<ru.lastbahmut.military.CommandPlan.Stage> queue) {}
    private record Terms(Map<Item,Integer> goods,List<Seat> passengers,int left,int missed,int crew,
                         boolean detour,boolean alreadyClosed,int room,List<Long> redirects,List<Guard> guards) {}
    private record Pending(Preview view,Terms terms) {}
    private final Map<String,Map<Integer,Draft>> drafts=new LinkedHashMap<>();
    private long nextPreview;
    // A restart never silently restores permission to close a base.
    private final transient Map<String,Pending> approvals=new LinkedHashMap<>();

    public void invalidatePreviews() {approvals.clear();}
    public void invalidatePreview(String player) {approvals.remove(player);}

    public Preview preview(String player,long now) {
        var q=approvals.get(player);
        return q==null || q.view.expires<=now || active()?null:q.view;
    }

    /** Server quote. Before the meeting the boxes remain physically on the damaged cart. */
    public record Transfer(int wagon,int receiver,long incident,long revision,int boxes,
                           String first,int seconds,boolean ordered,List<Item> choices) {
        public String command(){return command(choices.getFirst());}
        public String command(Item item){return "transfer "+wagon+" "+receiver+" "+incident+" "+revision+" "+item.name();}
    }
    private int room(Cart receiver) {
        return Math.min(limit,transport.slots())-receiver.used()-receiver.reserved();
    }
    private double distance(Cart broken,Cart receiver) {
        if(!broken.active() || !broken.disabled || broken.destroy || broken.help!=Help.NONE
                || broken.stage!=Stage.RETURN && broken.stage!=Stage.WARD && broken.stage!=Stage.HANDOVER
                || broken.onboard.isEmpty() || broken==receiver || receiver.disabled
                || receiver.destroy || receiver.help!=Help.NONE || receiver.stage!=Stage.RETURN
                || !receiver.riders.isEmpty() || room(receiver)<=0)return Double.POSITIVE_INFINITY;
        if (navigation == null) return receiver.route.distanceTo(broken.route.x,broken.route.z);
        if (receiver.route.staging() || broken.route.staging()) return Double.POSITIVE_INFINITY;
        double d = Math.hypot(receiver.route.x - broken.route.x, receiver.route.z - broken.route.z);
        // An offer is local to this column. The receiver still needs to reach the actual break.
        return d <= 96 && Math.abs(receiver.route.y - broken.route.y) <= 6 ? d : Double.POSITIVE_INFINITY;
    }
    private Transfer quote(Cart broken) {
        if(!broken.disabled || pickup!=null && pickup.from!=broken.id)return null;
        Cart best=null;
        double distance=Double.POSITIVE_INFINITY;
        for(var other:carts) {
            if(pickup!=null && other.id!=pickup.to)continue;
            double candidate=distance(broken,other);
            if(candidate<distance) {
                best=other;
                distance=candidate;
            }
        }
        if(best==null)return null;
        int boxes=Math.min(room(best),broken.onboard.size());
        var first=broken.onboard.getFirst();
        int work=pickup==null?0:pickup.work;
        int ticks=(int)Math.ceil(Math.max(0,distance-REACH)/speed(best))+boxes*CRATE-work;
        return new Transfer(broken.id,best.id,broken.incident(),revision,boxes,
                Logistics.name(first.item)+" ×"+first.amount,(ticks+19)/20,pickup!=null,
                broken.onboard.stream().map(Box::item).distinct().toList());
    }
    private List<Transfer> transfers() {
        var result=new ArrayList<Transfer>();
        for(var c:carts) {
            var offer=quote(c);
            if(offer!=null)result.add(offer);
        }
        return result;
    }
    private String transfer(String[] a,World w) {
        if(pickup!=null)return "Расчёт уже занят перегрузкой";
        if(a.length!=7)return "Выберите попутку в сводке колонны";
        var broken=cart(a);
        var offer=quote(broken);
        if(offer==null || offer.receiver!=number(a,3,1,carts.size(),0)
                || offer.incident!=Long.parseLong(a[4]) || revision!=Long.parseLong(a[5]))
            return "Встреча недоступна. Проверьте путь и свободные места";
        var first=item(a[6]);
        if(first==null || !offer.choices.contains(first))return "Этого груза нет в повозке";
        // Change handling order only. Nothing moves until both crews meet.
        broken.onboard.sort(Comparator.comparing(box->box.item!=first));
        pickup=new Pickup(offer.wagon,offer.receiver,offer.incident,0);
        revision++;
        String text="Попутка №"+offer.receiver+" заберёт до "+offer.boxes+" ящ. у №"+offer.wagon;
        w.event.accept(text);
        return text;
    }
    private void cancelPickup(Consumer<String> event) {
        if(pickup==null)return;
        event.accept("Встреча отменена. Непереданные ящики остались в повозке №"+pickup.from);
        pickup=null;
    }
    /** Running on the receiver's RETURN tick prevents movement during handling. */
    private boolean collect(Cart receiver,World w) {
        if(pickup==null || pickup.to!=receiver.id)return false;
        Cart broken=carts.get(pickup.from-1);
        double distance=distance(broken,receiver);
        if(!Double.isFinite(distance) || pickup.incident!=broken.incident()) {
            cancelPickup(w.event);
            return false;
        }
        if (navigation != null) {
            if (distance > 3.5 || Math.abs(receiver.route.y - broken.route.y) > 1
                    || !navigation.visible(receiver.route.x+.5,receiver.route.y+1,receiver.route.z+.5,
                            broken.route.x+.5,broken.route.y+1,broken.route.z+.5)) {
                if (!receiver.route.approach(navigation, Long.MIN_VALUE/16+200+receiver.id,
                        broken.route, speed(receiver), transport == Transport.HEAVY_WAGON,
                        point -> clearLane(receiver, false, point))) cancelPickup(w.event);
                return true;
            }
        } else if (distance>REACH) return false;
        if(pickup.work+1<CRATE) {
            pickup=new Pickup(broken.id,receiver.id,pickup.incident,pickup.work+1);
            return true;
        }
        var box=broken.onboard.removeFirst();
        broken.loaded--;
        receiver.onboard.add(box);
        receiver.loaded++;
        w.event.accept("Перегрузка №"+broken.id+" → №"+receiver.id+" · "+Logistics.name(box.item)+" ×"+box.amount);
        pickup=broken.onboard.isEmpty() || room(receiver)==0?null:new Pickup(broken.id,receiver.id,pickup.incident,0);
        return true;
    }

    public int staff(){
        int result=0;
        for(var c:carts)if(c.active())result+=c.crew+(c.help==Help.NONE?0:1);
        return result;
    }
    public boolean active(){for(var c:carts)if(c.active())return true;return false;}
    public boolean covers(long squad) {return active() && guards.contains(squad);}
    public boolean movingCasualties() {
        for(var c:carts)if(c.active() && !c.riders.isEmpty())return true;
        return false;
    }
    public record Breakdown(long incident,int wagon,int store,int x,int z,boolean kit,Transfer transfer) {}
    public List<Breakdown> breakdowns(Logistics stock) {
        if(!active() || !stock.supplied(target))return List.of();
        var result=new ArrayList<Breakdown>();
        for(var c:carts)if(c.active() && c.disabled && !c.destroy && c.help==Help.NONE
                && (pickup==null || pickup.from!=c.id))
            result.add(new Breakdown(c.incident(),c.id,target,(int)c.route.x,(int)c.route.z,
                    stock.available(target).getOrDefault(Item.REPAIR,0)>0,quote(c)));
        return result;
    }
    public String recovery() {
        if(deadline==0)return "";
        var result=new StringBuilder();
        unloaded.forEach((store,count)->result.append("Склад №").append(store).append(" · ").append(count).append(" ящ.  "));
        int hospital=0,field=0;
        for(var c:carts) {
            hospital+=c.evacuated-c.fieldAdmissions;
            field+=c.fieldAdmissions;
        }
        if(hospital>0)result.append("Передано в госпиталь ").append(hospital).append("  ");
        if(field>0)result.append("Передано в лазарет ").append(field).append("  ");
        if(assembled>0)result.append("На сборе ").append(assembled);
        return result.isEmpty()?"":"Вывоз №"+source+" · "+result.toString().strip();
    }
    public boolean closed(int x,int z) {
        for(var s:closed.values())if(Math.hypot(s.x-x,s.z-z)<=RADIUS)return true;
        return false;
    }
    public boolean closed(BattleMap map,String site){
        if(closed.isEmpty())return false;
        if(site.equals("coal") && !map.points().containsKey(site))site="mine";
        var p=map.points().get(site);
        return p!=null && closed(p.x(),p.z());
    }
    private static String arg(String[] a,int i,String fallback){return i<a.length?a[i]:fallback;}
    private static int number(String[] a,int i,int min,int max,int fallback){
        if(i>=a.length)return fallback;
        int n=Integer.parseInt(a[i]);
        if(n<min || n>max)throw new NumberFormatException();
        return n;
    }
    private static boolean route(String key){
        return switch(key){case "bridge" -> false;case "ford"->true;default->throw new NumberFormatException();};
    }
    private static boolean heavy(String key){
        return switch(key){case "wagon" -> false;case "heavy"->true;default->throw new NumberFormatException();};
    }
    public String execute(String player,String[] a,long now,BattleMap map,Front front,Army army,Depot depot,
                          Logistics stocks,Rescue rescue,Consumer<String> event) {
        World w=new World(now,map,front,army,depot,stocks,rescue,event);
        if(player==null || player.isBlank())return "Нет командира";
        try {
            String cmd=arg(a,1,"status");
            if(cmd.equals("status"))return String.join(" • ",report(now));
            if(cmd.equals("ward"))return rescue.ward(arg(a,2,"main"),stocks,map);
            if(cmd.equals("reopen")){
                int id=number(a,2,0,Integer.MAX_VALUE,source);
                if(!closed.containsKey(id))return "База не закрыта";
                if(active() && source==id)return "Дождитесь завершения рейса";
                var s=stocks.store(id);
                if(s==null || !w.own(s.x(),s.z()) || !w.flag(s.x(),s.z()).ready(now) || !stocks.reopen(id))
                    return "Нужны целый склад, контроль флага и открытая дорога";
                closed.remove(id);
                return "Работа базы №"+id+" возобновлена";
            }
            if(cmd.equals("confirm") || cmd.equals("dismiss")) {
                var previous=approvals.get(player);
                if(a.length!=3 || previous==null || !a[2].equals(Long.toString(previous.view.id)))
                    return "Нет вашего расчёта. Сначала запросите вывод базы.";
                approvals.remove(player);
                if(cmd.equals("dismiss"))return "Расчёт отменён. База продолжает работу.";
                if(now>=previous.view.expires)return "Срок расчёта истёк. Проверьте условия заново.";
                return start(player,("withdraw base "+previous.view.draft.options()).split(" "),w,previous);
            }
            if(cmd.equals("base") || cmd.equals("move") || cmd.equals("draft")) {
                approvals.remove(player);
                return start(player,a,w,null);
            }
            if(!active())return "Нет рейса. /lb withdraw move <склад> <куда> [сек] [повозки]";
            return switch(cmd){
                case "rush","cancel" -> {
                    stop(w,cmd.equals("rush")?"Срочный выход":"Дальнейшая погрузка отменена");
                    yield outcome;
                }
                case "send" -> {
                    Cart c=cart(a);
                    if(!c.loading() || c.disabled)yield "Эта повозка не может выйти";
                    depart(c,w);
                    releaseCoverIfReady(w);
                    yield "Повозка №"+c.id+" выслана";
                }
                case "route" -> reroute(a,w);
                case "transfer" -> transfer(a,w);
                case "repair","tow" -> help(cart(a),cmd.equals("tow"),w);
                case "priority" -> {
                    Item first=item(arg(a,2,""));
                    var queued=queued();
                    if(queued.isEmpty())yield "Все доступные ящики уже погружены";
                    if(first!=null && !queued.contains(first))yield "Этого груза нет в очереди";
                    preferred=first;
                    for(var c:carts)if(c.loading()){
                        var old=c.pending.isEmpty()?null:c.pending.getFirst();
                        c.pending.sort(Comparator.comparingInt((Box b)->b.item==first?-1:priority(b.item))
                                .thenComparing(b->b.item));
                        if(c.waiting.isEmpty() && old!=null && old!=c.pending.getFirst())c.work=0;
                    }
                    yield first==null?"Возвращён порядок по срочности":"В очереди после раненых — "+Logistics.name(first);
                }
                default -> "Команды — status, rush, cancel, send, route, priority, transfer, repair, tow, reopen";
            };
        }catch(NumberFormatException ex){return "Проверьте номера, срок в секундах, груз и путь bridge или ford";}
    }
    private Cart cart(String[] a){
        int num=number(a,2,1,carts.size(),1);
        return carts.get(num-1);
    }
    private static Item item(String name){
        if(name.equals("auto"))return null;
        for(var i:Item.values())if(i.name().equalsIgnoreCase(name))return i;
        throw new NumberFormatException();
    }

    private String start(String owner,String[] a,World w,Pending approved) {
        boolean full=!a[1].equals("move");
        if(active())return "Уже есть действующий приказ";
        if(a.length<4 || a.length==11 || a.length>13)
            return "/lb withdraw move|base <откуда> <куда> [сек] [повозки] [bridge|ford] [мест] [товар] [прикрытие] [X Z] [wagon|heavy]";
        int from=number(a,2,0,Integer.MAX_VALUE,-1), to=number(a,3,0,Integer.MAX_VALUE,-1);
        Store src=w.stocks.store(from), dst=w.stocks.store(to);
        if(from==to || src==null || dst==null)return "Укажите два разных склада";
        if(full && closed.containsKey(from))return "База уже закрыта. Доступен вывоз имущества.";
        if(!w.own(src.x(),src.z()) || (!src.open() && !closed.containsKey(from)))return "Исходный склад недоступен";
        if(!w.usable(dst))return "Склад назначения закрыт или отрезан";
        boolean big=heavy(arg(a,12,"wagon"));
        int seconds=number(a,4,10,1800,180), count=number(a,5,full?0:1,3,1);
        boolean west=route(arg(a,6,"bridge"));
        Transport type=big?Transport.HEAVY_WAGON:Transport.WAGON;
        int slots=number(a,7,1,type.slots(),type.slots());
        Item first=item(arg(a,8,"auto"));
        int cover=number(a,9,0,Integer.MAX_VALUE,0);
        int rx=number(a,10,0,w.map.width()-1,dst.x()),rz=number(a,11,0,w.map.length()-1,dst.z());
        if(!w.own(rx,rz))return "Сбор назначается в своей ячейке";
        if(cover>0){
            var s=w.army.squad(cover);
            if(s==null || !s.human || !s.controller().equals(owner) || s.demobilizing || w.army.lead(s)==null)
                return "Нужен собственный отряд прикрытия с сержантом, не на роспуске";
        }
        var draft=new Draft(from,to,seconds,count,west,slots,first,cover,rx,rz,big);
        if(a[1].equals("draft")) {
            drafts.computeIfAbsent(owner,k->new LinkedHashMap<>()).put(from,draft);
            return "План №"+from+" → №"+to+" сохранён. Погрузка не началась.";
        }
        var available=w.stocks.available(from);
        List<Cart> plan=new ArrayList<>();
        int dockX=dockX(src,w.map),dockZ=dockZ(src,w.map);
        for(int i=1;i<=count;i++){
            Cart c=new Cart();
            c.id=i;
            c.crew=big?3:2;
            c.route=new EvacRoute(dockX(dst,w.map),dockZ(dst,w.map));
            c.route.plot(w.map,west || !w.front.bridgeOpen(),dockX,dockZ);
            if (navigation != null) {
                if (!c.route.berth(navigation)) return "Нет свободного места для повозки на складе назначения";
                c.route.chooseDirect(navigation,c.id,false);
            }
            plan.add(c);
        }
        int missed=0;
        for(var p:w.rescue.patients()){
            if(p.phase()!=Rescue.Phase.STABLE || p.cart()!=0 || Math.hypot(p.x()-src.x(),p.z()-src.z())>RADIUS)continue;
            if(plan.isEmpty()){missed++;continue;}
            Cart c=plan.stream().min(Comparator.comparingInt(t->t.waiting.size())).orElseThrow();
            if(c.reserved()+2<=slots && type.fits(0,c.waiting.size()+1)){
                // Casualties by the ramp need no preliminary pickup. Distant litters are
                // retrieved by a real pair at 4 blocks/s out and 2.5 blocks/s on return.
                double d=Math.hypot(p.x()-dockX,p.z()-dockZ);
                c.waiting.add(new Seat(p.id(),p.deadline(),p.x(),p.z(),d<=3?0:(int)Math.ceil(5*d),
                        d<=3?0:(int)Math.ceil(8*d)));
            } else missed++;
        }
        List<Item> order=new ArrayList<>(List.of(Item.values()));
        order.sort(Comparator.comparingInt(i->i==first?-1:priority(i)));
        Map<Item,Integer> booking=new EnumMap<>(Item.class);
        int left=0,boxes=0;
        for(var i:order){
            int quantity=available.getOrDefault(i,0),unit=Logistics.units(i);
            while(quantity>0){
                if(plan.isEmpty()){left+=Math.ceilDiv(quantity,unit);break;}
                Cart c=plan.stream().min(Comparator.comparingInt(Cart::reserved)).orElseThrow();
                if(c.reserved()>=slots){left+=Math.ceilDiv(quantity,unit);break;}
                int n=Math.min(quantity,unit);
                c.pending.add(new Box(i,n));
                booking.merge(i,n,Integer::sum);
                quantity-=n;
                boxes++;
            }
        }
        plan.removeIf(c->c.reserved()==0);
        if(plan.isEmpty() && !full)return "Нет доступных ящиков или стабилизированных раненых у базы";
        int crew=0;
        for(var c:plan){
            if(!c.waiting.isEmpty())c.crew++;
            crew+=c.crew;
        }
        if(w.depot.reserve()<crew)return "Для рейса нужно "+crew+" из резерва. Уменьшите число повозок";
        var covering=new ArrayList<Army.Squad>();
        for(var s:w.army.squads()) {
            if(!s.human || (s.id!=cover && !(full && s.owner.equals(Army.GUARD))))continue;
            if(w.army.lead(s)==null || s.id!=cover && Math.hypot(s.x-src.x(),s.z-src.z())>RADIUS)continue;
            covering.add(s);
        }
        if(full) {
            var views=ru.lastbahmut.military.CommandPlan.views(w.army,owner,w.now);
            var protection=covering.stream().map(s->new Guard(s.id,List.copyOf(s.members),s.action,
                    s.pinned()?s.x:0,s.pinned()?s.z:0,
                    views.containsKey(s.id)?views.get(s.id).queue():List.of())).toList();
            var passengers=plan.stream().flatMap(c->c.waiting.stream()).toList();
            var redirects=w.stocks.trips().stream().filter(t->t.target()==from).map(t->t.id()).sorted().toList();
            int room=dst.slots()-Logistics.slots(dst.goods());
            boolean detour=plan.stream().anyMatch(c->c.route.detour);
            var terms=new Terms(Map.copyOf(booking),passengers,left,missed,crew,detour,closed.containsKey(from),
                    room,redirects,protection);
            if(approved==null) {
                int lostSteps=protection.stream().mapToInt(g->g.queue.size()).sum();
                int load=plan.stream().mapToInt(c->loadTicks(c)+(int)Math.ceil(c.route.remaining()/(big?.2:.3)))
                        .max().orElse(0);
                var lines=new ArrayList<String>();
                lines.add("Закрыть склад №"+from+" → №"+to);
                lines.add("Работы в радиусе "+RADIUS+" м остановятся.");
                lines.add("Рейсы пойдут к №"+to+" · в пути к №"+from+" сейчас "+redirects.size());
                lines.add("Повозки "+plan.size()+" · люди из резерва "+crew);
                lines.add("Раненые · места для "+passengers.size()+" · останутся "+missed);
                lines.add("Ящики · к погрузке "+boxes+" · останутся "+left);
                lines.add("Свободно мест в №"+to+" · "+room);
                if(boxes>room)lines.add("Груз может не поместиться на складе.");
                if(plan.isEmpty())lines.add("Пеший отход без груза и носилок.");
                else {
                    lines.add((detour?"Брод":"Дорога")+" · подъезд и погрузка ≈ "+Math.ceilDiv(load,20)+" с");
                    lines.add("Срок "+seconds+" с"+(load>seconds*20?" · часть останется у склада":""));
                }
                lines.add("Прикрытие · отрядов "+covering.size()+" · сбор "+rx+" / "+rz);
                if(cover>0)lines.add("Отряд №"+cover+" сменит приказ · снимется этапов "+lostSteps);
                var view=new Preview(++nextPreview,w.now+600,draft,List.copyOf(lines));
                approvals.put(owner,new Pending(view,terms));
                return String.join(" · ",lines)+" · Подтвердите /lb withdraw "+view.confirm();
            }
            if(!approved.terms.equals(terms))
                return "Груз, люди, путь или место приёма изменились. Запросите новый расчёт.";
        }
        if(!booking.isEmpty()) {
            boolean reserved = closed.containsKey(from) ? w.stocks.reserveEvacuation(from,booking)
                    : w.stocks.reserve(from,booking);
            if(!reserved)return "Груз уже занят";
        }
        if(full && !closed.containsKey(from) && !w.stocks.close(from,to)){
            if(!booking.isEmpty())w.stocks.release(from,booking);
            return "Не удалось перенаправить рейсы";
        }
        if(crew>0 && !w.depot.enlist(crew,false))throw new IllegalStateException("Изменился резерв");
        for (var cart : plan) cart.staff(w.army);
        for(var c:plan)for(var seat:c.waiting)
            if(!w.rescue.reserveSeat(seat.id,c.medical()))throw new IllegalStateException("Изменилась бронь носилок");
        if(full)closed.put(from,new Site(src.x(),src.z()));
        approvals.clear();
        revision++;
        departure = revision;
        initialTarget = to;
        dispatcher = owner;
        carts.clear(); carts.addAll(plan);
        unloaded.clear();
        deadline=w.now+seconds*20L;
        started=w.now;
        preferred=first;
        stopped=coverReleased=false;
        bridge=w.front.bridgeOpen();
        source=from;target=to;loadX=dockX;loadZ=dockZ;
        base=full;ford=west;transport=type;limit=slots;
        rallyX=rx;rallyZ=rz;excluded=left;planned=boxes;unassigned=missed;remaining=0;
        outcome="";
        guards.clear();escorts.clear();delayed.clear();
        assembled=injured=missing=0;
        recountUntil=deadline+18000;
        for(var s:covering){
            var leader=w.army.lead(s);
            guards.add(s.id);
            escorts.addAll(s.members);
            s.issue("cover",loadX,loadZ,leader);
        }
        String info=(base?"Общий отход":"Вывоз")+" №"+from+" → №"+to+" • "+boxes+" ящ. • сбор "+rx+" "+rz;
        w.event.accept(info);
        if(carts.isEmpty()){releaseCoverIfReady(w);outcome="База закрыта · пеший отход";}
        String forecast="";
        for(var c:carts){
            int load=loadTicks(c)+(int)Math.ceil(c.route.remaining()/speed(c));
            if(load>seconds*20){
                forecast=" • погрузка дольше срока, выйдем с частью груза";
                break;
            }
        }
        return info+" • не помещается "+left+" ящ., "+missed+" ран."+forecast;
    }

    private static int priority(Item i) {
        return switch(i){
            case BANDAGE -> 0;
            case REPAIR,KIT,ARMOUR -> 1;
            case SHELLS,ARROWS,CHARGE -> 2;
            case FOOD -> 3;
            default -> 4;
        };
    }
    private static int dockX(Store s,BattleMap map){return s.x();}
    private static int dockZ(Store s,BattleMap map){
        var rear=map.point("store");
        int z=s.x()==rear.x() && s.z()==rear.z()?s.z()-11:s.z();
        int river=map.point("bridge").z(), clearance=map.riverRadius()+3;
        return Math.abs(z-river)<clearance ? river+(z<river?-clearance:clearance) : z;
    }

    private boolean detour(){return ford || !bridge;}
    private double speed(Cart c){return (transport==Transport.WAGON?.3:.2)*(c.help==Help.TOWING?.5:1);}
    private boolean drive(Cart cart, boolean relief) {
        var route = relief ? cart.relief : cart.route;
        double velocity = relief ? .3 : speed(cart);
        if (navigation == null) return route.drive(velocity);
        if (!route.staging() && !route.path.isEmpty() && cart.stage == Stage.RETURN) {
            double heading = Math.toRadians(route.yaw);
            for (var other : carts) {
                if (other == cart || other.stage != Stage.RETURN || other.disabled || other.route.staging()) continue;
                double dx = other.route.x - route.x, dz = other.route.z - route.z;
                if (Math.hypot(dx, dz) < 3.5 && Math.abs(other.route.y - route.y) < 2
                        && -dx * Math.sin(heading) + dz * Math.cos(heading) > 0) return false;
            }
        }
        long key = Long.MIN_VALUE / 16 + cart.id + (relief ? 100 : 0);
        if (cart.clearance == null) cart.clearance = obstacles(cart);
        return route.advance(navigation,key,velocity,!relief && transport==Transport.HEAVY_WAGON,
                p -> clearLane(cart, relief, p), cart.clearance);
    }

    private ru.lastbahmut.maps.routing.Routing.Conditions obstacles(Cart current) {
        return new ru.lastbahmut.maps.routing.Routing.Conditions() {
            public boolean allows(int x,int y,int z) {
                for (var other : carts) {
                    if (other != current && other.active() && other.disabled
                            && Math.abs(other.route.y - y) < 2
                            && Math.hypot(other.route.x - x, other.route.z - z) < 1.55) return false;
                }
                return true;
            }
            public long revision() {
                long version = 0;
                for (var other : carts) if (other != current && other.active() && other.disabled)
                    version = 31 * version + other.secondHit;
                return version;
            }
        };
    }

    private boolean clearLane(Cart current, boolean relief, ru.lastbahmut.maps.routing.Routing.Position p) {
        for (var other : carts) {
            if (!other.active() || other == current) continue;
            if (collides(other.route, p)) return false;
            if (other.relief != null && collides(other.relief, p)) return false;
        }
        return true;
    }

    private static boolean collides(EvacRoute route, ru.lastbahmut.maps.routing.Routing.Position p) {
        return !route.staging() && Math.abs(route.y - p.y()) < 2
                && Math.hypot(route.x + .5 - p.x(), route.z + .5 - p.z()) < 3;
    }
    private boolean chooseField(World w){
        if(w.rescue.field()==null)return false;
        var site=w.map.point("hospital");
        boolean ready=w.own(site.x(),site.z()) && w.flag(site.x(),site.z()).ready(w.now);
        return w.rescue.useField(ready,w.stocks,w.map,w.now);
    }
    private static BattleMap.Point wardStop(World w,boolean field){
        return field?w.rescue.field().site().offset(0,0,-3):w.map.point("hospital").offset(0,0,-11);
    }
    private void plot(Cart c,World w){
        var dst=w.stocks.store(target);
        switch(c.stage){
            case APPROACH -> c.route.plot(w.map,detour(),loadX,loadZ);
            case WARD -> {
                c.toField=chooseField(w);
                var ward=wardStop(w,c.toField);
                c.route.plot(w.map,detour(),ward.x(),ward.z());
            }
            case RETURN -> c.route.plot(w.map,detour(),dockX(dst,w.map),dockZ(dst,w.map));
            default -> {}
        }
        if(c.relief!=null)c.relief.plot(w.map,detour(),c.route.x,c.route.z);
        if (navigation != null) {
            c.route.chooseDirect(navigation,c.id,c.stage==Stage.RETURN && target==initialTarget);
            if (c.relief != null) c.relief.chooseDirect(navigation,1,false);
        }
    }
    private String reroute(String[] a,World w) {
        boolean west=route(arg(a,2,""));
        int next=number(a,3,0,Integer.MAX_VALUE,target);
        if(next==source || !w.usable(w.stocks.store(next)))return "Укажите другой открытый склад в тылу";
        boolean changed=target!=next;
        if(changed || ford!=west) {
            cancelPickup(w.event);
            revision++;
        }
        target=next;
        ford=west;
        for(var c:carts)if(c.active()){
            if(changed && (c.stage==Stage.WAIT || c.stage==Stage.UNLOAD)){
                c.stage=Stage.RETURN;
                c.work=0;
            }
            plot(c,w);
        }
        return "Маршрут обновлён • "+(detour()?"брод":"мост")+" → №"+target;
    }
    private void releaseCoverIfReady(World w){
        if(coverReleased || carts.stream().anyMatch(c->c.loading() && !c.disabled) && w.now<deadline)return;
        coverReleased=true;
        for(long id:guards){
            var s=w.army.squad(id);
            if(s==null || !s.human || !s.action.equals("cover") || s.x!=loadX || s.z!=loadZ)continue;
            s.issue("retreat",rallyX,rallyZ,w.army.lead(s));
        }
        if(!guards.isEmpty())w.event.accept("Прикрытие снимается • сбор "+rallyX+" "+rallyZ);
        recount(w);
    }
    private void recount(World w){
        if(escorts.isEmpty())return;
        delayed.clear();
        assembled=injured=missing=0;
        for(long id:escorts){
            var f=w.army.fighter(id);
            if(f!=null){
                if(f.distance2(rallyX,rallyZ)<=SHIELD*SHIELD)assembled++;
                else delayed.add(id);
            } else if(w.rescue.wounded(id))injured++;
            else if(!w.army.veterans().contains(id))missing++;
        }
    }
    private void stop(World w,String reason){
        if(stopped)return;
        stopped=true;
        for(var c:carts)if(c.loading())depart(c,w);
        releaseCoverIfReady(w);
        outcome=reason+" • погруженное остаётся в колонне";
        w.event.accept(outcome);
    }
    private void depart(Cart c,World w){
        if(!c.loading())return;
        for(var b:c.pending)w.stocks.release(source,b.goods());
        remaining+=c.pending.size();
        c.pending.clear();
        for(var seat:c.waiting)w.rescue.disembark(seat.id,c.medical(),false);
        unassigned+=c.waiting.size();
        c.waiting.clear();
        c.work=0;
        c.departed=true;
        c.stage=c.riders.isEmpty()?Stage.RETURN:Stage.WARD;
        plot(c,w);
        w.event.accept("Обоз №"+c.id+(c.disabled?" ждёт помощи":" вышел")+" • "+c.onboard.size()+" ящ. и "+c.riders.size()+" ран.");
    }
    /** An immobilised wagon retains its real cargo. An empty team must reach it before towing. */
    public void impact(double x,double z,double radius,long now,Consumer<String> event){
        for(var c:carts)if(c.active() && !c.route.staging() && now>=c.protection
                && Math.hypot(x-c.route.x,z-c.route.z)<radius){
            if(c.disabled || c.help==Help.TOWING){
                if(now>=c.secondHit) {
                    if(pickup!=null && pickup.from==c.id)cancelPickup(event);
                    c.destroy=true;
                }
                continue;
            }
            if(pickup!=null && pickup.to==c.id)cancelPickup(event);
            c.disabled=true;
            c.secondHit=now+20;
            event.accept("Повозка №"+c.id+" обездвижена • Отход базы · мастер, буксир или попутка");
        }
    }
    private void wreck(Cart c,World w){
        if(c.loading())depart(c,w);
        Map<Item,Integer> goods=new EnumMap<>(Item.class);
        for(var b:c.onboard)goods.merge(b.item,b.amount,Integer::sum);
        goods.replaceAll((item,n)->(n+1)/2);
        if(!goods.isEmpty())w.stocks.wreck(c.route.x,c.route.z,goods);
        for(var seat:c.riders)w.rescue.disembark(seat.id,c.medical(),false);
        unassigned+=c.riders.size();
        c.riders.clear();
        c.lost=c.onboard.size();
        c.onboard.clear();
        w.depot.releaseStaff(c.crew+(c.help==Help.NONE?0:1));
        c.release(w.army);
        c.relief=null;
        c.disabled=c.destroy=false;
        c.help=Help.NONE;
        c.stage=Stage.DONE;
        w.event.accept("Повозка №"+c.id+" разбита • обломки у "+(int)c.route.x+" "+(int)c.route.z);
        if(!active())outcome="Рейс завершён с потерями";
    }
    private String help(Cart c,boolean tow,World w){
        if(!c.disabled || c.destroy || c.help!=Help.NONE)return "Этой повозке не нужна помощь или помощь уже в пути";
        Store s=w.stocks.store(target);
        if(!w.usable(s))return "Укажите доступный склад назначения";
        if(w.depot.reserve()<1)return "Нужен один свободный специалист";
        if(!tow && !w.stocks.withdraw(target,Map.of(Item.REPAIR,1)))return "На складе №"+target+" нужен ремонтный комплект";
        w.depot.enlist(1,false);
        c.reliefId = w.army.issueStaff("evacuation");
        if(pickup!=null && pickup.from==c.id)cancelPickup(w.event);
        c.help=tow?Help.TUG:Help.KIT;
        c.relief=new EvacRoute(dockX(s,w.map),dockZ(s,w.map));
        c.relief.plot(w.map,detour(),c.route.x,c.route.z);
        if (navigation != null) {
            c.relief.berth(navigation);
            c.relief.chooseDirect(navigation,1,false);
        }
        return (tow?"Пустой буксир":"Мастер с комплектом")+" выехал к повозке №"+c.id;
    }
    private void recover(Cart c,World w){
        if(c.relief==null)return;
        boolean travelling=!c.relief.path.isEmpty();
        if(!drive(c,true) || travelling && c.help==Help.KIT)return;
        if(c.help==Help.KIT && ++c.repairs<REPAIR)return;
        c.disabled=false;
        c.repairs=0;
        c.relief=null;
        c.protection=w.now+200;
        if(c.help==Help.TUG){
            c.help=Help.TOWING;
            if(c.loading())depart(c,w);
            w.event.accept("Повозка №"+c.id+" на буксире • скорость вдвое ниже");
        }else{
            c.help=Help.NONE;
            w.depot.releaseStaff(1);
            w.army.releaseStaff(c.reliefId);
            c.reliefId = 0;
            w.event.accept("Повозка №"+c.id+" отремонтирована");
        }
    }

    private static int loadTicks(Cart c){
        int ticks=c.pending.size()*CRATE;
        for(var s:c.waiting)ticks+=s.ticks();
        return ticks-c.work;
    }
    private void load(Cart c,World w){
        // Never delay an already seated patient for a crate or for a second litter
        // when there is no slack before the first hospital handover.
        if(!c.riders.isEmpty() && c.work==0){
            var ward=wardStop(w,chooseField(w));
            EvacRoute toWard=new EvacRoute(c.route.x,c.route.z);
            toWard.plot(w.map,detour(),ward.x(),ward.z());
            int next=c.waiting.isEmpty()?CRATE:c.waiting.getFirst().ticks();
            long handover=w.now+(long)Math.ceil(toWard.remaining()/speed(c));
            for(var rider:c.riders){
                handover+=PATIENT;
                if(handover+next>rider.deadline){
                    w.event.accept("№"+rider.id+" не может ждать • повозка выезжает досрочно");
                    depart(c,w);
                    return;
                }
            }
        }
        if(!c.waiting.isEmpty()){
            var seat=c.waiting.getFirst();
            c.work++;
            if(c.work>seat.fetch && seat.carry>0){
                double f=Math.min(1.0,(double)(c.work-seat.fetch)/seat.carry);
                w.rescue.carry(seat.id,c.medical(),seat.x+f*(c.route.x-seat.x),seat.z+f*(c.route.z-seat.z));
            }
            if(c.work<seat.ticks())return;
            c.waiting.removeFirst();
            c.riders.add(seat);
            w.rescue.board(seat.id,c.medical(),c.route.x,c.route.z);
        } else if(!c.pending.isEmpty()){
            if(++c.work<CRATE)return;
            Box b=c.pending.removeFirst();
            if(!w.stocks.evacuate(source,b.goods())){
                c.pending.addFirst(b);
                stop(w,"Склад недоступен");
                return;
            }
            c.loaded++;
            c.onboard.add(b);
        }
        c.work=0;
        if(c.reserved()==0)depart(c,w);
    }
    private void unload(Cart c,World w) {
        if(c.onboard.isEmpty()){
            finish(c,w);
            return;
        }
        if(c.stage==Stage.WAIT && w.now%20!=0)return;
        if(!w.usable(w.stocks.store(target))){
            c.stage=Stage.WAIT;
            return;
        }
        if(c.stage==Stage.WAIT && c.work<CRATE)c.stage=Stage.UNLOAD;
        if(c.work<CRATE && ++c.work<CRATE)return;
        if(!w.stocks.deposit(target,c.onboard.getFirst().goods())){
            if(c.stage!=Stage.WAIT)w.event.accept("Склад заполнен • смените адрес через /lb withdraw route bridge <склад>");
            c.stage=Stage.WAIT;
            return;
        }
        c.work=0;
        c.delivered++;
        unloaded.merge(target,1,Integer::sum);
        c.onboard.removeFirst();
        if (chronicle != null) chronicle.evacuation(w.now, departure, c.id, dispatcher, 1);
        c.stage=Stage.UNLOAD;
        if(c.onboard.isEmpty())finish(c,w);
    }
    private void finish(Cart c,World w) {
        w.depot.releaseStaff(c.crew+(c.help==Help.NONE?0:1));
        c.release(w.army);
        c.help=Help.NONE;
        c.stage=Stage.DONE;
        w.event.accept("Повозка №"+c.id+" прибыла • сдано "+c.delivered+" ящ., передано медикам "+c.evacuated+" ран.");
        if(!active())outcome="Рейс завершён";
    }

    private void updatePatients(Cart c,World w) {
        for(var patient:c.waiting)if(!w.rescue.assigned(patient.id,c.medical())){
            if(c.waiting.getFirst()==patient)c.work=0;
            c.expired++;
        }
        c.waiting.removeIf(p->!w.rescue.assigned(p.id,c.medical()));
        for(var patient:c.riders)if(!w.rescue.assigned(patient.id,c.medical())){
            if(c.stage==Stage.HANDOVER && c.riders.getFirst()==patient)c.work=0;
            c.expired++;
        }
        c.riders.removeIf(p->!w.rescue.assigned(p.id,c.medical()));
        if((c.stage==Stage.WARD || c.stage==Stage.HANDOVER) && c.riders.isEmpty()){
            c.stage=Stage.RETURN;
            c.work=0;
            plot(c,w);
        }
    }
    private void advance(Cart c,World w) {
        updatePatients(c,w);
        if(c.destroy){wreck(c,w);return;}
        if(c.disabled){
            // After one minute try the same dispatch as a manual tow, with the same crew and route.
            if(c.help==Help.NONE && w.now>=c.secondHit+1180 && (w.now-c.secondHit)%20==0
                    && w.stocks.supplied(target) && w.own((int)c.route.x,(int)c.route.z)
                    && w.flag((int)c.route.x,(int)c.route.z).ready(w.now) && w.depot.reserve()>0) {
                String result=help(c,true,w);
                if(c.help==Help.TUG)w.event.accept("Штатная буксировка · "+result);
            }
            recover(c,w);
            return;
        }
        if((c.stage==Stage.WARD && w.now%20==0 || c.stage==Stage.HANDOVER && c.work==0)
                && chooseField(w)!=c.toField){
            c.stage=Stage.WARD;
            plot(c,w);
            w.event.accept("Отход №"+c.id+" • новый адрес — "+(c.toField?"полевой лазарет":"госпиталь"));
        }
        switch(c.stage){
            case APPROACH -> {if(drive(c,false))c.stage=Stage.LOAD;}
            case LOAD -> load(c,w);
            case WARD -> {if(drive(c,false))c.stage=Stage.HANDOVER;}
            case HANDOVER -> {
                if(++c.work==PATIENT){
                    c.work=0;
                    var seat=c.riders.removeFirst();
                    w.rescue.disembark(seat.id,c.medical(),true,c.toField);
                    c.evacuated++;
                    if (chronicle != null) chronicle.evacuation(w.now, departure, c.id, dispatcher, 0);
                    if(c.toField)c.fieldAdmissions++;
                    if(c.riders.isEmpty()){
                        c.stage=Stage.RETURN;
                        plot(c,w);
                    }
                }
            }
            case RETURN -> {
                if(collect(c,w))break;
                if(drive(c,false)){
                    c.stage=Stage.UNLOAD;
                    if(c.onboard.isEmpty())finish(c,w);
                }
            }
            case UNLOAD,WAIT -> unload(c,w);
            case DONE -> {}
        }
        for(var seat:c.riders)w.rescue.board(seat.id,c.medical(),c.route.x,c.route.z);
    }
    public void tick(long now,BattleMap map,Front front,Army army,Depot depot,Logistics stocks,Rescue rescue,
                     Consumer<String> event) {
        boolean count=coverReleased && !escorts.isEmpty() && now<=recountUntil && now%20==0;
        if(!active() && !count)return;
        World w=new World(now,map,front,army,depot,stocks,rescue,event);
        if(count)recount(w);
        if(!active())return;
        if(bridge!=front.bridgeOpen()){
            cancelPickup(event);
            revision++;
            bridge=front.bridgeOpen();
            for(var c:carts)if(c.active())plot(c,w);
            if(!bridge && !ford)event.accept("Обоз меняет маршрут • запасная переправа на западе");
        }
        if(!stopped && carts.stream().anyMatch(Cart::loading)){
            var src=stocks.store(source);
            if(!w.own(src.x(),src.z()))stop(w,"Потерян исходный склад");
            else if(now>deadline)stop(w,"Срок выхода истёк");
        }
        for(var c:carts)if(c.active())advance(c,w);
        if(now==deadline && carts.stream().anyMatch(Cart::loading))stop(w,"Срок выхода истёк");
        releaseCoverIfReady(w);
    }

    public record Bay(int id,int x,int z,int slots,int used,boolean open,boolean evacuated,
                      String receiving,String ward,boolean repairKit) {
        public String destinationIssue(int from) {
            return from==id?"Тот же склад":receiving;
        }
        public String reliefIssue(int reserve,boolean tow) {
            if(!receiving.isEmpty())return receiving;
            if(reserve<=0)return "Нет резерва";
            return tow || repairKit?"":"Нет ремкомпл.";
        }
    }
    private Bay bay(Store site,Logistics logistics,BattleMap map,Front front,long now) {
        int id=site.id(),x=site.x(),z=site.z();
        var flag=front==null?null:front.flag(Grid.slot(x,z,map));
        String receiving="";
        if(!site.open())receiving="Закрыт";
        else if(flag!=null && flag.owner()!=Front.HUMAN)receiving="Нет контроля";
        else if(flag!=null && !flag.supplied())receiving="Нет снабжения";
        else if(flag!=null && !flag.ready(now))receiving="Флаг не готов";
        var free=site.open()?logistics.available(id):Map.<Item,Integer>of();
        String ward="";
        if(id<=0)ward="выберите местный склад";
        else if(!logistics.supplied(id))ward="нужен снабжаемый склад";
        else if(site.slots()<8)ward="нужен склад от 8 мест";
        else if(map!=null && (x<5 || x>=map.width()-5 || z<5 || z>=map.length()-5
                || Math.abs(z-map.point("bridge").z())<=map.riverRadius()+4))ward="нужен сухой берег";
        else if(free.getOrDefault(Item.MATERIAL,0)<8 || free.getOrDefault(Item.BANDAGE,0)<2)
            ward="нужны 8 строймат. и 2 бинта";
        return new Bay(id,x,z,site.slots(),site.open()?Logistics.slots(site.goods()):-1,site.open(),
                closed.containsKey(id),receiving,ward,free.getOrDefault(Item.REPAIR,0)>0);
    }
    public record Wagon(int id,double x,double y,double z,float yaw,String phase,int passengers,int boxes,int reserved,
                        long seconds,boolean broken,boolean relief,boolean loading,boolean ford,String manifest,
                        long tripId,List<Long> crewIds,ru.lastbahmut.maps.routing.Routing.Status routeStatus,
                        boolean staging, String labelKey, List<String> labelArgs) {
        public Wagon {
            crewIds = List.copyOf(crewIds);
            labelArgs = List.copyOf(labelArgs);
        }
        public long driverId() { return crewIds.getFirst(); }
    }
    public record Panel(List<Bay> sites,List<Wagon> wagons,List<String> report,boolean active,int from,int to,
                        int x,int z,long left,boolean ford,boolean heavy,long started,int seconds,int count,
                        int limit,Item preferred,List<Item> queued,List<Long> guards,int field,boolean preferField,
                        boolean open,int free,int bandages,List<Transfer> transfers,boolean canCommand,
                        List<Draft> drafts,Preview preview) {}
    private List<Item> queued(){
        var result=java.util.EnumSet.noneOf(Item.class);
        for(var c:carts)for(var b:c.pending)result.add(b.item);
        return List.copyOf(result);
    }
    private String manifest(Cart c){
        Map<Item,Integer> goods=new EnumMap<>(Item.class);
        for(var b:c.onboard)goods.merge(b.item,b.amount,Integer::sum);
        StringBuilder text=new StringBuilder();
        goods.forEach((i,n)->text.append(Logistics.name(i)).append(" ×").append(n).append("  "));
        if(!c.pending.isEmpty())text.append("далее ").append(Logistics.name(c.pending.getFirst().item));
        if(!c.waiting.isEmpty())text.append(" • ждут носилки ").append(c.waiting.size());
        return text.toString();
    }
    private String label(Cart c) {
        if (c.route.staging()) return "staging";
        if (c.disabled) {
            if (c.help==Help.KIT) return c.repairs>0 ? "repair" : "mechanic";
            return c.help==Help.TUG ? "waiting_tow" : "broken";
        }
        if (c.help==Help.TOWING) return "towing";
        if (c.route.status == ru.lastbahmut.maps.routing.Routing.Status.NO_PATH) return "no_path";
        if (pickup!=null && pickup.to==c.id) return pickup.work>0 ? "transfer" : "pickup";
        if (c.stage==Stage.WARD && c.toField) return "field";
        return c.stage.name().toLowerCase(java.util.Locale.ROOT);
    }

    public List<Wagon> wagons(){
        List<Wagon> result=new ArrayList<>();
        for(var c:carts)if(c.active()){
            long ticks=(long)Math.ceil(c.route.ticks(speed(c)));
            if(c.loading())ticks+=loadTicks(c);
            if(pickup!=null && pickup.to==c.id) {
                int boxes=Math.min(room(c),carts.get(pickup.from-1).onboard.size());
                ticks+=boxes*CRATE*2L-pickup.work;
            }
            if(c.stage==Stage.WARD || c.stage==Stage.HANDOVER)ticks+=c.riders.size()*PATIENT-c.work;
            if(c.stage==Stage.RETURN || c.stage==Stage.UNLOAD)ticks+=c.onboard.size()*CRATE-c.work;
            if(c.relief!=null)ticks+=(long)Math.ceil(c.relief.ticks(.3))+(c.help==Help.KIT?REPAIR-c.repairs:0);
            var crew = new ArrayList<>(c.crewIds);
            if (c.help == Help.TOWING) crew.add(c.reliefId);
            String state = label(c);
            var args = switch (state) {
                case "repair" -> List.of(Integer.toString(c.id), Integer.toString(Math.ceilDiv(REPAIR-c.repairs,20)));
                case "pickup" -> List.of(Integer.toString(c.id), Integer.toString(pickup.from));
                default -> List.of(Integer.toString(c.id));
            };
            result.add(new Wagon(c.id,c.route.x,c.route.y,c.route.z,c.route.yaw,
                    pickup!=null && pickup.to==c.id?(pickup.work>0?"перегрузка":"к №"+pickup.from):
                    c.stage==Stage.WARD && c.toField && !c.disabled?"в лазарет":c.status(),c.riders.size(),c.onboard.size(),
                    c.reserved(),c.disabled && c.relief==null || c.stage==Stage.WAIT?-1:(ticks+19)/20,c.disabled,
                    false,c.loading(),c.route.detour,manifest(c),departure*1000+c.id,List.copyOf(crew),c.route.status,
                    c.route.staging(),"lastbahmut.04.withdraw."+state,args));
            if(c.relief!=null)result.add(new Wagon(100+c.id,c.relief.x,c.relief.y,c.relief.z,c.relief.yaw,
                    c.help==Help.KIT?"мастер":"буксир",0,0,0,(long)Math.ceil(c.relief.ticks(.3)/20),
                    false,true,false,c.relief.detour,"",departure*1000+100+c.id,List.of(c.reliefId),c.relief.status,
                    c.relief.staging(),c.help==Help.KIT?"lastbahmut.04.withdraw.repair_cart":"lastbahmut.04.withdraw.tug",
                    List.of(Integer.toString(c.id))));
        }
        return result;
    }
    public List<String> report(long now){
        List<String> lines=new ArrayList<>();
        if(deadline==0)return List.of("Приказов на вывоз ещё нет");
        int loaded=0,delivered=0,admitted=0,expired=0,wrecked=0;
        for(var c:carts){loaded+=c.loaded;delivered+=c.delivered;admitted+=c.evacuated;expired+=c.expired;wrecked+=c.lost;}
        lines.add((base?"Отход":"Вывоз")+" №"+source+" → №"+target+" · "+(active()?
                "до выхода "+Math.max(0,(deadline-now+19)/20)+" с":outcome));
        lines.add("Ящики · погрузка "+loaded+"/"+planned+" · сдано "+delivered+" · осталось "+(remaining+excluded)+" · разбито "+wrecked);
        if(!unloaded.isEmpty() || admitted>0)lines.add(recovery());
        lines.add("Раненые · сдано "+admitted+" · не взяли "+unassigned+" · погибли до приёмки "+expired);
        if(!guards.isEmpty())lines.add(coverReleased?
                "Сбор "+assembled+"/"+escorts.size()+" · ранены "+injured+" · нет связи "+missing+" · отстали "+delayed:
                "Прикрытие "+guards+" · сбор "+rallyX+" "+rallyZ);
        if(active() && !outcome.isBlank())lines.add(outcome);
        return lines;
    }
    public String display(Logistics logistics,long now){
        return display(logistics,now,null);
    }
    public String display(Logistics logistics,long now,Rescue rescue){
        return display(logistics,now,rescue,"",false,null,null);
    }
    public String display(Logistics logistics,long now,Rescue rescue,String player,boolean canCommand,
                          BattleMap map,Front front){
        int field=rescue==null || rescue.field()==null?-1:rescue.field().store();
        var sites=logistics.stores().stream().map(s->bay(s,logistics,map,front,now)).toList();
        return JSON.toJson(new Panel(sites,wagons(),report(now),active(),source,target,rallyX,rallyZ,
                Math.max(0,(deadline-now+19)/20),ford,transport==Transport.HEAVY_WAGON,started,
                (int)((deadline-started)/20),carts.size(),limit,preferred,queued(),List.copyOf(guards),
                field,field>0 && rescue.prefersField(),field>0 && rescue.fieldOpen(logistics),
                field>0?rescue.freeFieldBeds(now):0,field>0 && rescue.fieldOpen(logistics)
                ?logistics.available(field).getOrDefault(Item.BANDAGE,0):0,transfers(),canCommand,
                canCommand?List.copyOf(drafts.getOrDefault(player,Map.of()).values()):List.of(),
                canCommand?preview(player,now):null));
    }

    private static void require(boolean valid){
        if(!valid)throw new IllegalArgumentException("Повреждён приказ об отходе");
    }
    private static void check(Box box){
        require(box.item!=null && box.amount>0 && box.amount<=Logistics.units(box.item));
    }
    public void validate(long now,BattleMap map,Front front,Army army,Logistics stocks) {
        checkedAt=now;
        require(nextPreview>=0 && nextPreview<Long.MAX_VALUE && drafts!=null);
        for(var entry:drafts.entrySet()) {
            require(entry.getKey()!=null && !entry.getKey().isBlank() && entry.getValue()!=null);
            for(var saved:entry.getValue().entrySet()) {
                var d=saved.getValue();
                require(d!=null && saved.getKey()==d.from && d.from>=0 && d.to>=0 && d.from!=d.to
                        && d.seconds>=10 && d.seconds<=1800 && d.count>=0 && d.count<=3
                        && d.limit>=1 && d.limit<=(d.heavy?40:20) && d.cover>=0
                        && EvacRoute.inside(map,d.x,d.z));
            }
        }
        for(var entry:closed.entrySet()){
            var store=stocks.store(entry.getKey());
            require(store!=null && !store.open() && store.x()==entry.getValue().x && store.z()==entry.getValue().z);
        }
        require(carts.size()<=3 && started>=0 && started<=now && deadline>=started && deadline<=started+36000
                && outcome!=null && outcome.length()<=256);
        require(revision>=0 && revision<Long.MAX_VALUE && (pickup==null || deadline>0));
        require(departure>=0 && departure<=revision && dispatcher!=null && dispatcher.length()<=128
                && (deadline==0 ? departure==0 && dispatcher.isEmpty() : departure>0 && !dispatcher.isBlank()));
        int delivered=0;
        for(var e:unloaded.entrySet()) {
            require(stocks.store(e.getKey())!=null && e.getValue()>0 && e.getValue()<=120);
            delivered+=e.getValue();
        }
        require(delivered==carts.stream().mapToInt(c->c.delivered).sum());
        if(deadline==0){require(carts.isEmpty() && guards.isEmpty() && closed.isEmpty());return;}
        Store s=stocks.store(source);
        require(s!=null && stocks.store(target)!=null && stocks.store(initialTarget)!=null
                && target!=source && loadX==dockX(s,map) && loadZ==dockZ(s,map)
                && EvacRoute.inside(map,rallyX,rallyZ) && (transport==Transport.WAGON || transport==Transport.HEAVY_WAGON)
                && limit>=1 && limit<=transport.slots() && (!active() || !base || closed.containsKey(source)));
        require(planned>=0 && planned<=120 && remaining>=0 && remaining<=planned && excluded>=0 && unassigned>=0);
        Map<Item,Integer> held=new EnumMap<>(Item.class);
        Set<Long> patientIds=new HashSet<>();
        Set<Long> crewIds=new HashSet<>();
        int count=remaining;
        for(int i=0;i<carts.size();i++){
            Cart c=carts.get(i);
            int min=transport==Transport.WAGON?2:3;
            require(c.crewIds.size()==c.crew && (c.reliefId!=0)==(c.help!=Help.NONE));
            for (long id : c.crewIds)
                require(crewIds.add(id) && (c.active() ? army.staff(id,"evacuation") : !army.staff(id,"evacuation")));
            if (c.reliefId!=0) require(crewIds.add(c.reliefId) && army.staff(c.reliefId,"evacuation"));
            require(c.id==i+1 && c.stage!=null && c.help!=null && c.route.valid(map) && c.crew>=min && c.crew<=min+1
                    && c.secondHit>=0 && c.secondHit<=now+20 && (!c.disabled || c.secondHit>0)
                    && c.repairs>=0 && c.repairs<REPAIR && c.work>=0 && c.work<1200 && c.loaded>=0
                    && c.loaded==c.onboard.size()+c.delivered+c.lost && c.lost>=0 && c.delivered>=0
                    && c.fieldAdmissions>=0 && c.fieldAdmissions<=c.evacuated && c.expired>=0
                    && c.used()+c.reserved()<=limit && transport.fits(c.pending.size()+c.onboard.size(),c.waiting.size()+c.riders.size())
                    && c.departed!=c.loading() && (c.loading() || c.reserved()==0)
                    && (c.active() || c.used()==0 && c.help==Help.NONE && !c.disabled)
                    && (c.help==Help.KIT || c.help==Help.TUG)==(c.relief!=null)
                    && (c.relief==null || c.disabled && c.relief.valid(map)));
            count+=c.pending.size()+c.loaded;
            for(var b:c.pending){check(b);held.merge(b.item,b.amount,Integer::sum);}
            for(var b:c.onboard)check(b);
            for(var group:List.of(c.waiting,c.riders))for(var p:group){
                double d=Math.hypot(loadX-p.x,loadZ-p.z);
                require(p.id>0 && patientIds.add(p.id) && p.deadline>=now && p.deadline<=now+9600
                        && EvacRoute.inside(map,p.x,p.z) && d<80
                        && p.fetch==(d<=3?0:(int)Math.ceil(d*5)) && p.carry==(d<=3?0:(int)Math.ceil(d*8)));
            }
            if(c.stage==Stage.LOAD)require(c.work<(c.waiting.isEmpty()?CRATE:c.waiting.getFirst().ticks()));
            if(c.stage==Stage.HANDOVER)require(c.work<PATIENT);
        }
        if(pickup!=null) {
            require(pickup.from>=1 && pickup.from<=carts.size() && pickup.to>=1 && pickup.to<=carts.size()
                    && pickup.work>=0 && pickup.work<CRATE);
            Cart from=carts.get(pickup.from-1),to=carts.get(pickup.to-1);
            double d=distance(from,to);
            require(pickup.incident==from.incident() && Double.isFinite(d)
                    && (pickup.work==0 || d<=(navigation==null?REACH:3.5)));
        }
        var available=stocks.available(source);
        held.forEach((item,n)->require(s.goods().getOrDefault(item,0)-available.getOrDefault(item,0)>=n));
        require(count==planned && new HashSet<>(guards).size()==guards.size() && new HashSet<>(escorts).size()==escorts.size());
        for(long id:guards)require(id>0 && (army.squad(id)==null || army.squad(id).human));
    }
    public void validatePatients(Rescue rescue){
        for(var c:carts)require(!c.toField || rescue.field()!=null);
        Map<Long,Rescue.Patient> booked=new LinkedHashMap<>();
        for(var p:rescue.patients())if(Rescue.withdrawalCart(p.cart()))booked.put(p.id(),p);
        for(var c:carts)for(var group:List.of(c.waiting,c.riders))for(var seat:group){
            Rescue.Patient p=booked.remove(seat.id);
            boolean carried=group==c.waiting && c.waiting.getFirst()==seat && seat.carry>0 && c.work>seat.fetch;
            var phase=group==c.riders?Rescue.Phase.RIDING:carried?Rescue.Phase.CARRIED:Rescue.Phase.STABLE;
            require((p==null && seat.deadline==checkedAt) || (p!=null && p.deadline()==seat.deadline
                    && p.cart()==c.medical() && p.phase()==phase));
        }
        require(booked.isEmpty());
    }
}
