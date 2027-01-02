package ru.lastbahmut.economy;

import ru.lastbahmut.maps.Grid;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import ru.lastbahmut.economy.Depot.Item;
import ru.lastbahmut.economy.Depot.Recipe;
import ru.lastbahmut.front.Front;
import ru.lastbahmut.logistics.Transport;
import ru.lastbahmut.maps.BattleMap;
import ru.lastbahmut.medical.Rescue;
import ru.lastbahmut.medical.VeteranReserve;

/** One inventory per site. The fortress references Depot's existing balances, never a copy. */
public final class Logistics {
    public record Store(int id,int x,int z,int slots,boolean open,Map<Item,Integer> goods) {}
    public enum Shipment { MIXED, FOOD, TOOLS, SIEGE, MEDICAL }
    public enum Path { AUTO, BRIDGE, FORD }
    public enum Mode { REQUEST, REGULAR, ONCE }
    public static final List<Integer> CAPACITIES=List.of(300,100,30,8,2);
    private static final Set<Integer> SIZES=Set.of(1000,300,100,30,8,2);
    private static final class Location {
        int id,x,z,slots,redirect=-1,buildingX,buildingZ;
        boolean damaged;
        Map<Item,Integer> goods=new EnumMap<>(Item.class), held=new EnumMap<>(Item.class);
        Location(int id,int x,int z,int slots) { this.id=id; this.x=x; this.z=z; this.slots=slots; }
    }

    private final Map<Integer,Location> sites=new LinkedHashMap<>();
    private int nextStore=3;
    private String officer="";
    private Shipment shipment=Shipment.MIXED;
    private boolean bonus;
    private long newsAt=-1;
    private final Freight freight=new Freight();
    private final RearPlanner planner=new RearPlanner();
    public RearPlanner planner() { return planner; }
    public record Receipt(long id,long trip,int destination,int x,int y,int z,int boxes,long tick) {}
    private final List<Receipt> receipts=new java.util.ArrayList<>();
    private transient long tick;
    void clock(long now) { tick=now; }
    public Receipt lastReceipt() { return receipts.isEmpty()?null:receipts.getLast(); }
    public List<Receipt> receiptsAfter(long id) { return receipts.stream().filter(r->r.id()>id).toList(); }
    @FunctionalInterface
    public interface Unloading { boolean ready(long trip,int destination,int boxes); }
    private transient Unloading unloading;
    private transient java.util.function.LongConsumer cancelUnloading;
    public Logistics unloading(Unloading ready,java.util.function.LongConsumer cancel) {
        unloading=java.util.Objects.requireNonNull(ready);
        cancelUnloading=java.util.Objects.requireNonNull(cancel);
        return this;
    }
    void cancelUnloading(long trip) {
        if(cancelUnloading!=null)cancelUnloading.accept(trip);
    }
    private transient ru.lastbahmut.campaign.Chronicle chronicle;
    public void chronicle(ru.lastbahmut.campaign.Chronicle observer){chronicle=observer;}
    ru.lastbahmut.campaign.Chronicle chronicle(){return chronicle;}
    private transient BattleMap map;
    private transient Rescue rescue;
    private transient VeteranReserve veterans;
    private transient java.util.function.LongPredicate smithReady;
    public Logistics repairCrew(Rescue rescue,VeteranReserve veterans,java.util.function.LongPredicate available) {
        this.rescue=rescue;
        this.veterans=veterans;
        this.smithReady=available;
        return this;
    }
    long availableSmith() {
        long id=rescue==null?0:rescue.availableSmith(veterans);
        return id!=0 && smithReady.test(id) && !smithBusy(id)?id:0;
    }
    public boolean smithBusy(long id) { return id!=0 && traffic.smithBusy(id); }
    boolean dischargedSmith(long id) { return rescue!=null && rescue.dischargedSmith(id); }
    private transient Integer preferredLane;
    /** Headquarters breaks equal-urgency ties by the destination, never by the sender. */
    public void preferredLane(int lane) {
        if(lane< -1 || lane>2)throw new IllegalArgumentException("Неверное направление");
        preferredLane=lane<0?null:lane;
    }
    boolean preferred(int store) {
        var site=sites.get(store);
        return preferredLane!=null && site!=null && Grid.lane(site.x,map.width())==preferredLane;
    }
    private transient Depot depot;
    private transient Front front;
    private transient Convoys traffic;

    Logistics(BattleMap map) {
        var rear=map.spawn(true);
        var regional=map.point("store");
        var bunker=map.point("bunker");
        // Loading bays face the road. The inside of a building is not a cart waypoint.
        sites.put(0,new Location(0,rear.x(),rear.z(),1000));
        sites.put(1,new Location(1,regional.x(),regional.z()-8,300));
        sites.put(2,new Location(2,bunker.x(),bunker.z()+8,8));
    }

    void attach(BattleMap map,Depot depot,Front front,Convoys traffic) {
        this.map=map; this.depot=depot; this.front=front; this.traffic=traffic;
        depot.network=this;
    }
    public String officer() { return officer; }
    public void winterStart() {
        if(players()==1 && map.id().equals("long"))depot.winterStart();
    }
    public void winterEnd() { depot.winterEnd(); }
    public List<FirstDelivery.View> firstDeliveries(Predicate<String> ready) {
        return traffic.firstDeliveries(depot,map,ready);
    }
    public ru.lastbahmut.core.TimberRoute.View timberRoute(long id) { return traffic.timber(id); }
    public Depot.Progress progress(Recipe type) { return depot.progress(type); }
    Front.Point sector(String site) {
        var at=map.point(site);
        return front.flag(Grid.slot(at.x(),at.z(),map));
    }
    public void appoint(String id) { officer=id; }
    public void dismiss(String id) { if (officer.equals(id)) officer=""; }
    public Shipment shipment() { return shipment; }
    public void shipment(Shipment choice) { shipment=java.util.Objects.requireNonNull(choice); }
    public void frontNews(boolean success,long now) {
        if (now<0 || now<=newsAt) return;
        newsAt=now;
        bonus=success;
    }
    public boolean bonus() { return bonus; }
    public Map<Item,Integer> nextSupplies() {
        var goods=supplies(shipment,players());
        if (bonus) {
            goods.merge(Item.FOOD,ru.lastbahmut.campaign.Profile.scale(30,players()),Integer::sum);
            goods.merge(Item.MATERIAL,ru.lastbahmut.campaign.Profile.scale(10,players()),Integer::sum);
        }
        return goods;
    }
    Map<Item,Integer> dispatch() {
        var manifest=nextSupplies();
        shipment=Shipment.MIXED;
        bonus=false;
        return manifest;
    }

    public static int units(Item item) {
        return switch(item) {
            case FOOD -> 30;
            case ARROWS -> 128;
            case IRON -> 32;
            case KIT,REPAIR -> 8;
            case ARMOUR -> 4;
            case SHELLS,CHARGE -> 6;
            case BANDAGE -> 16;
            default -> 50;
        };
    }
    public static int slots(Map<Item,Integer> goods) {
        int slots=0;
        for (var entry:goods.entrySet()) {
            if (entry.getValue()<0) throw new IllegalArgumentException("Отрицательная партия");
            slots=Math.addExact(slots,Math.ceilDiv(entry.getValue(),units(entry.getKey())));
        }
        return slots;
    }
    public static String name(Item item) {
        return switch(item) {
            case FOOD -> "пайки"; case ARROWS -> "стрелы"; case STONE -> "камень";
            case KIT -> "оружие"; case TIMBER -> "древесина"; case MATERIAL -> "стройматериалы";
            case IRON -> "железо"; case GRAIN -> "зерно"; case FLOUR -> "мука"; case COAL -> "уголь";
            case ORE -> "руда"; case REINFORCED -> "усиленные материалы"; case CLOTH -> "ткань";
            case BANDAGE -> "бинты"; case ARMOUR -> "броня"; case REPAIR -> "ремкомплекты";
            case SHELLS -> "снаряды"; case CHARGE -> "заряды";
        };
    }
    public static String vehicle(Transport type) {
        if (type==null) return "Автовыбор";
        return switch(type) {
            case PORTER -> "Носильщик"; case HANDCART -> "Тележка"; case PACK_ANIMAL -> "Вьючное";
            case WAGON -> "Повозка"; case HEAVY_WAGON -> "Тяжёлая"; case SLED -> "Сани"; case TRAIN -> "Поезд";
        };
    }
    public static String title(Shipment choice) {
        return switch(choice) {
            case MIXED -> "Смешанная"; case FOOD -> "Провиант"; case TOOLS -> "Инструменты";
            case SIEGE -> "Осадная"; case MEDICAL -> "Санитарная";
        };
    }
    public static Map<Item,Integer> supplies(Shipment choice,int players) {
        var base=new EnumMap<>(Depot.supplies(players));
        if (choice==Shipment.MIXED) return base;
        // Trade four crate slots (scaled by party size) for exactly the same freight budget.
        int wanted=Math.max(1,Math.round(4*players/6f));
        Item add=switch(choice) {
            case FOOD -> Item.FOOD; case TOOLS -> Item.REPAIR; case SIEGE -> Item.SHELLS;
            case MEDICAL -> Item.BANDAGE; default -> throw new IllegalArgumentException();
        };
        for (Item other : List.of(Item.ARROWS,Item.TIMBER,Item.FOOD,Item.IRON)) {
            if (wanted==0 || other==add) continue;
            int n=base.get(other), remove=Math.min(wanted,Math.ceilDiv(n,units(other)));
            int left=Math.max(0,n-remove*units(other));
            if (left==0) base.remove(other); else base.put(other,left);
            base.merge(add,remove*units(add),Integer::sum);
            wanted-=remove;
        }
        return base;
    }

    private boolean friendly(int x,int z,boolean supply) {
        var flag=front.flag(Grid.slot(x,z,map));
        return flag.owner()==Front.HUMAN && !flag.contested() && !flag.disputed() && (!supply || flag.supplied());
    }
    private boolean controlled(Location s,boolean supply) {
        // A bay across a sector boundary cannot grant access to a captured building.
        return front==null || friendly(s.x,s.z,supply) &&
                (s.buildingX==0 || friendly(s.buildingX,s.buildingZ,supply));
    }
    private boolean controlled(Location s) { return controlled(s,false); }
    public boolean open(int id) {
        var s=sites.get(id);
        return s!=null && s.redirect<0 && !s.damaged && controlled(s);
    }
    boolean canRecover(double x,double z) {
        return inside((int)x,(int)z) && (front==null || friendly((int)x,(int)z,true));
    }
    public String refit(int store,double x,double z) { return traffic.refit(store,x,z); }
    public int wagons(int store) { return freight.parked(store); }
    /** The first crew member is the driver. Empty, enemy and external reinforcement crews have no local ID. */
    public long driverId(long trip) { return depot.driverId(trip); }
    /** A reserved load is still in the warehouse until boarding has completed. */
    public boolean carrying(long trip) { return traffic.carrying(trip) || freight.carrying(trip); }
    public String vehicleAt(double x,double z) { return traffic.vehicleAt(x,z); }
    /** A withdrawal wagon already applied damage. Do not halve survivors a second time. */
    public void wreck(double x,double z,Map<Item,Integer> goods) {
        if (goods==null || goods.isEmpty()) return;
        if (!(x>=0 && x<map.width() && z>=0 && z<map.length()) || !valid(goods) || slots(goods)>40)
            throw new IllegalArgumentException("Некорректный груз повозки");
        var batch=new EnumMap<Item,Integer>(Item.class);
        for (var entry:goods.entrySet()) {
            int left=entry.getValue();
            while (left>0) {
                int n=Math.min(left,(20-slots(batch))*units(entry.getKey()));
                batch.put(entry.getKey(),n);
                left-=n;
                if (slots(batch)>=20 || batch.size()>=7) {
                    traffic.wreck(x,z,batch);
                    batch.clear();
                }
            }
        }
        if (!batch.isEmpty()) traffic.wreck(x,z,batch);
    }
    public boolean supplied(int id) {
        var s=sites.get(id);
        return s!=null && s.redirect<0 && !s.damaged && controlled(s,true);
    }
    /** A cut or a contested flag can clear. A deliberate closure or enemy occupation ends a pickup. */
    boolean canWaitForPickup(int id) {
        var s=sites.get(id);
        if(s==null || s.redirect>=0 || s.damaged)return false;
        if(front==null)return true;
        return owned(s.x,s.z) && (s.buildingX==0 || owned(s.buildingX,s.buildingZ));
    }

    private boolean owned(int x,int z) {
        return front.flag(Grid.slot(x,z,map)).owner()==Front.HUMAN;
    }
    private Map<Item,Integer> stock(Location site) { return site.id==0 ? depot.stock() : site.goods; }
    int rear(Item item) { return open(0) ? amount(0,item) : 0; }
    int amount(int id,Item item) {
        var s=sites.get(id);
        return s==null ? 0 : stock(s).getOrDefault(item,0)-s.held.getOrDefault(item,0);
    }
    public Store store(int id) {
        var s=sites.get(id);
        if (s==null) return null;
        return new Store(id,s.x,s.z,s.slots,open(id),Map.copyOf(stock(s)));
    }
    BattleMap.Point point(int id) {
        var s=sites.get(id);
        return new BattleMap.Point(s.x,map.feet(s.x,s.z),s.z);
    }
    public List<Store> stores() { return sites.keySet().stream().map(this::store).toList(); }
    public Map<Item,Integer> available(int id) {
        var result=new EnumMap<Item,Integer>(Item.class);
        for (var item:Item.values()) if (amount(id,item)>0) result.put(item,amount(id,item));
        return Map.copyOf(result);
    }
    public int create(int x,int z,int size) {
        if (!inside(x,z) || !CAPACITIES.contains(size) || nextStore>=64
                || sites.values().stream().anyMatch(s->Math.hypot(s.x-x,s.z-z)<6)) return -1;
        var s=new Location(nextStore,x,z,size);
        if (!controlled(s)) return -1;
        sites.put(nextStore,s);
        return nextStore++;
    }
    private boolean inside(int x,int z) { return x>0 && z>0 && x<map.width()-1 && z<map.length()-1; }

    /** High keys are stable links to completed engineering sites, including legacy material balances. */
    public int field(int key,int x,int z,int size,boolean intact,int basic,int steel,int buildingX,int buildingZ) {
        if (key<1 || !inside(x,z) || !inside(buildingX,buildingZ) || !CAPACITIES.contains(size)
                || basic<0 || steel<0 || (long)basic+steel>size)
            throw new IllegalArgumentException("Некорректный полевой склад");
        int id=Math.addExact(10000,key);
        var s=sites.get(id);
        if(s==null) {
            s=new Location(id,x,z,size);
            s.buildingX=buildingX;
            s.buildingZ=buildingZ;
            if (basic>0) s.goods.put(Item.MATERIAL,basic);
            if (steel>0) s.goods.put(Item.REINFORCED,steel);
            sites.put(id,s);
        } else if (s.x!=x || s.z!=z || s.slots!=size || s.buildingX!=buildingX || s.buildingZ!=buildingZ)
            throw new IllegalStateException("Дублирование склада");
        s.damaged=!intact;
        return id;
    }
    private static boolean valid(Map<Item,Integer> goods) {
        return goods!=null && !goods.isEmpty() && goods.entrySet().stream().allMatch(e->
            e.getKey()!=null && e.getValue()!=null && e.getValue()>0 && e.getValue()<=Depot.CAPACITY);
    }
    private boolean enough(Location s,Map<Item,Integer> goods) {
        return s!=null && open(s.id) && valid(goods)
                && goods.entrySet().stream().allMatch(e->amount(s.id,e.getKey())>=e.getValue());
    }
    public boolean reserve(int id,Map<Item,Integer> goods) {
        var s=sites.get(id);
        if (!enough(s,goods)) return false;
        goods.forEach((item,n)->s.held.merge(item,n,Integer::sum));
        return true;
    }
    /** A second evacuation may collect the remaining physical goods from a closed friendly base. */
    public boolean reserveEvacuation(int id,Map<Item,Integer> goods) {
        var s=sites.get(id);
        if(s==null || s.redirect<0 || s.damaged || !controlled(s) || !valid(goods)
                || goods.entrySet().stream().anyMatch(e->amount(id,e.getKey())<e.getValue()))return false;
        goods.forEach((item,n)->s.held.merge(item,n,Integer::sum));
        return true;
    }
    /** A physical pickup consumes both the applicable reservation and the corresponding stock. */
    public boolean issue(int id,Map<Item,Integer> goods) {
        return supplied(id) && takeHeld(id,goods);
    }
    /** A retreat is allowed to board its reserved goods after the same headquarters closes the store. */
    public boolean evacuate(int id,Map<Item,Integer> goods) {
        var site=sites.get(id);
        return site!=null && !site.damaged && controlled(site) && takeHeld(id,goods);
    }
    private boolean takeHeld(int id,Map<Item,Integer> goods) {
        var site=sites.get(id);
        if(!valid(goods) || goods.entrySet().stream().anyMatch(e->
                site.held.getOrDefault(e.getKey(),0)<e.getValue() || stock(site).getOrDefault(e.getKey(),0)<e.getValue()))
            return false;
        release(id,goods);
        goods.forEach((item,n)->stock(site).merge(item,-n,Integer::sum));
        return true;
    }
    public void release(int id,Map<Item,Integer> goods) {
        var s=sites.get(id);
        if (s==null || !valid(goods) || goods.entrySet().stream().anyMatch(e->s.held.getOrDefault(e.getKey(),0)<e.getValue()))
            throw new IllegalArgumentException("Не найдена бронь на складе");
        goods.forEach((item,n)->s.held.compute(item,(k,left)->left==n.intValue()?null:left-n));
    }
    public boolean withdraw(int id,Map<Item,Integer> goods) {
        var s=sites.get(id);
        if (!enough(s,goods)) return false;
        goods.forEach((item,n)->stock(s).merge(item,-n,Integer::sum));
        return true;
    }
    /** One nearby stock must cover the entire bill. An interrupted supply line does not empty a bunker. */
    public int accessibleBatch(int x,int z,Item item,int radius) {
        int max=0;
        for(var s:sites.values())if(open(s.id) && Math.hypot(s.x-x,s.z-z)<=radius)
            max=Math.max(max,amount(s.id,item));
        return max;
    }
    int receivingStore(int x,int z,Item item,int radius) {
        int chosen=-1,stock=-1;
        double closest=Double.POSITIVE_INFINITY;
        for(var s:sites.values()) {
            double distance=Math.hypot(s.x-x,s.z-z);
            if(distance>radius || !supplied(s.id))continue;
            int amount=amount(s.id,item)+incoming(s.id,item)+freight.pending(s.id,item);
            if(amount>stock || amount==stock && distance<closest) {
                chosen=s.id;
                stock=amount;
                closest=distance;
            }
        }
        return chosen;
    }
    public boolean takeNear(int x,int z,Item item,int amount,int radius) {
        if (item==null || amount<=0 || radius<0) return false;
        int id=source(x,z,item,amount,radius,false);
        return id>=0 && withdraw(id,Map.of(item,amount));
    }
    int source(double x,double z,Item item,int amount,double radius,boolean convoy) {
        Location nearest=null;
        double limit=radius;
        for (var s:sites.values()) {
            double distance=Math.hypot(x-s.x,z-s.z);
            if (distance>limit || !(convoy?supplied(s.id):open(s.id)) || amount(s.id,item)<amount) continue;
            if (nearest==null || distance<limit) { nearest=s; limit=distance; }
        }
        return nearest==null?-1:nearest.id;
    }
    public boolean deposit(int id,Map<Item,Integer> goods) {
        var s=sites.get(id);
        if (s==null || !valid(goods) || !fits(s,goods,false)) return false;
        goods.forEach((item,n)->stock(s).merge(item,n,Integer::sum));
        return true;
    }
    boolean deliver(int id,Map<Item,Integer> goods) { return open(id) && deposit(id,goods); }
    boolean deliver(long trip,int id,Map<Item,Integer> goods,double x,double y,double z) {
        if(!supplied(id) || !valid(goods) || !fits(sites.get(id),goods,false))return false;
        int boxes=slots(goods);
        if(unloading!=null && !unloading.ready(trip,id,boxes))return false;
        if(!deposit(id,goods))return false;
        long sequence=receipts.isEmpty()?1:receipts.getLast().id()+1;
        if(receipts.size()==64)receipts.removeFirst();
        receipts.add(new Receipt(sequence,trip,id,(int)x,(int)Math.round(y),(int)z,boxes,tick));
        if(chronicle!=null)chronicle.receipt(tick,trip,id,boxes);
        return true;
    }
    boolean canReceiveRecruits(int id,Map<Item,Integer> goods,boolean guards) {
        return open(id) && fits(sites.get(id),goods,id==0 && guards);
    }
    private boolean fits(Location s,Map<Item,Integer> goods,boolean consumeRations) {
        int used=slots(stock(s));
        // A watch can eventually empty the fortress pantry even with no free workers.
        if(consumeRations)used-=Math.ceilDiv(stock(s).getOrDefault(Item.FOOD,0),units(Item.FOOD));
        for (var e:goods.entrySet()) {
            int before=consumeRations && e.getKey()==Item.FOOD ? 0 : stock(s).getOrDefault(e.getKey(),0);
            int unit=units(e.getKey());
            used+=Math.ceilDiv(before+e.getValue(),unit)-Math.ceilDiv(before,unit);
        }
        return used<=s.slots;
    }
    public boolean close(int source,int redirect) {
        if (source==redirect || !open(source) || !supplied(redirect)) return false;
        sites.get(source).redirect=redirect;
        depot.redirect(source,redirect);
        freight.redirect(this,source,redirect);
        traffic.redirect(source,redirect);
        return true;
    }
    int destination(int id) {
        var s=sites.get(id);
        for (int i=0;s!=null && s.redirect>=0 && i<sites.size();i++) s=sites.get(s.redirect);
        if (s==null || s.redirect>=0) throw new IllegalArgumentException("Неизвестный склад или петля");
        return s.id;
    }
    public boolean reopen(int id) {
        var s=sites.get(id);
        if (s==null || s.redirect<0 || !controlled(s) || s.damaged) return false;
        s.redirect=-1;
        return true;
    }

    public int incoming(int id,Item item) {
        return freight.incoming(id,item)+traffic.incoming(id,item)+(id==0?depot.returning(item):0);
    }
    int space(int id,Item item) {
        var s=sites.get(id);
        if (s==null || !open(id)) return 0;
        int available=s.slots;
        for (Item other : Item.values()) if (other!=item)
            available-=Math.ceilDiv(stock(s).getOrDefault(other,0)+incoming(id,other)+depot.earmarked(id,other),units(other));
        return Math.max(0,available*units(item)-stock(s).getOrDefault(item,0)-incoming(id,item)-depot.earmarked(id,item));
    }
    boolean room(int id,Item item,int count,boolean reserved) {
        if (!supplied(id) || count<=0) return false;
        if (!reserved) return space(id,item)>=count;
        var s=sites.get(id);
        int used=0;
        for (Item k:Item.values())
            used+=Math.ceilDiv(stock(s).getOrDefault(k,0)+incoming(id,k)+depot.earmarked(id,k),units(k));
        return used<=s.slots;
    }
    public boolean production(Recipe type,int workers,int target,int batches,int priority) {
        return sites.containsKey(target) && (workers==0 || supplied(target)) && depot.order(type,workers,target,batches,priority);
    }
    /** One shift and one deposit per recipe. A remote plant uses its own supply line and collection point. */
    public static boolean produces(BattleMap map,String site,Recipe type) {
        if(!map.points().containsKey(site))return false;
        if(map.id().equals("long") && (site.equals("camp") && type==Recipe.BAKERY
                || site.equals("necropolis") && type==Recipe.BANDAGE))return true;
        if(site.equals(type.site))return true;
        return switch(type.site) {
            case "workshop" -> switch(site) {
                case "foundry","cityForge","ironworks","siege" -> true;
                default -> false;
            };
            case "farm" -> site.equals("farmEast");
            case "mine" -> site.equals("passMine");
            case "coal" -> site.equals("mine") && !map.points().containsKey("coal");
            case "sawmill" -> site.equals("largeSawmill");
            default -> false;
        };
    }
    public String location(Recipe type) {
        String at=depot.location(type);
        return at.equals("coal") && !map.points().containsKey(at)?"mine":at;
    }
    public boolean productionAt(String site,Recipe type,int workers,int target,int batches,int priority) {
        if(!produces(map,site,type) || workers>0 && !supplied(target))return false;
        if(!sites.containsKey(target))return false;
        return depot.relocate(type,site.equals("mine") && type==Recipe.COAL?"coal":site,workers,target,batches,priority);
    }
    public List<Depot.Shift> shifts(Predicate<String> available) { return depot.shiftsView(available); }
    public void threat(int x,int z,long seen) { if (inside(x,z)) freight.threat(x,z,seen); }
    public int order(Mode mode,int source,int target,Item item,int minimum,int goal,int priority,
                     Transport transport,int guards,Path path,Item back,int interval,String driver) {
        if (item==null || !sites.containsKey(target) || source==target || source!=-1 && !sites.containsKey(source)
                || mode!=Mode.REQUEST && source==-1 || goal<1 || goal>sites.get(target).slots*units(item)
                || minimum<1 || minimum>goal || priority<1 || priority>5 || guards< -1 || guards>3
                || transport==Transport.TRAIN || interval<15 || interval>3600 || driver==null
                || !driver.isEmpty() && (mode!=Mode.ONCE || source<0) || path==null || mode==null) return -1;
        return freight.add(mode,source,target,item,minimum,goal,priority,transport,guards,path,back,interval,driver);
    }
    public boolean manage(int id,String action) { return freight.manage(this,id,action); }
    public Freight.Policy policy() {return freight.policy();}
    public void policy(Freight.Policy value) {freight.policy(value);}
    public String shortage() {return freight.shortage(this);}
    public List<Freight.OrderView> orders() { return freight.orders(this); }
    public List<Freight.TripView> trips() { return freight.trips(); }
    public boolean control(long id,String action,int target) {
        if(!(target<0 || supplied(target)) || !freight.control(id,action,target))return false;
        if(action.equals("redirect") || action.equals("recall"))cancelUnloading(id);
        return true;
    }
    public int players() { return traffic.players(); }
    Freight freight() { return freight; }
    BattleMap map() { return map; }
    Depot depot() { return depot; }
    Convoys traffic() { return traffic; }
    Set<Integer> ids() { return sites.keySet(); }

    void validate() {
        planner.validate();
        if(receipts.size()>64)throw new IllegalArgumentException("Чрезмерный журнал поставок");
        long sequence=0,previousTick=0;
        for(var receipt:receipts) {
            if(receipt.id()<=0 || sequence!=0 && receipt.id()!=sequence+1 || receipt.trip()<=0
                    || !sites.containsKey(receipt.destination()) || !inside(receipt.x(),receipt.z())
                    || receipt.y()<=0 || receipt.y()>320 || receipt.tick()<previousTick || receipt.boxes()<1)
                throw new IllegalArgumentException("Повреждена квитанция поставки");
            sequence=receipt.id();
            previousTick=receipt.tick();
        }
        if (sites.size()>576 || nextStore<3 || nextStore>64 || !sites.containsKey(0)
                || officer==null || officer.length()>64 || shipment==null)
            throw new IllegalArgumentException("Повреждён реестр складов");
        for (var row:sites.entrySet()) {
            var s=row.getValue();
            if (s.id!=row.getKey() || s.id<0 || s.id>=nextStore && s.id<=10000 || s.redirect==s.id
                    || (s.buildingX!=0 || s.buildingZ!=0) && !inside(s.buildingX,s.buildingZ)
                    || s.redirect< -1 || !inside(s.x,s.z) || !SIZES.contains(s.slots) || (s.id==0)!=(s.slots==1000)
                    || s.id==0 && !s.goods.isEmpty() || slots(stock(s))>s.slots || slots(s.held)>s.slots
                    || s.held.keySet().stream().anyMatch(i->amount(s.id,i)<0))
                throw new IllegalArgumentException("Некорректный склад №"+s.id);
            destination(s.id);
        }
        for (var r:Recipe.values()) if (!sites.containsKey(depot.recipient(r)))
            throw new IllegalArgumentException("Утерян получатель заказа");
        freight.validate(this);
    }
}
