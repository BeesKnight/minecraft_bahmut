package ru.lastbahmut.economy;

import ru.lastbahmut.maps.Grid;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import ru.lastbahmut.campaign.Campaign.Player;
import ru.lastbahmut.economy.Depot.Item;
import ru.lastbahmut.economy.Logistics.Mode;
import ru.lastbahmut.economy.Logistics.Path;
import ru.lastbahmut.logistics.Transport;
import ru.lastbahmut.logistics.Transport.Surface;
import ru.lastbahmut.maps.BattleMap;
import ru.lastbahmut.maps.routing.Routing;
import ru.lastbahmut.military.Army;
import ru.lastbahmut.simulation.Navigation;

/** Route orders outlive individual wagons. A wagon's manifest is the only stock in transit. */
public final class Freight {
    public enum Policy {
        NORMAL("Вручную"), DEFEND("Оборона",Item.ARROWS,Item.MATERIAL,Item.REPAIR),
        ASSAULT("Штурм",Item.SHELLS,Item.CHARGE,Item.ARMOUR),
        WITHDRAW("Отход",Item.BANDAGE,Item.FOOD,Item.REPAIR);
        public final String title;
        public final List<Item> items;
        Policy(String title,Item... items) {this.title=title;this.items=List.of(items);}
    }
    private Policy policy=Policy.NORMAL;
    Policy policy(){return policy;}
    void policy(Policy value) {policy=java.util.Objects.requireNonNull(value);}
    public record OrderView(int id,Mode mode,int source,int target,Item item,int minimum,int goal,
                            int priority,int need,int incoming,String status,boolean paused,Path path) {}
    public record TripView(long id,int source,int target,Transport type,int boxes,int crew,String label,
                           int x,int z,boolean paused,double y,int seconds,Routing.Status motion) {}
    private record Threat(int x,int z,long seen) {}
    private record Way(double x,double z) {}
    private record Plan(List<Way> way,double cost,boolean risk) {}
    private record SearchKey(int source,int target,Routing.Profile profile) {}
    private transient Map<SearchKey,Routing.Search> searches;
    private static final class Order {
        int id,source,target,minimum,goal,priority,guards,interval,remaining;
        Transport type;
        Mode mode;
        Item item,back;
        Path path;
        boolean paused,active,delayed,planning,automatic;
        String driver,status="Ожидает отправки";
        long next;
    }
    private static final class Trip {
        long id,chassis;
        int order,source,target,home,crew,guards,count,leg,wait,danger,stuck;
        double x,z;
        Item item,back;
        Transport type;
        Path path;
        List<Way> route;
        String driver;
        boolean paused,returning,reroute,booked,crossedFord;
        final Haul haul=new Haul();
        double height(Navigation nav) {
            if(haul.y()!=0)return haul.y();
            return nav==null?64:nav.floor(x,z);
        }
        int boxes() { return count==0?0:Math.ceilDiv(count,Logistics.units(item)); }
        String label() {
            String state=paused?"Стоп":booked?"Погрузка":!driver.isEmpty()?"За игроком":stuck>=60?"Нужен обход":
                returning?"Обратно":"В пути";
            return (chassis==0?"":"Рама №"+chassis+" · ")+state+" · "+(count==0?"порожняком":Logistics.name(item)+" × "+count);
        }
    }

    private final Map<Integer,Order> orders=new LinkedHashMap<>();
    private final Map<Long,Trip> vehicles=new LinkedHashMap<>();
    private final Map<Long,Integer> wagons=new LinkedHashMap<>();
    private final List<Threat> threats=new ArrayList<>();
    private int sequence;

    void park(long chassis,int warehouse) {
        if (chassis<=0 || wagons.putIfAbsent(chassis,warehouse)!=null)
            throw new IllegalStateException("Дублирование повозки");
    }
    int parked(int warehouse) {
        int n=0;
        for (int id:wagons.values()) if (id==warehouse) n++;
        return n;
    }
    private long take(int warehouse) {
        var it=wagons.entrySet().iterator();
        while (it.hasNext()) {
            var e=it.next();
            if (e.getValue()!=warehouse) continue;
            long id=e.getKey();
            it.remove();
            return id;
        }
        return 0;
    }
    void checkChassis(Logistics l,java.util.Set<Long> known) {
        for (var entry:wagons.entrySet())
            if (!l.ids().contains(entry.getValue()) || !l.traffic().freeId(entry.getKey())
                    || entry.getKey()<1 || !known.add(entry.getKey()))
                throw new IllegalArgumentException("Повреждён реестр повозок");
        for (var v:vehicles.values()) if (v.chassis!=0 && (v.chassis<1 || v.chassis>=v.id
                || !l.traffic().freeId(v.chassis) || v.type!=Transport.WAGON || !known.add(v.chassis)))
            throw new IllegalArgumentException("Повозка задействована дважды");
    }

    int add(Mode mode,int source,int target,Item item,int minimum,int goal,int priority,
            Transport type,int guards,Path path,Item back,int interval,String driver) {
        if (orders.size()>=64 || item==null || driver.length()>64) return -1;
        if (mode==Mode.REQUEST && orders.values().stream().anyMatch(o->
                o.mode==Mode.REQUEST && o.item==item && o.target==target)) return -1;
        var o=new Order();
        o.id=++sequence; o.mode=mode; o.source=source; o.target=target; o.item=item;
        o.minimum=minimum; o.goal=goal; o.remaining=goal; o.priority=priority;
        o.type=type; o.guards=guards; o.path=path; o.back=back; o.interval=interval; o.driver=driver;
        orders.put(o.id,o);
        return o.id;
    }

    boolean manage(Logistics l,int id,String action) {
        var o=orders.get(id);
        if (o==null) return false;
        switch(action) {
            case "urgent" -> {o.priority=1;o.next=0;}
            case "auto","bridge","ford" -> o.path=Path.valueOf(action.toUpperCase(java.util.Locale.ROOT));
            case "pause" -> o.paused=true;
            case "resume" -> { o.paused=false; o.next=0; }
            case "cancel" -> {
                orders.remove(id);
                for (var v:List.copyOf(vehicles.values())) if (v.order==id) {
                    if (v.booked) {
                        l.release(v.source,Map.of(v.item,v.count));
                        if (v.chassis>0) park(v.chassis,v.source);
                        for (int i=0;i<v.crew;i++) l.depot().releaseDriver(v.id,true);
                        vehicles.remove(v.id);
                    } else v.order=0;
                }
            }
            default -> { return false; }
        }
        return true;
    }
    boolean control(long id,String action,int target) {
        var t=vehicles.get(id);
        if (t==null) return false;
        switch(action) {
            case "pause" -> t.paused=true;
            case "resume" -> t.paused=false;
            case "auto" -> { t.driver=""; t.paused=false; t.reroute=true; }
            case "recall","redirect" -> {
                int dest=action.equals("recall")?t.home:target;
                if (dest<0 || dest==t.target) return false;
                reopen(t);
                t.order=0; t.target=dest; t.returning=true; t.back=null; t.paused=false;
                t.driver=""; t.reroute=true; t.path=Path.AUTO;
            }
            default -> { return false; }
        }
        return true;
    }
    void redirect(Logistics l,int source,int target) {
        for (var v:vehicles.values()) if (v.target==source) l.control(v.id,"redirect",target);
    }
    int incoming(int target,Item item) {
        int n=0;
        for (var t:vehicles.values()) if (t.target==target && t.item==item) n+=t.count;
        return n;
    }
    int pending(int target,Item item) {
        return orders.values().stream().filter(o->o.mode==Mode.ONCE && !o.paused && o.target==target && o.item==item)
                .mapToInt(o->o.remaining).sum();
    }
    int outgoing(int source,Item item) {
        return orders.values().stream().filter(o->o.mode==Mode.ONCE && !o.paused && o.source==source && o.item==item)
                .mapToInt(o->o.remaining).sum();
    }

    void automatic(int order) { orders.get(order).automatic=true; }
    int eta(int target,Item item) {
        return vehicles.values().stream().filter(t->t.target==target && t.item==item && t.count>0)
                .mapToInt(t->t.paused || t.haul.eta()<0?-1:t.haul.eta()+Math.ceilDiv(t.wait,20)).min().orElse(-1);
    }

    int preview(Navigation nav,Logistics logistics,int target,Item item,int quantity) {
        int boxes=Math.ceilDiv(quantity,Logistics.units(item));
        var plan=route(nav,logistics,0,target,Transport.WAGON,boxes);
        if(plan==null)return -2;
        if(plan.way.isEmpty())return -1;
        return boxes+(int)Math.ceil(plan.cost/20);
    }
    private boolean boosted(Order o) {
        return o.mode==Mode.REQUEST && policy.items.contains(o.item);
    }
    private int priority(Order o) {
        // A commander's explicit emergency order always precedes a stock policy.
        return boosted(o) && o.priority>1?Math.max(2,o.priority-1):o.priority;
    }
    private int minimum(Order o) {return boosted(o)?o.goal:o.minimum;}
    private int need(Logistics l,Order o) {
        if (o.mode!=Mode.REQUEST) return o.mode==Mode.REGULAR ? o.goal : o.remaining;
        int confirmed=l.amount(o.target,o.item)+l.incoming(o.target,o.item);
        return o.active || confirmed<minimum(o) ? Math.max(0,o.goal-confirmed) : 0;
    }
    List<OrderView> orders(Logistics l) {
        return orders.values().stream().map(o->new OrderView(o.id,o.mode,o.source,o.target,o.item,minimum(o),o.goal,
            priority(o),need(l,o),l.incoming(o.target,o.item),o.paused?"Пауза":o.status,o.paused,o.path)).toList();
    }
    List<TripView> trips() {
        return vehicles.values().stream().map(t->new TripView(t.id,t.source,t.target,t.type,t.boxes(),t.crew,
            t.label(),(int)t.x,(int)t.z,t.paused,t.haul.y(),t.haul.eta(),t.haul.status())).toList();
    }
    void passengers(List<ru.lastbahmut.transport.PassengerTrip.Vehicle> into,Navigation nav) {
        for(var t:vehicles.values())if(t.type.slots()>=20 && t.driver.isEmpty()) {
            var end=t.route.getLast();
            var next=t.route.get(t.leg);
            float yaw=(float)Math.toDegrees(Math.atan2(t.x-next.x,next.z-t.z));
            if(t.haul.y()!=0)yaw=t.haul.yaw();
            into.add(new ru.lastbahmut.transport.PassengerTrip.Vehicle(t.id,Logistics.vehicle(t.type)+" №"+t.id,
                    t.label(),t.x,t.height(nav),t.z,end.x,end.z,yaw,t.boxes(),20.0/t.type.ticksFor(20,Surface.DIRT,t.boxes())));
        }
    }
    boolean carrying(long trip) {
        var t=vehicles.get(trip);
        return t!=null && !t.booked && t.count>0;
    }
    void views(List<Convoys.View> into,Navigation nav) {
        for (var t:vehicles.values()) into.add(new Convoys.View(t.id,true,t.x,
            t.height(nav),t.z,t.boxes(),
            Logistics.vehicle(t.type)+" · "+t.label()));
    }
    void threat(int x,int z,long seen) {
        threats.removeIf(p->p.x==x && p.z==z && p.seen<=seen);
        if (threats.size()>=48) threats.removeFirst();
        threats.add(new Threat(x,z,seen));
    }

    private static Surface surface(BattleMap map,double x,double z) {
        var b=map.point("bridge");
        int west=Grid.laneX(0,map.width()),east=Grid.laneX(2,map.width()),depth=Grid.depth(map.length());
        if (Math.abs(x-b.x())<4 && (Math.abs(z-b.z())<=map.riverRadius()+4 ||
                Math.abs(z-map.spawn(true).z())<20 || Math.abs(z-map.spawn(false).z())<20))
            return Surface.STONE;
        if (Math.abs(x-b.x())<4 || Math.abs(x-map.point("westA").x())<3 ||
                Math.abs(x-east)<3 && Math.abs(z-b.z())>18 ||
                x>west-3 && x<east+3 && Math.abs(z%depth-depth/2)<3 ||
                x>west-3 && x<b.x()+3 && (Math.abs(z-map.point("yard").z())<4 || Math.abs(z-map.point("ward").z())<4))
            return Surface.DIRT;
        return Surface.OFF_ROAD;
    }
    private Plan estimate(BattleMap map,double sx,double sz,Transport vehicle,Way... path) {
        double cost=0;
        boolean risk=false;
        for (var p:path) {
            double dx=p.x-sx,dz=p.z-sz,d=Math.hypot(dx,dz);
            if (d>.01) {
                for (var t:threats) {
                    double u=Math.clamp(((t.x-sx)*dx+(t.z-sz)*dz)/(d*d),0,1);
                    if (Math.hypot(t.x-sx-u*dx,t.z-sz-u*dz)<36) { cost+=1800; risk=true; break; }
                }
                for (var t:vehicles.values()) if (Math.hypot(t.x-p.x,t.z-p.z)<8) cost+=40;
                cost+=vehicle.ticksFor((int)Math.ceil(d),surface(map,sx+dx*.5,sz+dz*.5),1)+12;
            }
            sx=p.x; sz=p.z;
        }
        return new Plan(List.of(path),cost,risk);
    }
    private Plan plan(Logistics l,double x,double z,int target,Path preference,Transport vehicle) {
        var map=l.map();
        var end=l.point(target);
        var dest=new Way(end.x()+.5,end.z()+.5);
        var b=map.point("bridge");
        double mid=b.z()+.5,road=b.x()+.5;
        if ((z-mid)*(dest.z-mid)>=0) {
            var direct=estimate(map,x,z,vehicle,dest);
            var main=estimate(map,x,z,vehicle,new Way(road,z),new Way(road,dest.z),dest);
            return direct.cost<=main.cost?direct:main;
        }
        boolean open=l.traffic().open();
        if (!open && preference==Path.BRIDGE) return null;
        double sign=Math.signum(z-mid),ford=map.point("westA").x()+.5;
        double entry=mid+sign*50,exit=mid-sign*50;
        var west=estimate(map,x,z,vehicle,new Way(ford,entry),new Way(ford,mid),new Way(ford,exit),dest);
        if (!open || preference==Path.FORD) return west;
        var main=estimate(map,x,z,vehicle,new Way(road,entry),new Way(road,mid),new Way(road,exit),dest);
        return preference==Path.BRIDGE || main.cost<=west.cost?main:west;
    }

    /** A search may span several order cycles. Nothing is booked before the best origin is known. */
    private Plan route(Navigation nav,Logistics l,int source,int target,Transport kind,int boxes) {
        if(searches==null)searches=new LinkedHashMap<>();
        var profile=Haul.profile(kind,boxes);
        var key=new SearchKey(source,target,profile);
        var start=l.point(source);
        var end=l.point(target);
        var from=new Routing.Position(start.x()+.5,nav.floor(start.x()+.5,start.z()+.5),start.z()+.5);
        var to=new Routing.Position(end.x()+.5,nav.floor(end.x()+.5,end.z()+.5),end.z()+.5);
        var search=searches.computeIfAbsent(key,k->nav.routing().search(from,to,0,profile,Routing.Conditions.OPEN));
        if(searches.size()>64)searches.remove(searches.keySet().iterator().next());
        var route=search.advance(4096,1_000_000L);
        if(route.status()==Routing.Status.NO_PATH)return null;
        if(route.status()==Routing.Status.CALCULATING)return new Plan(List.of(),Double.POSITIVE_INFINITY,false);
        boolean risk=route.segments().stream().anyMatch(segment->threats.stream().anyMatch(t->
                Math.hypot(segment.to().x()-t.x,segment.to().z()-t.z)<36));
        return new Plan(List.of(new Way(to.x(),to.z())),route.ticks(),risk);
    }

    private static Transport auto(int slots,double distance) {
        if (slots<=2 && distance<100) return Transport.PORTER;
        if (slots<=6 && distance<240) return Transport.PACK_ANIMAL;
        if (slots<=8 && distance<100) return Transport.HANDCART;
        return slots>20?Transport.HEAVY_WAGON:Transport.WAGON;
    }
    String shortage(Logistics l) {
        for(var o:orders.values())if(o.delayed && !o.paused && need(l,o)>0)
            return "Склад №"+o.target+" · "+Logistics.name(o.item)+" · "+o.status;
        return "";
    }
    private void send(Logistics l,Order o,long now,Navigation nav) {
        o.delayed=true;
        o.planning=false;
        if (vehicles.size()>=32) { o.status="Нет свободной техники"; return; }
        if (!l.supplied(o.target)) { o.status="Получатель отрезан"; return; }
        int need=need(l,o);
        if (need==0) {
            o.delayed=false;
            o.status=l.incoming(o.target,o.item)>0?"Уже в пути":"Запас достаточен";
            if (l.amount(o.target,o.item)>=o.goal) o.active=false;
            return;
        }
        if (o.mode==Mode.REQUEST) o.active=true;
        int space=l.space(o.target,o.item);
        if (space<1) { o.status="Нет места у получателя"; return; }
        int from=-1,qty=0;
        Plan best=null;
        Transport vehicle=null;
        var end=l.point(o.target);
        if(nav!=null && nav.floor(end.x()+.5,end.z()+.5)<=0) {
            o.status="Склад №"+o.target+" · нет опоры у погрузочной площадки";
            return;
        }
        boolean hasGoods=false;
        int blockedSource=-1;
        for (int id:l.ids()) {
            if (id==o.target || o.source>=0 && o.source!=id || !l.supplied(id)) continue;
            int units=Logistics.units(o.item);
            int supply=l.amount(id,o.item);
            if(id==0 && (o.mode==Mode.REQUEST || o.automatic))
                supply=Math.max(0,supply-l.depot().protectedStock(o.item));
            if (o.source<0) for (var other:orders.values()) if (!other.paused && other.mode==Mode.REQUEST
                    && other.target==id && other.item==o.item) supply=Math.max(0,supply-minimum(other));
            if (supply==0) continue;
            hasGoods=true;
            var p=l.point(id);
            if(nav!=null && nav.floor(p.x()+.5,p.z()+.5)<=0) {
                blockedSource=id;
                continue;
            }
            int requested=Math.min(space,Math.min(need,supply));
            var type=o.type!=null?o.type:auto(Math.ceilDiv(requested,units),Math.hypot(p.x()-end.x(),p.z()-end.z()));
            if (o.type==null && requested<=20*units && parked(id)>0) type=Transport.WAGON;
            int payload=Math.min(requested,units*type.slots());
            Plan candidate;
            if(nav!=null && o.path==Path.AUTO && o.source>=0) {
                // A fixed origin can book immediately. The route cursor still verifies clearance before moving.
                candidate=new Plan(List.of(new Way(end.x()+.5,end.z()+.5)),0,false);
            } else if(nav!=null && o.path==Path.AUTO) {
                candidate=route(nav,l,id,o.target,type,Math.ceilDiv(payload,units));
            } else {
                candidate=plan(l,p.x()+.5,p.z()+.5,o.target,o.path,type);
            }
            if(candidate!=null && candidate.way.isEmpty()) {
                o.planning=true;
                o.next=now+20;
                o.status="Расчёт маршрута";
                return;
            }
            // Compare time per delivered unit. A nearly empty but closer cache should not
            // force two dispatches when one full wagon can service the request sooner.
            if (candidate==null || best!=null && candidate.cost*qty>=best.cost*payload) continue;
            from=id; vehicle=type; qty=payload; best=candidate;
        }
        if (best==null) {
            o.status=!hasGoods?"Нет доступного запаса":blockedSource>=0
                    ?"Склад №"+blockedSource+" · нет опоры у погрузочной площадки":
                    o.path==Path.BRIDGE && !l.traffic().open()?"Мост закрыт":"Нет проходимого маршрута";
            if(!hasGoods)for(var other:vehicles.values())if(other.item==o.item && other.count>0 && !other.returning
                    && other.target!=o.target && (o.source<0 || o.source==other.source)) {
                o.status="Задержка · груз идёт на склад №"+other.target;
                break;
            }
            return;
        }
        int guards=o.guards<0?(best.risk?2:0):o.guards;
        int crew=(vehicle==Transport.HEAVY_WAGON?2:1)+guards;
        if (l.depot().readyDrivers()<crew) { o.status="Нужен экипаж · "+crew; return; }
        if (!l.reserve(from,Map.of(o.item,qty))) { o.status="Груз зарезервирован"; return; }
        var t=new Trip();
        t.id=l.traffic().allocate(); t.order=o.id; t.source=t.home=from; t.target=o.target;
        for (int i=0;i<crew;i++) l.depot().driver(t.id);
        t.crew=crew; t.guards=guards; t.type=vehicle; t.item=o.item; t.back=o.back; t.count=qty;
        if (vehicle==Transport.WAGON) t.chassis=take(from);
        t.x=l.point(from).x()+.5; t.z=l.point(from).z()+.5; t.route=best.way; t.path=o.path;
        t.wait=20*t.boxes(); t.driver=o.driver; t.booked=true;
        vehicles.put(t.id,t);
        o.delayed=false;
        o.status="Обоз №"+t.id+" · "+qty+" ед.";
        if (o.mode==Mode.ONCE) o.remaining-=qty;
        o.next=now+(o.mode==Mode.REGULAR?o.interval*20L:300);
    }

    private void reopen(Trip t) {
        Order o=orders.get(t.order);
        if (o==null || t.returning) return;
        if (o.mode==Mode.ONCE) o.remaining+=t.count;
        if (o.mode==Mode.REQUEST) o.active=true;
        o.status="Партия не доставлена"; o.next=0;
    }
    boolean destroy(long id,Logistics l,Consumer<String> message) {
        var t=vehicles.remove(id);
        if (t==null) return false;
        l.cancelUnloading(id);
        reopen(t);
        for (int i=0;i<t.crew;i++) l.depot().releaseDriver(t.id,false);
        if (t.booked) l.release(t.source,Map.of(t.item,t.count));
        long chassis=t.chassis>0?t.chassis:!t.booked && t.type==Transport.WAGON?t.id:0;
        l.traffic().lostFreight(t.id,t.x,t.z,t.item,t.booked?0:t.count,chassis);
        message.accept("Нет связи с обозом №"+id+" · нужна разведка маршрута");
        return true;
    }
    void bridge(Logistics l,boolean intact,Consumer<String> message) {
        var map=l.map();
        var b=map.point("bridge");
        for (var t:List.copyOf(vehicles.values())) {
            if (!intact && Math.abs(t.x-b.x()-.5)<=map.bridgeRadius()+.5 &&
                    Math.abs(t.z-b.z()-.5)<=map.riverRadius()+.5) destroy(t.id,l,message);
            else t.reroute=true;
        }
    }
    private boolean move(Trip t,Logistics l,List<Player> online,Navigation nav) {
        if (t.wait>0) { t.wait--; return false; }
        if (t.reroute) {
            var end=l.point(t.target);
            Plan fresh=nav!=null && t.path==Path.AUTO
                    ?new Plan(List.of(new Way(end.x()+.5,end.z()+.5)),0,false)
                    :plan(l,t.x,t.z,t.target,t.path,t.type);
            if (fresh==null) { t.stuck=60; return false; }
            t.route=fresh.way; t.leg=0; t.reroute=false;
            t.haul.reset();
        }
        var goal=t.route.get(t.leg);
        boolean guided=!t.driver.isEmpty();
        if (guided) {
            Player guide=null;
            for (var p:online) if (p.active() && t.driver.equals(p.id())) { guide=p; break; }
            if (guide==null || Math.hypot(t.x-guide.x(),t.z-guide.z())>18) { t.stuck=60; return false; }
            goal=new Way(guide.x(),guide.z());
        }
        double dx=goal.x-t.x,dz=goal.z-t.z;
        double distance=Math.hypot(dx,dz);
        if (distance>(guided?1.5:nav==null?.3:0)) {
            double x=t.x,z=t.z;
            if (nav!=null) {
                var step=t.haul.advance(nav,t.id,x,z,goal.x,goal.z,Haul.profile(t.type,t.boxes()),guided?1.5:0);
                t.x=step.x(); t.z=step.z();
                if(t.haul.status()==ru.lastbahmut.maps.routing.Routing.Status.CALCULATING)return false;
                if(t.haul.status()==ru.lastbahmut.maps.routing.Routing.Status.NO_PATH) {
                    t.stuck=60;
                    return false;
                }
                if(t.haul.status()==ru.lastbahmut.maps.routing.Routing.Status.ARRIVED)distance=0;
            } else {
                var terrain=surface(l.map(),t.x,t.z);
                double speed=20.0/t.type.ticksFor(20,terrain,t.boxes());
                if (t.type==Transport.SLED && terrain!=Surface.DEEP_SNOW) speed*=.58;
                double d=Math.min(1,speed/distance);
                t.x+=dx*d; t.z+=dz*d;
            }
            double river=l.map().point("bridge").z()+.5;
            if((t.z-river)*(z-river)<=0 && z!=t.z && Math.abs(t.x-l.map().point("westA").x()-.5)<14)
                t.crossedFord=true;
            if (t.x==x && t.z==z && distance>0) {
                if (++t.stuck%60==0) t.reroute=true;
                return false;
            }
            t.stuck=0;
        }
        if (guided) return Math.hypot(t.x-t.route.getLast().x,t.z-t.route.getLast().z)<=3;
        if (distance>(nav==null?.3:0)) return false;
        if (t.leg+1<t.route.size()) { t.leg++; t.wait=8; return false; }
        return true;
    }

    private void arrive(Trip t,Logistics l,long now,Navigation nav,Consumer<String> message) {
        if(!l.supplied(t.target)) {
            var o=orders.get(t.order);
            if(o!=null)o.status="Получатель отрезан";
            return;
        }
        if (t.count>0 && !l.deliver(t.id,t.target,Map.of(t.item,t.count),t.x,t.height(nav),t.z)) {
            t.stuck=60;
            var o=orders.get(t.order);
            if (o!=null) o.status="Выгрузка невозможна";
            return;
        }
        if (t.count>0) {
            message.accept("Склад №"+t.target+" · "+Logistics.name(t.item)+" +"+t.count);
            l.traffic().received();
        }
        if (!t.returning) {
            Order o=orders.get(t.order);
            if(o!=null && l.chronicle()!=null)
                l.chronicle().delivered(now,t.driver,t.boxes(),t.target,t.crossedFord);
            if (o!=null && o.mode==Mode.REQUEST && l.amount(t.target,t.item)>=o.goal) o.active=false;
            if (o!=null && o.mode==Mode.ONCE && o.remaining==0 &&
                    vehicles.values().stream().noneMatch(v->v!=t && v.order==o.id && !v.returning)) manage(l,o.id,"cancel");
            int old=t.target;
            t.source=old; t.target=l.destination(t.home); t.count=0; t.returning=true;
            t.order=0; t.driver=""; t.reroute=true; t.wait=20;
            if (t.back!=null && l.supplied(old) && l.supplied(t.target) && old!=t.target) {
                int n=Math.min(l.amount(old,t.back),Math.min(l.space(t.target,t.back),Logistics.units(t.back)*t.type.slots()));
                if(old==0)n=Math.max(0,n-l.depot().protectedStock(t.back));
                if (n>0 && l.withdraw(old,Map.of(t.back,n))) {
                    t.item=t.back; t.count=n; t.wait=20*t.boxes();
                }
            }
        } else {
            vehicles.remove(t.id);
            if (t.chassis>0) park(t.chassis,t.target);
            for (int i=0;i<t.crew;i++) l.depot().releaseDriver(t.id,true);
        }
    }

    void tick(long now,Logistics l,Army army,List<Player> online,Navigation nav,Consumer<String> message) {
        if (!vehicles.isEmpty()) for (var t:List.copyOf(vehicles.values())) {
            if (now%20==0) {
                int danger=-t.guards;
                for (var f:army.fighters()) if (!f.local && f.distance2(t.x,t.z)<100) danger+=f.human?-1:1;
                t.danger=danger>0?t.danger+1:0;
                if (t.danger>=3) { destroy(t.id,l,message); continue; }
            }
            if (t.paused || now%3!=0 && l.traffic().crater(t.x,t.z)) continue;
            if (t.booked && t.source!=t.target && !l.supplied(t.source) && l.canWaitForPickup(t.source)) {
                var order=orders.get(t.order);
                if(order!=null)order.status="Погрузка приостановлена · склад №"+t.source;
                continue;
            }
            if (t.booked && (t.wait==0 || !l.supplied(t.source) || t.source==t.target)) {
                var goods=Map.of(t.item,t.count);
                t.booked=false;
                if (t.source==t.target || !l.issue(t.source,goods)) {
                    l.release(t.source,goods);
                    reopen(t);
                    if (t.chassis>0) park(t.chassis,t.source);
                    vehicles.remove(t.id);
                    for (int i=0;i<t.crew;i++) l.depot().releaseDriver(t.id,true);
                    continue;
                }
            }
            if (move(t,l,online,nav)) arrive(t,l,now,nav,message);
        }
        if (now%300==0) threats.removeIf(p->now-p.seen>1200);
        if (orders.isEmpty() || now%20!=0) return;
        var pending=orders.values().stream().filter(o->!o.paused && o.next<=now &&
            (o.mode!=Mode.REQUEST || now%300==0 || o.planning) && (o.mode!=Mode.ONCE || o.remaining>0))
            .sorted(Comparator.comparingInt(this::priority)
                .thenComparingInt(o->l.preferred(o.target)?0:1)
                .thenComparingDouble(o->l.amount(o.target,o.item)/(double)minimum(o))
                .thenComparingInt(o->o.id)).toList();
        for (var o:pending) {
            o.next=now+300;
            send(l,o,now,nav);
        }
    }
    int crew() { int count=0; for (var v:vehicles.values()) count+=v.crew; return count; }
    int crew(long id) { var trip=vehicles.get(id); return trip==null?0:trip.crew; }
    int size() { return vehicles.size(); }
    void validate(Logistics l) {
        if (policy==null || sequence<0 || orders.size()>64 || vehicles.size()>32 || threats.size()>48)
            throw new IllegalArgumentException("Чрезмерное число маршрутов");
        for (var o:orders.values()) {
            if (o.id<1 || o.id>sequence || orders.get(o.id)!=o || o.source==o.target || !l.ids().contains(o.target)
                    || o.source!=-1 && !l.ids().contains(o.source) || o.mode==null || o.path==null || o.item==null
                    || o.automatic && (o.source!=0 || o.mode!=Mode.ONCE)
                    || o.type==Transport.TRAIN || o.priority<1 || o.priority>5 || o.minimum<1 || o.minimum>o.goal
                    || o.goal>l.store(o.target).slots()*Logistics.units(o.item) || o.next<0 || o.interval<15 || o.interval>3600
                    || o.guards< -1 || o.guards>3 || o.remaining<0 || o.remaining>o.goal || o.driver==null || o.driver.length()>64)
                throw new IllegalArgumentException("Повреждён маршрут");
        }
        for (var t:vehicles.values()) {
            t.haul.validate();
            if (t.id<=0 || vehicles.get(t.id)!=t || !l.traffic().freeId(t.id) || !l.ids().contains(t.target)
                    || !l.ids().contains(t.source) || !l.ids().contains(t.home) || t.order!=0 && !orders.containsKey(t.order)
                    || t.type==null || t.type==Transport.TRAIN || t.item==null || t.path==null || t.guards<0 || t.guards>3
                    || t.crew!=t.guards+(t.type==Transport.HEAVY_WAGON?2:1) || t.count<0 || t.boxes()>t.type.slots()
                    || t.driver==null || t.driver.length()>64 || t.wait<0 || t.wait>800 || t.danger<0 || t.danger>2
                    || t.booked && (t.count==0 || l.store(t.source).goods().getOrDefault(t.item,0)-l.amount(t.source,t.item)<t.count)
                    || t.leg<0 || t.leg>=t.route.size() || t.route.size()>4 || !inside(l.map(),t.x,t.z)
                    || t.route.stream().anyMatch(w->!inside(l.map(),w.x,w.z)))
                throw new IllegalArgumentException("Повреждена накладная");
        }
    }
    private static boolean inside(BattleMap map,double x,double z) {
        return x>=0 && z>=0 && x<map.width() && z<map.length();
    }
}
