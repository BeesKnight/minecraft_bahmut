package ru.lastbahmut.economy;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiPredicate;
import java.util.function.Consumer;
import java.util.function.Predicate;
import ru.lastbahmut.campaign.Profile;
import ru.lastbahmut.core.TimberRoute;
import ru.lastbahmut.maps.routing.Routing;
import ru.lastbahmut.campaign.Campaign.Player;
import ru.lastbahmut.simulation.Navigation;
import ru.lastbahmut.economy.Depot.Recipe;
import ru.lastbahmut.economy.Depot.Item;
import ru.lastbahmut.front.Front;
import ru.lastbahmut.maps.BattleMap;
import ru.lastbahmut.military.Army;
import ru.lastbahmut.military.Army.Fighter;

/** Physical dispatch. Each load is removed from the source once and credited only at its destination. */
public final class Convoys {
    public record View(long id, boolean human, double x, double y, double z, int boxes, String cargo) {}
    private record Corner(double x, double z) {}
    private enum Route { REINFORCEMENTS, COLLECTION, SUPPLY, FORGE, NECROPOLIS, SALVAGE, CAMP, ORDNANCE, RECOVERY }

    private static final class Trip {
        long id;
        boolean human, loaded, returning, refit, aborted, evacuating, gun;
        Route route;
        Recipe type;
        int site, loading;
        int destination;
        Map<Item,Integer> manifest;
        Trophies.Crate crate;
        long origin;
        long smith; // Who prepared the repair kit before this crew left the depot.
        int smithWork;
        Wreckage cargo;
        long squad;
        int quantity, leg, pressure;
        double x,z;
        List<Corner> path;
        TimberRoute timber;
        final Haul haul=new Haul();

        double height(Navigation nav) {
            if(timber!=null)return timber.view(x,z).position().y();
            if(haul.y()!=0)return haul.y();
            return nav==null?64:nav.floor(x,z);
        }

        void timberLeg(Routing.Position goal) {
            path = List.of(new Corner(goal.x(),goal.z()));
            leg = 0;
        }

        boolean moveTimber(Navigation nav) {
            if (leg==path.size()) return true;
            if (nav==null) return false;
            var goal = returning ? TimberRoute.store(nav.map()) : TimberRoute.loading(nav.map());
            var next = timber.advance(nav.routing(),id,x,z,goal);
            x=next.x();
            z=next.z();
            if (!next.equals(goal) || timber.view(x,z).status()!=Routing.Status.ARRIVED) return false;
            leg=path.size();
            timber.forget(nav.routing(),id);
            return true;
        }

        Trip(long id, Route route, BattleMap.Point at, boolean human) {
            this.id = id;
            this.route = route;
            this.human = human;
            this.loaded = true;
            x = at.x();
            z = at.z();
        }

        void travel(BattleMap map, BattleMap.Point dest, boolean open) {
            haul.reset();
            if (timber!=null && returning && destination==0) {
                timber.turnaround();
                timberLeg(TimberRoute.store(map));
                return;
            }
            timber=null;
            leg = 0;
            path = new ArrayList<>();
            double road = map.point("bridge").x(), river = map.point("bridge").z();
            if (route==Route.SUPPLY && destination!=0 && (z-river)*(dest.z()-river)>0
                    && Math.hypot(x-dest.x(),z-dest.z())<=96) {
                path.add(new Corner(dest.x(),dest.z()));
                return;
            }
            if ((z - river) * (dest.z() - river) < 0 && !open) {
                var north = map.point("westA");
                var south = map.point("westB");
                double entry = z < river ? north.z() : south.z();
                double exit = z < river ? south.z() : north.z();
                path.add(new Corner(x, entry));
                path.add(new Corner(north.x(), entry));
                path.add(new Corner(south.x(), exit));
                path.add(new Corner(road, exit));
            } else path.add(new Corner(road, z));
            path.add(new Corner(road, dest.z()));
            path.add(new Corner(dest.x(), dest.z()));
        }

        boolean move(Navigation nav) {
            if(nav!=null) {
                if(leg==path.size())return true;
                var target=path.getLast();
                var kind=boxes()>20?ru.lastbahmut.logistics.Transport.HEAVY_WAGON:ru.lastbahmut.logistics.Transport.WAGON;
                boolean gunBay=gun && !returning;
                double radius=gunBay?0:route==Route.RECOVERY && !returning?1:route==Route.COLLECTION?10:4;
                double offset=gunBay?0:.5;
                var next=haul.advance(nav,id,x,z,target.x+offset,target.z+offset,Haul.profile(kind,boxes()),radius);
                x=next.x();
                z=next.z();
                if(haul.status()!=Routing.Status.ARRIVED)return false;
                leg=path.size();
                nav.routing().forget(Haul.key(id));
                return true;
            }
            double remaining = (boxes() > 20 ? 4.0 : 6.0) / Profile.SECOND;
            while (remaining > 0 && leg < path.size()) {
                Corner p = path.get(leg);
                double dx = p.x-x, dz = p.z-z, distance = Math.hypot(dx,dz);
                if (distance <= remaining) {
                    x = p.x;
                    z = p.z;
                    remaining -= distance;
                    leg++;
                } else {
                    x += remaining * dx / distance;
                    z += remaining * dz / distance;
                    remaining = 0;
                }
            }
            return leg == path.size();
        }

        boolean hasDriver() { return human && route != Route.REINFORCEMENTS; }
        int boxes() {
            if (!loaded) return 0;
            return switch (route) {
                case REINFORCEMENTS -> quantity;
                case COLLECTION -> Math.ceilDiv(quantity, Logistics.units(type.product));
                case FORGE -> Math.ceilDiv(quantity,Logistics.units(Item.KIT));
                case ORDNANCE -> Math.ceilDiv(quantity,Logistics.units(Item.SHELLS));
                case CAMP -> Math.ceilDiv(quantity,Logistics.units(Item.FOOD));
                case NECROPOLIS -> Math.ceilDiv(quantity, 16);
                case SUPPLY -> Math.ceilDiv(quantity,Logistics.units(Item.ARROWS));
                case SALVAGE -> 1;
                case RECOVERY -> cargo.boxes();
            };
        }

        int loadingTicks() { return !refit?40:smith!=0?200:300; }
        String label() {
            if(type==Recipe.MILL && !loaded)return returning?"Возница без муки":
                    leg==path.size()?"У мельницы · ждёт муку":"За мукой";
            if (refit) {
                if(aborted)return "Возница возвращается";
                String credit=smith!=0?" · кузнец Илья":"";
                if(loaded)return "Восстановленная повозка №"+cargo.chassis+credit;
                return (loading>0?"Ремонт · "+Math.ceilDiv(loadingTicks()-loading,20)+" с":"Возница с ремкомплектом")+credit;
            }
            if (!loaded) return returning ? "К складу" : "За грузом";
            return (evacuating?"Вывоз · ":"")+switch (route) {
                case REINFORCEMENTS -> "Тыловое пополнение";
                case COLLECTION -> "Партия · "+Logistics.name(type.product);
                case FORGE -> "Оружие";
                case NECROPOLIS -> "Энергия";
                case CAMP -> "Провиант";
                case ORDNANCE -> "Снаряды";
                case SUPPLY -> "Стрелы";
                case SALVAGE -> "Трофеи · " + crate.label;
                case RECOVERY -> "Из обломков №" + origin + " · " + cargo.label();
            };
        }
    }

    private long next = 1, arrivals, lost, enemyLost, lastMillCart;
    private int weapons, energy, provisions, ordnance;
    private int bridgeKits;
    private final FirstDelivery firstDelivery = new FirstDelivery();
    private final Map<Long, Trip> trips = new LinkedHashMap<>();
    private Map<Long,Wreckage> debris = new LinkedHashMap<>();
    private transient int players;
    private Logistics network;
    private transient Navigation navigation;
    private transient List<Player> online;
    public void witnesses(List<Player> soldiers,Navigation nav) { online=soldiers; navigation=nav; }
    public Logistics logistics(BattleMap map,Depot depot) {
        if (network==null) network=new Logistics(map);
        network.attach(map,depot,front,this);
        return network;
    }
    int players() { return players; }
    boolean carrying(long trip) {
        var t=trips.get(trip);
        return t!=null && t.human && t.loaded && t.boxes()>0;
    }
    boolean open() { return open; }
    long allocate() { return next++; }
    long nextTrip() { return next; }
    boolean freeId(long id) { return id<next && !trips.containsKey(id) && !debris.containsKey(id); }
    boolean crater(double x,double z) { return crater!=null && crater.test(x,z); }
    void received() { arrivals++; }
    void wreck(double x,double z,Map<Item,Integer> goods) {
        var w=new Wreckage(allocate(),true,-1);
        w.x=x; w.z=z; w.goods.putAll(goods);
        debris.put(w.id,w);
    }
    void lostFreight(long id,double x,double z,Item item,int quantity,long chassis) {
        lost++;
        if (quantity<=0 && chassis==0) return;
        var w=new Wreckage(id,true,-1);
        w.chassis=chassis;
        if (quantity>0) w.goods.put(item,quantity);
        if (w.spill(x,z)) debris.put(id,w);
    }
    public TimberRoute.View timber(long id) {
        var t=trips.get(id);
        return t==null || t.timber==null ? null : t.timber.view(t.x,t.z);
    }
    boolean smithBusy(long id) {
        return trips.values().stream().anyMatch(t->t.smith==id && t.smithWork>0);
    }
    record Collection(long id,boolean loaded,int destination,int x,int z,int eta,FirstDelivery.Motion motion) {}
    boolean collecting(Recipe type) {
        for(var t:trips.values())if(t.type==type && !t.returning)return true;
        return false;
    }
    List<FirstDelivery.View> firstDeliveries(Depot depot,BattleMap map,Predicate<String> ready) {
        return firstDelivery.view(depot,map,ready);
    }
    Collection collection(Recipe type) { return collection(type,0); }
    Collection collection(Recipe type,long id) {
        for(var t:trips.values())if((id==0 || t.id==id) && t.type==type && (!t.returning || t.loaded)) {
            if (t.timber!=null) {
                var view=t.timber.view(t.x,t.z);
                return new Collection(t.id,t.loaded,t.destination,(int)t.x,(int)t.z,
                        view.remainingTicks()<0 ? -1 : (int)Math.ceil(view.remainingTicks()/Profile.SECOND),
                        FirstDelivery.Motion.valueOf(view.status().name()));
            }
            if(navigation!=null || t.haul.y()!=0)return new Collection(t.id,t.loaded,t.destination,
                    (int)t.x,(int)t.z,t.haul.eta(),FirstDelivery.Motion.valueOf(t.haul.status().name()));
            double left=0,x=t.x,z=t.z;
            for(int i=t.leg;i<t.path.size();i++) {
                var p=t.path.get(i);
                left+=Math.hypot(p.x-x,p.z-z);
                x=p.x;z=p.z;
            }
            return new Collection(t.id,t.loaded,t.destination,(int)t.x,(int)t.z,(int)Math.ceil(left/6),FirstDelivery.Motion.NONE);
        }
        return null;
    }
    int incoming(int target,Item item) {
        int n=0;
        for (var t:trips.values()) if (t.destination==target && t.human) {
            // Until milling finishes, the same future load already occupies its reserved warehouse slots.
            if (t.route==Route.COLLECTION && t.type.product==item && (!t.returning || t.loaded)
                    && !(t.type==Recipe.MILL && !t.returning && network!=null && network.depot().milling())) n+=t.type.quantity;
            if (t.route==Route.REINFORCEMENTS && t.manifest!=null) n+=t.manifest.getOrDefault(item,0);
            if (t.returning && t.loaded) {
                if (t.route==Route.RECOVERY) n+=t.cargo.goods.getOrDefault(item,0);
                if (t.route==Route.SALVAGE && t.crate.item==item) n+=t.quantity;
                if (t.route==Route.SUPPLY && item==Item.ARROWS) n+=t.quantity;
            }
        }
        return n;
    }
    void redirect(int from,int to) {
        for (var t:trips.values()) if (t.human && t.destination==from) {
            network.cancelUnloading(t.id);
            t.destination=to;
            if (t.returning || t.route==Route.REINFORCEMENTS)
                t.travel(network.map(),network.point(to),open);
        }
    }
    private void home(Trip t,BattleMap map) {
        if (!t.human || network==null) { t.travel(map,map.spawn(t.human),open); return; }
        t.destination=network.destination(t.destination);
        t.travel(map,network.point(t.destination),open);
    }
    private boolean credit(Trip t,Map<Item,Integer> goods,Predicate<String> available) {
        if (t.destination==0 && !available.test("store")) return false;
        if (network!=null) return network.deliver(t.id,t.destination,goods,t.x,t.height(navigation),t.z);
        throw new IllegalStateException("Не подключён реестр складов");
    }
    /** A rear convoy needs no driver. Its recruits arrive only with the complete cargo. */
    public boolean recruitsPossible(boolean rearOpen,boolean guards) {
        for(var t:trips.values())if(t.route==Route.REINFORCEMENTS && (t.destination!=0 || rearOpen)
                && network.canReceiveRecruits(t.destination,t.manifest==null?Depot.supplies(players):t.manifest,guards))
            return true;
        int target=network.destination(0);
        if(target==0 && !rearOpen)return false;
        // The next dispatch consumes the selected manifest and bonus, then defaults to mixed.
        // Even a missing bonus must not turn a potentially deliverable load into a deadlock.
        return network.canReceiveRecruits(target,Logistics.supplies(network.shipment(),players),guards)
                || network.canReceiveRecruits(target,Depot.supplies(players),guards);
    }
    public void restore(int players) {
        this.players = players;
        if (debris == null) debris = new LinkedHashMap<>();
    }
    private boolean open = true;
    private transient Front front;
    private transient boolean receiving = true;
    public void receiving(boolean open) { receiving = open; }
    private transient BiPredicate<Double,Double> crater;
    public void craters(BiPredicate<Double,Double> test) { crater = test; }
    private Trophies trophies;

    public Convoys(int players) {
        this.players = players;
        weapons = Profile.scale(40,players);
        energy = Profile.scale(48,players);
        provisions = Profile.scale(28,players);
        bridgeKits = 8;
        ordnance = Math.max(6,Profile.scale(18,players));
    }

    public void attach(Front control, boolean initialize) {
        front = control;
        if (initialize) trophies = new Trophies(control);
        if (trophies == null) throw new IllegalArgumentException("Отсутствуют склады участков");
    }

    public Trophies trophies() { return trophies; }

    public List<View> wrecks() {
        return debris.values().stream().map(w -> new View(w.id,w.human,w.x,
                navigation==null?64:navigation.floor(w.x,w.z),w.z,w.boxes(),
            w.label() + (w.booking == 0 ? "" : " • вывоз №" + w.booking))).toList();
    }

    private Wreckage nearby(double x,double z) {
        double d=5;
        Wreckage found=null;
        for (var w : debris.values()) {
            double distance=Math.hypot(w.x-x,w.z-z);
            if (distance<=d && (found==null || distance<d)) {
                d=distance;
                found=w;
            }
        }
        return found;
    }

    public String wreckAt(double x,double z) {
        var w=nearby(x,z);
        return w==null ? "" : "Обломки №"+w.id+" • "+w.label()
            + (w.booking==0 ? w.chassis>0?" • /lb route refit 0":" • /lb salvage" : " • за грузом едет обоз №"+w.booking);
    }

    String vehicleAt(double x,double z) {
        var w=nearby(x,z);
        if (w==null) return "Подойдите к остовам повозки на пять блоков.";
        if (w.chassis==0) return "Рама разбита · возможен только вывоз груза.";
        if (w.booking!=0) return "Уже назначен рейс №"+w.booking;
        return (w.human?"Своя":"Трофейная")+" повозка №"+w.chassis+" · "+w.boxes()+" ящ. · нужен ремкомплект";
    }

    /** A replacement driver leaves a real warehouse with one kit. The wreck still owns its load. */
    String refit(int store,double x,double z) {
        var w=nearby(x,z);
        if (w==null || w.booking!=0 || w.chassis==0) return vehicleAt(x,z);
        if (!network.supplied(store) || !network.canRecover(w.x,w.z) || blocked(network.map(),w))
            return "Для ремонта нужны свой сектор, снабжение и доступный склад.";
        var depot=network.depot();
        if (!depot.driver(next)) return "Нет свободного возницы.";
        if (!network.withdraw(store,Map.of(Item.REPAIR,1))) {
            depot.releaseDriver(next,true);
            return "На складе №"+store+" нужен ремкомплект.";
        }
        var t=new Trip(allocate(),Route.RECOVERY,network.point(store),true);
        t.destination=store;
        t.refit=true;
        t.smith=network.availableSmith();
        if(t.smith!=0)t.smithWork=5*Profile.SECOND;
        t.loaded=false;
        t.origin=w.id;
        t.travel(network.map(),new BattleMap.Point((int)w.x,64,(int)w.z),open);
        w.booking=t.id;
        trips.put(t.id,t);
        return "Возница №"+t.id+" выехал за повозкой №"+w.chassis
                +(t.smith!=0?" · кузнец Илья подогнал ось, ремонт займёт 10 с вместо 15 с":"");
    }

    public String recover(BattleMap map,Depot depot,double x,double z) {
        var w=nearby(x,z);
        if (w==null) return "";
        if (w.booking!=0) return wreckAt(x,z);
        if (w.goods.isEmpty()) return "Осталась только повозка. Назначьте возницу через /lb route refit 0";
        if (blocked(map,w))
            return "Для вывоза обломков с пролёта восстановите мост";
        if (!depot.driver(next)) return "Для вывоза нужен свободный возница";
        var trip=new Trip(next++,Route.RECOVERY,map.spawn(true),true);
        trip.loaded=false;
        trip.origin=w.id;
        trip.travel(map,new BattleMap.Point((int)w.x,64,(int)w.z),open);
        w.booking=trip.id;
        trips.put(trip.id,trip);
        return wreckAt(x,z);
    }

    private boolean blocked(BattleMap map,Wreckage w) {
        return !open && Math.abs(w.z-map.point("bridge").z())<=map.riverRadius()
            && Math.abs(w.x-map.point("bridge").x())<=map.bridgeRadius();
    }

    private void spill(Trip trip) {
        if (!trip.loaded || trip.quantity==0 && trip.route!=Route.RECOVERY) {
            if (trip.route==Route.RECOVERY) {
                var existing=debris.get(trip.origin);
                if (existing!=null && existing.booking==trip.id) existing.booking=0;
            }
            return;
        }
        var w=trip.route==Route.RECOVERY ? trip.cargo :
            new Wreckage(trip.id,trip.human,trip.route==Route.SALVAGE ? trip.site : -1);
        if (trip.route!=Route.RECOVERY) w.chassis=trip.id;
        switch(trip.route) {
            case COLLECTION -> w.goods.put(trip.type.product,trip.quantity);
            case SUPPLY -> w.goods.put(Item.ARROWS,trip.quantity);
            case REINFORCEMENTS -> w.goods.putAll(trip.manifest==null?Depot.supplies(players):trip.manifest);
            case SALVAGE -> w.goods.put(trip.crate.item,trip.quantity);
            case CAMP -> w.goods.put(Item.FOOD,trip.quantity);
            case FORGE -> w.goods.put(Item.KIT,trip.quantity);
            case ORDNANCE -> w.goods.put(Item.SHELLS,trip.quantity);
            case NECROPOLIS -> w.goods.put(Item.COAL,trip.quantity);
            case RECOVERY -> { /* Same manifest, now damaged a second time. */ }
        }
        if (w.spill(trip.x,trip.z)) debris.put(w.id,w);
    }

    long collect(BattleMap map, int site, boolean human) {
        return collect(map,site,human,false);
    }

    long collectGun(BattleMap map) {return collect(map,Trophies.YARD,true,true);}

    private long collect(BattleMap map,int site,boolean human,boolean gun) {
        var t = new Trip(next++, Route.SALVAGE, map.spawn(human),human);
        t.site = site;
        t.gun=gun;
        t.loaded = false;
        t.travel(map,gun?Trophies.gunBay(map):map.flags().get(site),open);
        trips.put(t.id,t);
        return t.id;
    }

    boolean gunShipment(long id) {
        return id>0 && hasShipment(id,Trophies.YARD) && trips.get(id).gun;
    }

    void recallGun(BattleMap map,long id,Consumer<String> message) {
        trophies.release(id);
        if(!gunShipment(id))return;
        var t=trips.get(id);
        t.returning=true;
        home(t,map);
        message.accept("Доступ к западному орудию потерян · обоз возвращается без груза");
    }

    boolean hasShipment(long id, int site) {
        var trip = trips.get(id);
        return trip != null && trip.route == Route.SALVAGE && trip.site == site && !trip.returning;
    }

    public int active() { return trips.size()+(network==null?0:network.freight().size()); }
    public long lost(boolean human) { return human ? lost : enemyLost; }
    public long arrivals() { return arrivals; }
    public int strength(int potential) { return Math.min(potential, energy); }
    public int weapons() { return weapons; }
    public boolean bridgeKitsReady() { return receiving && bridgeKits>=8; }
    public void spendBridgeKits() {
        if(!bridgeKitsReady())throw new IllegalStateException("Нет материалов для моста");
        bridgeKits-=8;
    }
    public int shells() { return ordnance; }
    public int available(int potential) { return Math.min(potential,energy + Math.min(provisions,weapons)); }
    public boolean payCrew(int count) {
        if (count < 1 || count > provisions || count > weapons) return false;
        weapons -= count;
        provisions -= count;
        return true;
    }
    public boolean issueShells(int amount) {
        if (amount < 1 || amount > ordnance) return false;
        ordnance -= amount;
        return true;
    }
    public String enemyReport() {
        return "Энергия " + energy + " • провиант " + provisions + " • оружие " + weapons
            + " • снаряды " + ordnance + " • настил " + bridgeKits + " • потеряно обозов " + enemyLost;
    }

    /**
     * Living soldiers need provisions and weapons. Undead require energy, and can fight unarmed.
     * Spend a siege charge only if its carrier actually joins this formation.
     */
    public Army.Squad muster(Army army, int count, double x, double z, boolean scout, boolean siege) {
        if (count < 1 || count > 16 || count > available(count))
            throw new IllegalArgumentException("Недостаточно снабжения для формирования");
        var roles = new ArrayList<String>(count);
        for (int i=0;i<count;i++) {
            boolean living = provisions > 0 && weapons > 0;
            boolean special = siege && weapons > 0;
            String role = switch (i) {
                case 0 -> scout ? "vindicator" : "heavy";
                case 1 -> scout ? "spider" : special && ordnance > 0 ? "sapper" : "infantry";
                case 2 -> scout ? "infantry" : "vindicator";
                case 3, 11 -> "archer";
                case 4 -> "witch";
                case 5, 13 -> "spider";
                case 6 -> special && ordnance >= 2 ? "ravager" : "heavy";
                case 7, 15 -> "pillager";
                case 9 -> special && ordnance > 0 ? "sapper" : "infantry";
                default -> "infantry";
            };
            boolean undead = role.equals("infantry") || role.equals("archer") || role.equals("sapper");
            if (!undead && !living) {
                role = role.equals("pillager") ? "archer" : "infantry";
                undead = true;
            } else if (undead && energy == 0) {
                role = role.equals("archer") ? "pillager" : "vindicator";
                undead = false;
            }
            if (undead) {
                energy--;
                // Reserve the last kits for soldiers whose food has already been counted.
                if (!role.equals("infantry")) {
                    if (weapons > Math.max(0,count-i-1-energy)) weapons--;
                    else role = "infantry";
                }
            } else {
                provisions--;
                weapons--;
            }
            if (role.equals("sapper")) ordnance--;
            if (role.equals("ravager")) ordnance -= 2;
            roles.add(role);
        }
        return army.form(Army.ENEMY,roles,x,z);
    }
    public void mobilize(int soldiers) {
        if (soldiers < 0 || soldiers > energy) throw new IllegalArgumentException("Недостаточно энергии");
        energy -= soldiers;
        weapons = Math.max(0, weapons - soldiers);
    }

    private String label(Trip t) {
        if(!t.gun)return t.label();
        if(t.returning)return t.loaded?"Орудийный ствол · "+t.quantity+" материалов":"Возница без орудия";
        return trophies.gunSeconds()>0?"Разборка орудия · "+trophies.gunSeconds()+" с":"За орудием · западная батарея";
    }

    public List<ru.lastbahmut.transport.PassengerTrip.Vehicle> passengers() {
        var result=new ArrayList<ru.lastbahmut.transport.PassengerTrip.Vehicle>();
        for(var t:trips.values()) if(t.human && !t.aborted && t.leg<t.path.size()) {
            var end=t.path.getLast();
            var next=t.path.get(t.leg);
            float yaw=(float)Math.toDegrees(Math.atan2(t.x-next.x,next.z-t.z));
            if (t.timber!=null) yaw=t.timber.view(t.x,t.z).yaw();
            else if(t.haul.y()!=0)yaw=t.haul.yaw();
            result.add(new ru.lastbahmut.transport.PassengerTrip.Vehicle(t.id,"Обоз №"+t.id,label(t),
                    t.x,t.height(navigation),t.z,end.x,end.z,yaw,t.boxes(),t.timber!=null?TimberRoute.CART.road():t.boxes()>20?.2:.3));
        }
        if(network!=null)network.freight().passengers(result,navigation);
        return result;
    }

    public List<View> view() {
        var views = new ArrayList<View>(trips.size());
        for (Trip t : trips.values()) views.add(new View(t.id,t.human,t.x,t.height(navigation),t.z,t.boxes(),label(t)));
        if (network!=null) network.freight().views(views,navigation);
        return List.copyOf(views);
    }

    /** Dispatch from the map's own rear edge. The original party size fixes the contents. */
    public void reinforcement(BattleMap map, int players) {
        var spawn = map.spawn(true);
        var t = new Trip(next++, Route.REINFORCEMENTS, new BattleMap.Point(spawn.x(),64,3), true);
        t.manifest=network==null?Depot.supplies(players):network.dispatch();
        t.quantity=Logistics.slots(t.manifest);
        home(t,map);
        trips.put(t.id,t);
    }

    public void industrial(BattleMap map, int players, int difficulty, Predicate<String> controlled) {
        for (Route route : List.of(Route.FORGE, Route.NECROPOLIS)) {
            String site = route == Route.FORGE ? "foundry" : "necropolis";
            if (!controlled.test(site)) continue;
            var t = new Trip(next++,route,map.point(site),false);
            t.quantity = Profile.scale(12 + difficulty*4,players);
            t.travel(map,map.spawn(false),open);
            trips.put(t.id,t);
        }
    }

    /** A winter plant transfers its completed units into one physical wagon, never straight into stock. */
    public long dispatchEnemy(BattleMap map,String plant,int amount,boolean evacuating) {
        if(!map.id().equals("long") || amount<1 || amount>48)throw new IllegalArgumentException("Партия цеха");
        Route route=switch(plant) {
            case "siege" -> Route.ORDNANCE;
            case "foundry" -> Route.FORGE;
            case "camp" -> Route.CAMP;
            case "necropolis" -> Route.NECROPOLIS;
            default -> throw new IllegalArgumentException("Нет цеха");
        };
        var trip=new Trip(next++,route,map.point(plant),false);
        trip.quantity=amount;
        trip.evacuating=evacuating;
        trip.travel(map,map.spawn(false),open);
        trips.put(trip.id,trip);
        return trip.id;
    }

    public void support(BattleMap map,int players,int difficulty,Predicate<String> controlled) {
        for (Route route : List.of(Route.CAMP,Route.ORDNANCE)) {
            String site = route == Route.CAMP ? "camp" : map.points().containsKey("siege") ? "siege" : "foundry";
            if (!controlled.test(site)) continue;
            var trip = new Trip(next++,route,map.point(site),false);
            trip.quantity = Math.max(1,Profile.scale((route == Route.CAMP ? 10 : 6) + difficulty*2,players));
            trip.travel(map,map.spawn(false),open);
            trips.put(trip.id,trip);
        }
    }

    public boolean arrowDelivery(long squad) {
        return trips.values().stream().anyMatch(t->t.route==Route.SUPPLY && t.human && !t.returning
                && t.squad==squad && t.quantity>0);
    }
    int arrowCargo(long squad) {
        return trips.values().stream().filter(t->t.route==Route.SUPPLY && t.human && !t.returning
                && t.squad==squad).mapToInt(t->t.quantity).sum();
    }
    boolean arrowBusy(long squad) {
        return trips.values().stream().anyMatch(t->t.squad==squad);
    }
    int arrowEta(long squad) {
        for(var t:trips.values())if(t.squad==squad && !t.returning) {
            int eta=t.haul.eta();
            return eta<0?-1:eta+Math.ceilDiv(t.loading,Profile.SECOND);
        }
        return -1;
    }

    String millOrder(int made,int destination) { return "millcart_"+made+"_"+destination+"_"+lastMillCart; }

    long millCart() {
        var depot=network.depot();
        if(!network.map().id().equals("long") || collecting(Recipe.MILL)
                || !depot.waiting(Recipe.MILL) && !(depot.milling() && depot.millStaffed()))return 0;
        return pickup(network.map(),depot,Recipe.MILL);
    }

    private long pickup(BattleMap map,Depot depot,Recipe type) {
        if(network!=null && (!network.supplied(0) || !network.supplied(depot.recipient(type))))return 0;
        if(!depot.driver(next))return 0;
        var t = new Trip(next++,Route.COLLECTION,map.spawn(true),true);
        t.type = type;
        t.destination=depot.recipient(type);
        t.loaded = false;
        String site = depot.location(type);
        if(site.equals("coal") && !map.points().containsKey(site))site="mine";
        if (type==Recipe.LUMBER && site.equals("sawmill") && map.id().equals("long") && t.destination==0) {
            var store=TimberRoute.store(map);
            t.timber=new TimberRoute(map);
            t.x=store.x();
            t.z=store.z();
            t.timberLeg(TimberRoute.loading(map));
        } else t.travel(map,map.point(site),open);
        trips.put(t.id,t);
        if(type==Recipe.MILL)lastMillCart=t.id;
        return t.id;
    }

    public void dispatch(BattleMap map, Depot depot, Army army, Predicate<String> available) {
        for (Recipe type : depot.production()) {
            if (!depot.waiting(type) || !available.test(depot.location(type))) continue;
            if (collecting(type)) continue;
            if(network!=null && !network.supplied(depot.recipient(type)))continue;
            if (pickup(map,depot,type)==0) break;
        }

        for (var s : army.squads()) {
            int need = 0;
            boolean priority=s.human && network!=null && network.planner().supplyArrows(s.id);
            for (long id : s.members) {
                var f = army.fighter(id);
                if (f.archer() && (priority || f.arrows < 6)) need += 24-f.arrows;
            }
            if(need>0)sendArrows(map,depot,army,s,need);
        }
    }

    boolean sendArrows(BattleMap map,Depot depot,Army army,Army.Squad s,int need) {
        if(arrowBusy(s.id))return false;
        Fighter lead=army.lead(s);
        int origin=0;
        if(s.human) {
            var l=logistics(map,depot);
            origin=l.source(lead.x,lead.z,Item.ARROWS,need,Double.MAX_VALUE,true);
            if(origin<0 || !depot.driver(next))return false;
            if(!l.withdraw(origin,Map.of(Item.ARROWS,need))) {
                depot.releaseDriver(next,true);
                return false;
            }
        } else {
            if(weapons<1)return false;
            weapons--;
        }
        var start=s.human?network.point(origin):map.spawn(false);
        var t=new Trip(next++,Route.SUPPLY,start,s.human);
        t.destination=origin;
        t.squad=s.id;
        t.quantity=need;
        t.loading=20;
        t.travel(map,new BattleMap.Point((int)lead.x,64,(int)lead.z),open);
        trips.put(t.id,t);
        return true;
    }

    public void bridge(BattleMap map, Depot depot, boolean intact, Consumer<String> message) {
        if (intact == open) return;
        open = intact;
        if (network!=null) network.freight().bridge(network,intact,message);
        if (intact) return;
        var bridge = map.point("bridge");
        for (Trip t : List.copyOf(trips.values())) {
            if (Math.abs(t.z-bridge.z()) <= map.riverRadius() && Math.abs(t.x-bridge.x()) <= map.bridgeRadius()) {
                destroy(t.id,depot,message);
                continue;
            }
            var end = t.path.getLast();
            if ((t.z-bridge.z())*(end.z-bridge.z()) < 0) {
                t.travel(map,new BattleMap.Point((int)end.x,64,(int)end.z),false);
                if (t.human) message.accept("Обоз №" + t.id + " направлен к западному броду");
            }
        }
    }

    public void destroy(long id, Depot depot, Consumer<String> message) {
        if (network!=null && network.freight().destroy(id,network,message)) return;
        Trip t = trips.remove(id);
        if (t == null) return;
        if(network!=null)network.cancelUnloading(t.id);
        if (t.timber!=null && navigation!=null) t.timber.forget(navigation.routing(),id);
        if(navigation!=null)navigation.routing().forget(Haul.key(id));
        if(t.route==Route.COLLECTION && t.loaded) {
            depot.intercepted(t.type);
            firstDelivery.finish(t.type,t.id,(int)t.x,(int)t.z,-1,0);
        }
        spill(t);
        if (t.route == Route.SALVAGE) trophies.release(t.id);
        if (t.hasDriver()) depot.releaseDriver(t.id,false);
        if (t.human) { lost++; message.accept("Обоз №" + id + " потерян. Ящиков: " + t.boxes()); }
        else enemyLost++;
    }

    public void tick(long time, BattleMap map, Depot depot, Army army, int players, Predicate<String> available,
                     Consumer<String> message) {
        // A supply cut suspends production. Only an actual change of hands costs the uncollected flour.
        boolean lostMill=front!=null && network!=null && map.id().equals("long")
                && network.sector("mill").owner()==Front.MOB;
        if(lostMill && depot.waiting(Recipe.MILL)) {
            depot.load(Recipe.MILL);
            depot.intercepted(Recipe.MILL);
            message.accept("Мельница потеряна · враг забрал "+Recipe.MILL.quantity+" ед. муки до погрузки");
        }
        if (network!=null) {
            network.clock(time);
            network.freight().tick(time,network,army,online==null?List.of():online,navigation,message);
        }
        if (trips.isEmpty()) return;
        if (network==null) logistics(map,depot);
        for (Trip t : List.copyOf(trips.values())) {
            // Live escorts and attackers fight in the level, remote ones use the same positions.
            if(t.smithWork>0)t.smithWork--;
            if (time % Profile.SECOND == 0) {
                int danger = 0;
                for (Fighter f : army.fighters()) if (!f.local && f.distance2(t.x,t.z) < 100)
                    danger += f.human == t.human ? -1 : 1;
                t.pressure = danger > 0 ? t.pressure + 1 : 0;
                if (t.pressure >= 3) { destroy(t.id, depot,message); continue; }
            }
            if(t.gun && !t.returning && !trophies.gunPickup(front,t.id))recallGun(map,t.id,message);
            if(t.type==Recipe.MILL && !t.returning && map.id().equals("long")
                    && (lostMill || !depot.waiting(t.type) && !depot.millStaffed())) {
                t.returning=true;
                home(t,map);
                message.accept("Обоз №"+t.id+" возвращается без муки · "+(lostMill?"мельница потеряна":"смена снята"));
            }
            if (t.route==Route.RECOVERY && !t.returning) {
                var w=debris.get(t.origin);
                if (t.refit && !network.canRecover(w.x,w.z)) {
                    w.booking=0;
                    t.aborted=t.returning=true;
                    t.loading=0;
                    home(t,map);
                    message.accept("Доступ к повозке потерян. Возница возвращается с комплектом.");
                } else if (blocked(map,w)) continue;
            }
            if (t.route==Route.SUPPLY && t.loading>0) { t.loading--; continue; }
            if (t.leg < t.path.size() && time%3 != 0 && crater != null && crater.test(t.x,t.z)) continue;
            if (!(t.timber==null ? t.move(navigation) : t.moveTimber(navigation))) continue;
            if(t.human && t.returning && !network.supplied(t.destination))continue;
            if (!t.human && !receiving && t.route != Route.SUPPLY && (t.route != Route.SALVAGE || t.returning))
                continue;
            switch (t.route) {
                case RECOVERY -> {
                    if (t.aborted) {
                        if (!credit(t,Map.of(Item.REPAIR,1),available)) continue;
                        break;
                    }
                    if (!t.returning) {
                        if (++t.loading<t.loadingTicks()) continue;
                        var wreck=debris.get(t.origin);
                        if (wreck==null || wreck.booking!=t.id || Math.hypot(t.x-wreck.x,t.z-wreck.z)>2)
                            throw new IllegalStateException("Нет груза на месте погрузки");
                        t.cargo=debris.remove(t.origin);
                        t.cargo.booking=0;
                        t.loaded=true;
                        t.returning=true;
                        home(t,map);
                        continue;
                    }
                    if (!t.cargo.goods.isEmpty() && !credit(t,t.cargo.goods,available)) continue;
                    if (t.refit) {
                        network.freight().park(t.cargo.chassis,t.destination);
                        message.accept("Повозка №"+t.cargo.chassis+" возвращена в строй · склад №"+t.destination
                                +(t.smith!=0?" · кузнец Илья №"+t.smith+" сэкономил 5 с":""));
                    }
                    message.accept("Доставлен груз из обломков №"+t.origin+" • "+t.cargo.label());
                }
                case SALVAGE -> {
                    if (!t.returning) {
                        boolean ready=t.gun?trophies.dismantle(front,t.id):++t.loading>=40;
                        if(!ready)continue;
                        t.crate = trophies.load(front,t.site,t.id,t.human);
                        t.loaded = t.crate != null;
                        t.quantity = t.loaded ? t.crate.quantity : 0;
                        t.returning = true;
                        home(t,map);
                        if(t.gun && t.loaded)message.accept("Западное орудие разобрано · ствол в обозе №"+t.id);
                        if (t.human && !t.loaded) message.accept("Доступ к трофеям потерян, обоз возвращается");
                        continue;
                    }
                    if (t.loaded && t.human) {
                        if (!credit(t,Map.of(t.crate.item,t.quantity),available)) continue;
                        message.accept("Получены трофеи · " + t.crate.label + " × " + t.quantity);
                    } else if (t.loaded) {
                        if (t.crate == Trophies.Crate.FOOD) provisions = Math.min(256,provisions+30);
                        else weapons = Math.min(256, weapons + 5);
                    }
                }
                case REINFORCEMENTS -> {
                    if (!credit(t,t.manifest==null?Depot.supplies(players):t.manifest,available)) continue;
                    depot.recruits(players);
                    message.accept("Тыловая поставка прибыла на склад №"+t.destination);
                }
                case COLLECTION -> {
                    if (!t.returning) {
                        if(t.type==Recipe.MILL && depot.milling() && available.test("mill"))continue;
                        if (available.test(depot.location(t.type)) && depot.waiting(t.type)) {
                            if(map.id().equals("long"))firstDelivery.loaded(depot,t.type,t.id);
                            depot.load(t.type);
                            t.loaded = true;
                            t.quantity = t.type.quantity;
                        }
                        // A captured factory cannot load the former owner's wagon.
                        t.returning = true;
                        home(t,map);
                        continue;
                    } else if (t.loaded) {
                        if(!credit(t,Map.of(t.type.product,t.quantity),available))continue;
                        depot.received(t.type,t.destination);
                        firstDelivery.finish(t.type,t.id,(int)t.x,(int)t.z,t.destination,network.amount(t.destination,t.type.product));
                        message.accept("Доставлено · "+Logistics.name(t.type.product)+" +"+t.quantity+
                            " на склад №"+t.destination+" · свободно "+network.amount(t.destination,t.type.product));
                    }
                }
                case SUPPLY -> {
                    var s = army.squad(t.squad);
                    if (t.returning) {
                        if (t.human && !credit(t,Map.of(Item.ARROWS,t.quantity),available)) continue;
                    } else if (s != null) {
                        Fighter lead = army.lead(s);
                        if (lead.distance2(t.x,t.z) > 144) {
                            t.travel(map,new BattleMap.Point((int)lead.x,64,(int)lead.z),open);
                            continue;
                        }
                        for (long id : s.members) {
                            var f = army.fighter(id);
                            if (!f.archer()) continue;
                            int amount = Math.min(t.quantity,24-f.arrows);
                            f.arrows += amount;
                            t.quantity -= amount;
                        }
                    }
                    if (!t.returning && t.quantity > 0) {
                        t.returning = true;
                        home(t,map);
                        continue;
                    }
                }
                case FORGE -> {
                    weapons = Math.min(256, weapons + t.quantity);
                    if(!t.evacuating)bridgeKits = Math.min(32,bridgeKits+4);
                }
                case NECROPOLIS -> energy = Math.min(256, energy + t.quantity);
                case CAMP -> provisions = Math.min(256,provisions + t.quantity);
                case ORDNANCE -> ordnance = Math.min(256,ordnance + t.quantity);
            }
            if (t.hasDriver()) depot.releaseDriver(t.id,true);
            if (t.human) arrivals++;
            trips.remove(t.id);
        }
    }

    public void validate(BattleMap map, Depot depot, boolean intact) {
        if(lastMillCart<0 || lastMillCart>=next)throw new IllegalArgumentException("Неверный номер рейса за мукой");
        for(Recipe type:Recipe.values()) {
            String site=depot.location(type);
            if(!site.equals(type.site) && !Logistics.produces(map,site,type))
                throw new IllegalArgumentException("Адрес производства не соответствует карте");
        }
        int count = 0;
        if (network!=null) {
            logistics(map,depot).validate();
            count=network.freight().crew();
        }
        var shipped = new java.util.HashSet<Integer>();
        var loads = new java.util.EnumMap<Recipe,Integer>(Recipe.class);
        var pickups = java.util.EnumSet.noneOf(Recipe.class);
        var origins = new java.util.HashSet<Long>();
        var chassis = new java.util.HashSet<Long>();
        if (network!=null) network.freight().checkChassis(network,chassis);
        for (var w : debris.values()) {
            w.validate(map,next,origins,shipped,trophies);
            if (w.chassis>0 && !chassis.add(w.chassis)) throw new IllegalArgumentException("Повторный остов");
            var booking=trips.get(w.booking);
            if (debris.get(w.id)!=w || trips.containsKey(w.id) || w.booking!=0 &&
                    (booking==null || booking.route!=Route.RECOVERY || booking.origin!=w.id || booking.loaded || booking.aborted))
                throw new IllegalArgumentException("Повреждена бронь обломков");
        }
        if (front != null) trophies.validate(front,this);
        if (next < 1 || lost < 0 || enemyLost < 0 || arrivals < 0 || open != intact
            || energy < 0 || energy > 256 || weapons < 0 || weapons > 256 || bridgeKits<0 || bridgeKits>32
            || provisions < 0 || provisions > 256 || ordnance < 0 || ordnance > 256)
            throw new IllegalArgumentException("Неверное снабжение");
        for (Trip t : trips.values()) {
            t.haul.validate();
            if(t.smithWork<0 || t.smithWork>5*Profile.SECOND || t.smithWork>0 && t.smith==0)
                throw new IllegalArgumentException("Повреждена занятость кузнеца");
            if(t.evacuating && (t.human || !map.id().equals("long") || t.quantity<1 || t.quantity>48
                    || t.route!=Route.ORDNANCE && t.route!=Route.FORGE && t.route!=Route.CAMP && t.route!=Route.NECROPOLIS))
                throw new IllegalArgumentException("Повреждён рейс отхода");
            if (t.route==Route.REINFORCEMENTS && t.manifest==null) {
                // Earlier saves counted only the original five cargo lines.
                t.manifest=new java.util.EnumMap<>(Depot.supplies(players));
                t.manifest.remove(Item.BANDAGE);
                t.manifest.remove(Item.SHELLS);
            }
            if (t.destination<0 || t.destination!=0 && (network==null || !network.ids().contains(t.destination))
                    || t.manifest!=null && (t.route!=Route.REINFORCEMENTS || t.manifest.isEmpty()
                    || Logistics.slots(t.manifest)!=t.quantity || t.manifest.values().stream().anyMatch(n->n<=0)))
                throw new IllegalArgumentException("Повреждён адрес или состав обоза");
            if (t.route==Route.RECOVERY) {
                var w=debris.get(t.origin);
                int duration=t.loadingTicks();
                if(t.smith!=0 && (!t.refit || network==null || !network.dischargedSmith(t.smith)))
                    throw new IllegalArgumentException("Неверный кузнец на ремонте повозки");
                if (!t.human || t.origin<=0 || t.origin>=t.id || t.returning!=(t.loaded || t.aborted) || t.loaded!=(t.cargo!=null)
                        || t.loading<0 || t.loading>duration || t.loaded!=(t.loading==duration) || t.quantity!=0
                        || t.aborted && (!t.refit || t.loaded || t.loading!=0)
                        || (t.loaded && (t.cargo.id!=t.origin || t.cargo.booking!=0 || trips.containsKey(t.origin)))
                        || (!t.loaded && !t.aborted && (w==null || w.booking!=t.id || t.refit && w.chassis==0
                            || Math.hypot(t.path.getLast().x-w.x,t.path.getLast().z-w.z)>2)))
                    throw new IllegalArgumentException("Повреждён рейс за обломками");
                if (t.loaded) {
                    t.cargo.validate(map,next,origins,shipped,trophies);
                    if (t.refit && t.cargo.chassis==0 || t.cargo.chassis>0 && !chassis.add(t.cargo.chassis))
                        throw new IllegalArgumentException("Подмена повозки");
                }
            } else if (t.origin!=0 || t.cargo!=null || t.refit || t.aborted || t.smith!=0)
                throw new IllegalArgumentException("Неожиданный груз обломков");
            if (t.id <= 0 || t.id >= next || trips.get(t.id) != t || t.route == null || t.leg < 0
                || t.leg > t.path.size() || t.path.isEmpty() || t.path.size() > 6 || t.boxes() > 40
                || t.quantity < 0 || t.quantity > 256 || t.pressure < 0 || t.pressure > 2
                || (t.route == Route.COLLECTION) != (t.type != null)
                || (t.route == Route.COLLECTION && (!t.human || t.quantity != (t.loaded ? t.type.quantity : 0)))
                || (t.route == Route.SUPPLY) != (t.squad > 0)
                || (t.route == Route.SALVAGE && (t.site < 0 || t.site >= map.flags().size()
                    || t.loading < 0 || t.loading > 40 || t.loaded != (t.crate != null)
                    || (t.loaded && (!t.returning || t.quantity != t.crate.quantity || !shipped.add(t.site)
                        || !trophies.shipped(t.site,t.crate)))))
                || (t.route == Route.REINFORCEMENTS && !t.human)
                || ((t.route == Route.FORGE || t.route == Route.NECROPOLIS || t.route == Route.CAMP || t.route == Route.ORDNANCE) && t.human)
                || !(t.x >= 0 && t.x < map.width() && t.z >= 0 && t.z < map.length()))
                throw new IllegalArgumentException("Повреждён рейс " + t.id);
            for (Corner c : t.path)
                if (!(c.x >= 0 && c.x < map.width() && c.z >= 0 && c.z < map.length()))
                    throw new IllegalArgumentException("Повреждён маршрут " + t.id);
            if(t.timber!=null) {
                t.timber.validate();
                var goal=t.returning?TimberRoute.store(map):TimberRoute.loading(map);
                var view=t.timber.view(t.x,t.z);
                if (t.type!=Recipe.LUMBER || !map.id().equals("long") || t.returning && t.destination!=0
                        || !t.path.equals(List.of(new Corner(goal.x(),goal.z())))
                        || (t.leg==1)!=(view.status()==Routing.Status.ARRIVED)
                        || t.leg==1 && !goal.equals(view.position()))
                    throw new IllegalArgumentException("Повреждён маршрут лесопилки");
            }
            if(t.route==Route.COLLECTION) {
                if(t.type==Recipe.MILL && t.id>lastMillCart)
                    throw new IllegalArgumentException("Потерян номер рейса за мукой");
                boolean pendingMill=t.type==Recipe.MILL && map.id().equals("long") && depot.milling() && t.id==lastMillCart;
                if(t.loaded && t.returning)loads.merge(t.type,1,Integer::sum);
                else if(!t.returning && (t.loaded || !depot.waiting(t.type) && !pendingMill || !pickups.add(t.type)))
                    throw new IllegalArgumentException("Лишний рейс за партией "+t.type);
            }
            if(t.gun) {
                if(!map.id().equals("long") || t.route!=Route.SALVAGE || !t.human || t.site!=Trophies.YARD
                        || t.loading!=0 || t.loaded && trophies.gun()!=Trophies.Gun.HAULED)
                    throw new IllegalArgumentException("Повреждён рейс за орудием");
                if(!t.returning) {
                    var bay=Trophies.gunBay(map);
                    var end=t.path.getLast();
                    boolean reached=t.leg==t.path.size();
                    if(!trophies.gunPickup(front,t.id) || end.x!=bay.x() || end.z!=bay.z()
                            || trophies.gunSeconds()>0 && !reached || reached && (t.x!=bay.x() || t.z!=bay.z()))
                        throw new IllegalArgumentException("Неверная погрузка западного орудия");
                }
            } else if(t.route==Route.SALVAGE && t.site==Trophies.YARD && t.loaded && trophies.gunRemoved())
                throw new IllegalArgumentException("Повторная выдача ящика осадного двора");
            if (t.hasDriver()) count++;
        }
        firstDelivery.validate(depot,map,next,(type,id)->{
            var t=trips.get(id);
            return t!=null && t.type==type && t.loaded && t.returning;
        });
        for(var type:Recipe.values())depot.verifyLoads(type,loads.getOrDefault(type,0));
        if (count + depot.availableDrivers() != depot.drivers()) throw new IllegalArgumentException("Не сходится число возниц");
        var crews=new java.util.HashMap<Long,Integer>();
        depot.driverTrips().values().forEach(id->{if(id>0)crews.merge(id,1,Integer::sum);});
        for(var entry:crews.entrySet()) {
            long id=entry.getKey();
            var trip=trips.get(id);
            int expected=trip!=null && trip.hasDriver()?1:network==null?0:network.freight().crew(id);
            if(entry.getValue()!=expected)throw new IllegalArgumentException("Экипаж не соответствует рейсу "+id);
        }
    }
}
