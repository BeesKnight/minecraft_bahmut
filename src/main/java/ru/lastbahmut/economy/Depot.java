package ru.lastbahmut.economy;

import java.util.EnumMap;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Predicate;
import ru.lastbahmut.campaign.Profile;
import ru.lastbahmut.military.Army;

/** The rear ledger. All assignments (including production shifts) draw from one pool. */
public final class Depot {
    public enum Item { FOOD, GRAIN, FLOUR, TIMBER, STONE, COAL, ORE, IRON, MATERIAL, KIT, ARROWS, REINFORCED,
        CLOTH, BANDAGE, ARMOUR, REPAIR, SHELLS, CHARGE }
    public enum Recipe {
        FARM(6, "farm", Item.GRAIN, 100),
        MILL(3, "mill", Item.FLOUR, 80, Item.GRAIN, 80),
        BAKERY(3, "bakery", Item.FOOD, 80, Item.FLOUR, 80, Item.COAL, 8),
        LUMBER(4, "sawmill", Item.TIMBER, 80),
        QUARRY(6, "quarry", Item.STONE, 120),
        COAL(6, "coal", Item.COAL, 80),
        IRON(8, "mine", Item.ORE, 60),
        SMELTER(4, "workshop", Item.IRON, 40, Item.ORE, 40, Item.COAL, 10),
        WORKSHOP(4, "workshop", Item.MATERIAL, 40, Item.TIMBER, 40, Item.STONE, 20),
        SMITH(4, "workshop", Item.KIT, 8, Item.IRON, 16, Item.TIMBER, 8),
        ARROWS(4, "workshop", Item.ARROWS, 128, Item.TIMBER, 16, Item.IRON, 4),
        REINFORCED(4, "workshop", Item.REINFORCED, 10, Item.MATERIAL, 20, Item.IRON, 10),
        CLOTH(3, "farm", Item.CLOTH, 32, Item.GRAIN, 16),
        BANDAGE(2, "workshop", Item.BANDAGE, 32, Item.CLOTH, 16),
        ARMOUR(4, "workshop", Item.ARMOUR, 4, Item.IRON, 20, Item.CLOTH, 8),
        REPAIR(3, "workshop", Item.REPAIR, 8, Item.TIMBER, 16, Item.IRON, 8),
        CHARGE(3, "workshop", Item.CHARGE, 12, Item.COAL, 12, Item.IRON, 4),
        SHELLS(4, "workshop", Item.SHELLS, 12, Item.CHARGE, 12, Item.IRON, 12);

        public final int team, quantity;
        public final String site;
        public final Item product;
        private final Map<Item,Integer> inputs = new EnumMap<>(Item.class);
        public Map<Item,Integer> inputs() { return Map.copyOf(inputs); }

        Recipe(int team, String site, Item product, int quantity, Object... costs) {
            this.team = team;
            this.site = site;
            this.product = product;
            this.quantity = quantity;
            for (int i = 0; i < costs.length; i += 2) inputs.put((Item)costs[i], (int)costs[i+1]);
        }
        private int deposit() {
            return switch (this) {
                case QUARRY -> 6000;
                case COAL -> 4000;
                case IRON -> 3000;
                default -> Integer.MAX_VALUE;
            };
        }
    }

    private static final int CYCLE = 600;
    static final int CAPACITY = 128000;
    private static final class Job {
        String location;
        int team, work, remaining, waiting, recipient, limit, completed, priority=3;
        // Never reset this ledger on reassignment. A batch in transit is not a delivery.
        int made, rear, elsewhere, lost, lastStock;
        boolean reserved;
        Job(Recipe type) { remaining = type.deposit(); }
    }

    private int reserve, rationSeconds, drivers, lostDrivers, builders;
    private int availableDrivers, storekeepers, openingBuilders;
    private final Map<Long,Long> driverTrips=new java.util.LinkedHashMap<>();
    private final java.util.Set<Long> permanentDrivers=new java.util.LinkedHashSet<>();
    private transient Army staff;
    private transient java.util.function.IntSupplier busyStorekeepers;
    private boolean openingPaid;
    private int protectedPeople, protectedBandages, protectedMaterials;
    private boolean winterStarted, winterActive;
    private long consumed, delivered;
    private final Map<Item,Integer> items = new EnumMap<>(Item.class);
    // Demobilisation and refunds cannot fail. Keep overflow at the unloading bay until a slot opens.
    private Map<Item,Integer> returns = new EnumMap<>(Item.class);
    private final Map<Recipe,Job> jobs = new EnumMap<>(Recipe.class);
    transient Logistics network;

    public Depot(Profile profile, int players, int difficulty) {
        reserve = profile.men(players);
        for (Item item : Item.values()) items.put(item, 0);
        for (Recipe type : Recipe.values()) jobs.put(type, new Job(type));
        items.put(Item.FOOD, profile.material(profile.men * 4, players, difficulty));
        items.put(Item.MATERIAL, Math.max(50,profile.material(profile.men * 2, players, difficulty)));
        items.put(Item.REINFORCED, Math.max(14,profile.material(profile.men/3, players, difficulty)));
        items.put(Item.KIT, profile.material(profile.men, players, difficulty));
        items.put(Item.ARROWS, profile.material(profile.men * 8, players, difficulty));
        items.put(Item.TIMBER, profile.material(128, players, difficulty));
        items.put(Item.STONE, profile.material(80, players, difficulty));
        items.put(Item.COAL, profile.material(32, players, difficulty));
        items.put(Item.IRON, profile.material(32, players, difficulty));
        items.put(Item.BANDAGE,profile.material(16,players,difficulty));
        items.put(Item.REPAIR,Math.max(1,profile.material(6,players,difficulty)));
        items.put(Item.SHELLS,profile.material(12,players,difficulty));
    }

    public int reserve() { return reserve; }
    /** The emergency reserve remains available for casualties, even when automatic orders compete. */
    public int hireable() { return Math.max(0,reserve-protectedPeople); }
    public int storekeepers() { return storekeepers; }
    public void busyStorekeepers(java.util.function.IntSupplier source) {
        busyStorekeepers=java.util.Objects.requireNonNull(source);
    }
    int freeStorekeepers() {
        return busyStorekeepers==null?storekeepers:Math.max(0,storekeepers-busyStorekeepers.getAsInt());
    }
    public int availableWorkers() { return hireable()+freeStorekeepers(); }
    public int availableDrivers() { return availableDrivers; }
    public int readyDrivers() { return availableDrivers+hireable(); }
    public int protectedStock(Item item) {
        return switch(item) {
            case BANDAGE -> protectedBandages;
            case MATERIAL -> protectedMaterials;
            default -> 0;
        };
    }

    /** Assign only shifts the rear workshop can actually start. Other workers receive stores. */
    public Map<Recipe,Integer> openingShifts(int workers) {
        if(workers<0 || workers>16)throw new IllegalArgumentException("Число рабочих");
        var costs=new EnumMap<Item,Integer>(Item.class);
        for(var item:Item.values())costs.put(item,get(item));
        var result=new EnumMap<Recipe,Integer>(Recipe.class);
        for(var recipe:List.of(Recipe.WORKSHOP,Recipe.SMITH,Recipe.ARROWS,Recipe.REPAIR)) {
            if(workers==0)break;
            if(recipe.inputs.entrySet().stream().anyMatch(e->costs.get(e.getKey())<e.getValue()))continue;
            int count=Math.min(workers,recipe.team);
            result.put(recipe,count);
            workers-=count;
            recipe.inputs.forEach((item,amount)->costs.merge(item,-amount,Integer::sum));
        }
        return Map.copyOf(result);
    }

    public boolean canOpen(int builders,int drivers,int workers,int people,int bandages,int materials) {
        return !openingPaid && builders>=0 && drivers>=0 && workers>=0 && workers<=16
                && people>=0 && bandages>=0 && materials>=0
                && (long)builders+drivers+workers+people<=reserve
                && jobs.values().stream().allMatch(j->j.team==0 && !j.reserved && j.waiting==0);
    }

    public boolean opening(int builders,int drivers,int workers,int people,int bandages,int materials) {
        if(!canOpen(builders,drivers,workers,people,bandages,materials))return false;
        var shifts=openingShifts(workers);
        reserve-=builders+drivers+workers;
        this.builders+=builders;
        openingBuilders=builders;
        this.drivers+=drivers;
        availableDrivers=drivers;
        storekeepers=workers;
        shifts.forEach((recipe,count)->{
            var job=jobs.get(recipe);
            job.team=count;
            job.limit=1;
            storekeepers-=count;
        });
        protectedPeople=people;
        protectedBandages=Math.min(bandages,get(Item.BANDAGE));
        protectedMaterials=Math.min(materials,get(Item.MATERIAL));
        openingPaid=true;
        return true;
    }
    void winterStart() {
        if(winterStarted)return;
        winterStarted=winterActive=true;
        if(!openingPaid)items.merge(Item.STONE,Recipe.WORKSHOP.inputs.get(Item.STONE),Math::max);
    }
    void winterEnd() { winterActive=false; }
    private int rate(Recipe type,Job job) {
        if(!winterActive || job.made>0)return 1;
        return switch(type) {
            case LUMBER, QUARRY, FARM, WORKSHOP -> 5;
            default -> 1;
        };
    }
    public int builders() { return builders; }
    public int openingBuilders() { return openingBuilders; }
    public int constructionWorkers() { return builders-openingBuilders; }
    public boolean hire(int count) {
        if (count>hireable() || !enlist(count,false)) return false;
        builders += count;
        return true;
    }
    public void releaseBuilders(int count) {
        if (count < 0 || count > constructionWorkers()) throw new IllegalArgumentException("Число строителей");
        if (count == 0) return;
        releaseStaff(count);
        builders -= count;
    }
    /** Validate both balances before touching either. A failed work order never consumes a partial cost. */
    public boolean fund(int basic, int reinforced) {
        if (basic < 0 || reinforced < 0 || basic > get(Item.MATERIAL) || reinforced > get(Item.REINFORCED)) return false;
        items.merge(Item.MATERIAL,-basic,Integer::sum);
        items.merge(Item.REINFORCED,-reinforced,Integer::sum);
        return true;
    }
    public boolean fundRepair(int material,int timber) {
        if(material<0 || timber<0 || material>get(Item.MATERIAL)-protectedMaterials || timber>get(Item.TIMBER))return false;
        items.merge(Item.MATERIAL,-material,Integer::sum);
        items.merge(Item.TIMBER,-timber,Integer::sum);
        return true;
    }
    public void refund(int basic, int reinforced) {
        if (basic < 0 || reinforced < 0 || basic > CAPACITY || reinforced > CAPACITY)
            throw new IllegalArgumentException("Возврат материалов");
        give(Item.MATERIAL,basic);
        give(Item.REINFORCED,reinforced);
    }
    public void upgrade() {
        items.putIfAbsent(Item.REINFORCED,0);
        jobs.putIfAbsent(Recipe.REINFORCED,new Job(Recipe.REINFORCED));
        upgradeShifts();
    }
    private void upgradeShifts() {
        if (returns==null) returns=new EnumMap<>(Item.class);
        for (var type : Recipe.values()) {
            if (type.ordinal() > Recipe.REINFORCED.ordinal()) {
                items.putIfAbsent(type.product,0);
                jobs.computeIfAbsent(type,Job::new);
            }
            if (jobs.get(type).priority==0) jobs.get(type).priority=3;
        }
    }
    public int drivers() { return drivers; }
    public int lostDrivers() { return lostDrivers; }
    public void staff(Army staff) { this.staff=java.util.Objects.requireNonNull(staff); }
    int arrowNeed(long squad) {
        var unit=staff.squad(squad);
        if(unit==null || !unit.human)return 0;
        int missing=0;
        for(long id:unit.members) {
            var fighter=staff.fighter(id);
            if(fighter.archer())missing+=24-fighter.arrows;
        }
        return missing;
    }
    int arrowSource(long squad,int need) {
        var unit=staff.squad(squad);
        if(unit==null || !unit.human || need<=0)return -1;
        var lead=staff.lead(unit);
        int source=network.source(lead.x,lead.z,Item.ARROWS,need,Double.MAX_VALUE,true);
        return source>=0?source:network.source(lead.x,lead.z,Item.ARROWS,1,Double.MAX_VALUE,true);
    }
    boolean sendArrows(long squad,int count) {
        var unit=staff.squad(squad);
        return unit!=null && unit.human && count>0 && count<=arrowNeed(squad)
                && network.traffic().sendArrows(network.map(),this,staff,unit,count);
    }
    public Map<Long,Long> driverTrips() { return Map.copyOf(driverTrips); }
    public long driverId(long trip) {
        if(trip<=0)return 0;
        return driverTrips.entrySet().stream().filter(e->e.getValue()==trip)
                .mapToLong(Map.Entry::getKey).findFirst().orElse(0);
    }
    public void bindDrivers(List<Long> ids) {
        if(!openingPaid || !driverTrips.isEmpty() || ids.size()!=availableDrivers
                || ids.stream().distinct().count()!=ids.size()
                || ids.stream().anyMatch(id->id<=0 || staff!=null && !staff.staff(id,"driver")))
            throw new IllegalArgumentException("Неверный состав возниц");
        permanentDrivers.addAll(ids);
        ids.forEach(id->driverTrips.put(id,0L));
    }

    boolean driver(long trip) {
        if(trip<=0)throw new IllegalArgumentException("Номер рейса");
        if(availableDrivers>0) {
            driverTrips.entrySet().stream().filter(e->e.getValue()==0).findFirst().ifPresent(e->e.setValue(trip));
            availableDrivers--;
            return true;
        }
        if (hireable()==0 || !enlist(1, false)) return false;
        if(staff!=null)driverTrips.put(staff.issueStaff("driver"),trip);
        drivers++;
        return true;
    }
    void releaseDriver(long trip,boolean alive) {
        if (drivers == availableDrivers) throw new IllegalStateException("Нет возницы");
        var id=driverTrips.entrySet().stream().filter(e->e.getValue()==trip).map(Map.Entry::getKey).findFirst();
        if(id.isPresent()) {
            long person=id.get();
            if(alive && permanentDrivers.contains(person)) {
                driverTrips.put(person,0L);
                availableDrivers++;
                return;
            }
            permanentDrivers.remove(person);
            driverTrips.remove(person);
            if(staff!=null) {
                if(alive)staff.releaseStaff(person);
                else staff.staffLost(person);
            }
        } else if(staff!=null)throw new IllegalStateException("Нет возницы на рейсе "+trip);
        drivers--;
        if (alive) reserve++; else lostDrivers++;
    }
    Map<Item,Integer> stock() { return items; }
    public int get(Item item) { return network==null ? items.get(item) : network.rear(item); }
    public long consumed() { return consumed; }
    public long delivered() { return delivered; }
    public int workers() {
        int sum = storekeepers;
        for (Job job : jobs.values()) sum += job.team;
        return sum;
    }
    public boolean spend(Item type, int amount) {
        if (amount < 1 || get(type) < amount) return false;
        items.merge(type,-amount,Integer::sum);
        return true;
    }
    public void returnArrows(int quantity) {
        if (quantity < 0) throw new IllegalArgumentException("Число стрел");
        give(Item.ARROWS, quantity);
    }
    private void give(Item type, int amount) {
        if (amount==0) return;
        if (network==null) items.merge(type,amount,Math::addExact);
        else if (!network.deposit(0,Map.of(type,amount))) returns.merge(type,amount,Math::addExact);
    }
    public void returnKit() { give(Item.KIT,1); }
    int returning(Item item) { return returns.getOrDefault(item,0); }

    public boolean enlist(int count, boolean equip) {
        if (count < 1 || count > reserve || (equip && !spend(Item.KIT, count))) return false;
        reserve -= count;
        return true;
    }
    /** Orderlies and drivers do not take weapon kits from the armory. */
    public void releaseStaff(int count) {
        if (count < 1) throw new IllegalArgumentException("Число работников");
        reserve = Math.addExact(reserve, count);
    }
    public void release(int count, int arrows) {
        if (count < 1 || arrows < 0) throw new IllegalArgumentException("Численность отряда");
        reserve = Math.addExact(reserve, count);
        give(Item.KIT, count);
        give(Item.ARROWS, arrows);
    }

    public String assign(String recipe, int number) {
        Recipe type;
        try { type = Recipe.valueOf(recipe.toUpperCase(Locale.ROOT)); }
        catch (IllegalArgumentException ex) { return "Неизвестный вид производства"; }
        Job job = jobs.get(type);
        if (number < 0 || number > type.team) return "Мест на предприятии: " + type.team;
        int change=number-job.team;
        if (change > availableWorkers()) return "Не хватает людей в резерве";
        int moved=Math.min(Math.max(0,change),freeStorekeepers());
        storekeepers-=moved;
        reserve-=change-moved;
        job.team = number;
        if (number>0 && job.limit>0 && job.completed>=job.limit) job.completed=0;
        return recipe + " • рабочих " + number + "/" + type.team + ", резерв " + reserve;
    }

    public record Shift(Recipe recipe,int workers,int recipient,int limit,int completed,int priority,
                        int progress,int waiting,String status,Progress detail,String site) {}

    /** Cumulative batches and the oldest active outbound/return trip, even after workers stand down. */
    public record Progress(int made,int rear,int lost,int lastStock,int waiting,int workers,int destination,
                           int seconds,int left,boolean reserved,long trip,boolean loaded,int x,int z,int eta) {}

    Progress progress(Recipe type) {
        var job=jobs.get(type);
        var cart=network==null?null:network.traffic().collection(type);
        int rate=rate(type,job);
        int left=job.team==0?0:Math.ceilDiv(CYCLE*type.team-job.work,job.team*rate);
        return new Progress(job.made,job.rear,job.lost,job.lastStock,job.waiting,job.team,
                cart==null?job.recipient:cart.destination(),CYCLE/rate,left,job.reserved,
                cart==null?0:cart.id(),cart!=null && cart.loaded(),cart==null?0:cart.x(),cart==null?0:cart.z(),
                cart==null?0:cart.eta());
    }

    void received(Recipe type,int destination) {
        Job job=jobs.get(type);
        if(destination!=0) { job.elsewhere++;return; }
        job.rear++;
        job.lastStock=get(type.product);
    }
    void verifyLoads(Recipe type,int loaded) {
        Job job=jobs.get(type);
        if((long)job.rear+job.elsewhere+job.lost+loaded+(job.waiting>0?1:0)!=job.made)
            throw new IllegalArgumentException("Не сходятся партии "+type);
    }
    void intercepted(Recipe type) { jobs.get(type).lost++; }
    boolean canProduce(Recipe type) { return jobs.get(type).remaining>=type.quantity; }

    public boolean unused(Recipe recipe) {
        var job=jobs.get(recipe);
        return job.team==0 && job.made==0 && job.waiting==0 && !job.reserved && job.work==0;
    }

    public List<Shift> shiftsView(Predicate<String> available) {
        var result=new ArrayList<Shift>();
        for (var type : Recipe.values()) {
            Job job=jobs.get(type);
            result.add(new Shift(type,job.team,job.recipient,job.limit,job.completed,job.priority,
                job.work*100/(type.team*CYCLE),job.waiting,status(type,job,available),progress(type),
                network==null?location(type):network.location(type)));
        }
        return result;
    }

    int recipient(Recipe type) { return jobs.get(type).recipient; }
    void redirect(int source,int target) {
        for(var job:jobs.values())if(job.recipient==source)job.recipient=target;
    }
    String location(Recipe type) {
        var selected=jobs.get(type).location;
        return selected==null?type.site:selected;
    }

    boolean relocate(Recipe type,String site,int workers,int target,int batches,int priority) {
        var job=jobs.get(type);
        if(!site.equals(location(type)) && (job.waiting!=0 || job.reserved))return false;
        if(!order(type,workers,target,batches,priority))return false;
        job.location=site.equals(type.site)?null:site;
        return true;
    }

    int earmarked(int destination,Item item) {
        for (var entry:jobs.entrySet()) if (entry.getKey().product==item) {
            var job=entry.getValue();
            if(job.recipient!=destination)return 0;
            if(job.reserved)return entry.getKey().quantity;
            // The first outbound cart already reserves the waiting batch via Convoys.incoming.
            return job.waiting>0 && (network==null || !network.traffic().collecting(entry.getKey()))?job.waiting:0;
        }
        return 0;
    }

    int scheduled(Recipe type) {
        var job=jobs.get(type);
        if(job.recipient!=0)return 0;
        if(job.team==0)return job.reserved?type.quantity:0;
        return type.quantity*(job.limit==0?1:Math.max(0,job.limit-job.completed));
    }

    /** A planner approval books the first batch immediately, before the next order can use its inputs. */
    boolean schedule(Recipe type,int batches,int priority) {
        var job=jobs.get(type);
        if(job.team!=0 || job.waiting!=0 || job.reserved || !canProduce(type)
                || !network.room(0,type.product,type.quantity,false) || !affordable(type))return false;
        if(!order(type,type.team,0,batches,priority))return false;
        pay(type,job);
        return true;
    }

    private boolean affordable(Recipe type) {
        return type.inputs.entrySet().stream().allMatch(e->get(e.getKey())-protectedStock(e.getKey())>=e.getValue());
    }

    private void pay(Recipe type,Job job) {
        type.inputs.forEach(this::spend);
        job.reserved=true;
    }

    boolean order(Recipe type,int workers,int recipient,int limit,int priority) {
        Job job=jobs.get(type);
        if (workers<0 || workers>type.team || workers-job.team>availableWorkers() || limit<0 || limit>999
                || priority<1 || priority>5 || (job.waiting!=0 || job.reserved) && recipient!=job.recipient) return false;
        assign(type.name(),workers);
        job.recipient=recipient;
        job.limit=limit;
        job.priority=priority;
        job.completed=0;
        return true;
    }

    List<Recipe> production() {
        return jobs.keySet().stream().sorted(Comparator.comparingInt((Recipe t)->jobs.get(t).priority)
            .thenComparingInt(Enum::ordinal)).toList();
    }

    private boolean room(Recipe type,Job job) {
        return network==null ? get(type.product)+type.quantity<=10000
            : network.room(job.recipient,type.product,type.quantity,job.reserved);
    }
    String status(Recipe type,Predicate<String> available) { return status(type,jobs.get(type),available); }
    private String status(Recipe type,Job job,Predicate<String> available) {
        if(job.waiting>0) {
            if(!available.test(location(type)))return "нет доступа для вывоза";
            if(network!=null && network.traffic().collecting(type))return "обоз едет за грузом";
            return readyDrivers()==0?"нужен возница из резерва":"ожидает вывоза";
        }
        if (job.limit>0 && job.completed>=job.limit) return "заказ выполнен";
        if (job.remaining<type.quantity) return "истощено";
        if (job.team==0) return "нет рабочих";
        if (!available.test(location(type))) return "нет снабжения";
        if(network!=null && !network.open(job.recipient))return "склад №"+job.recipient+" закрыт";
        if(network!=null && !network.supplied(job.recipient))return "склад №"+job.recipient+" отрезан";
        if (!room(type,job)) return "склад №"+job.recipient+" заполнен";
        if (!job.reserved) for (var material : type.inputs.entrySet())
            if (get(material.getKey())-protectedStock(material.getKey())<material.getValue())
                return "не хватает · "+Logistics.name(material.getKey())+
                        " × "+(material.getValue()+protectedStock(material.getKey())-get(material.getKey()));
        return "в работе · "+job.work*100/(type.team*CYCLE)+"%";
    }

    /** Called once per simulated second. The caller decides which front sectors have a supply line. */
    public void second(int soldiers, Predicate<String> available) {
        second(soldiers, available, false);
    }

    public void second(int soldiers, Predicate<String> available, boolean needsHaul) {
        if (network!=null && network.open(0) && !returns.isEmpty()) {
            for (var entry:returns.entrySet()) {
                int n=Math.min(entry.getValue(),Logistics.units(entry.getKey()));
                if (network.deposit(0,Map.of(entry.getKey(),n))) entry.setValue(entry.getValue()-n);
            }
            returns.values().removeIf(n->n==0);
        }
        rationSeconds += soldiers + workers() + drivers + builders;
        int due = Math.min(get(Item.FOOD), rationSeconds / 900);
        if (due > 0) {
            spend(Item.FOOD, due);
            consumed += due;
        }
        rationSeconds %= 900;
        for (Recipe type : production()) {
            Job job = jobs.get(type);
            if (job.team == 0 || job.remaining < type.quantity || !available.test(location(type))) continue;
            if (job.waiting > 0 || job.limit>0 && job.completed>=job.limit || !room(type,job)) continue;
            if (!job.reserved) {
                if (!affordable(type)) continue;
                pay(type,job);
            }
            job.work += job.team*rate(type,job);
            if (job.work >= CYCLE * type.team) {
                if (job.recipient!=0 || needsHaul && !location(type).equals("workshop") && !location(type).equals("bakery"))
                    job.waiting = type.quantity;
                else {
                    give(type.product, type.quantity);
                    received(type,0);
                }
                job.made++;
                job.completed++;
                if (job.completed==job.limit) {
                    reserve+=job.team;
                    job.team=0;
                }
                job.remaining -= type.quantity;
                job.work -= CYCLE * type.team;
                job.reserved = false;
            }
        }
    }

    public boolean waiting(Recipe type) { return jobs.get(type).waiting != 0; }
    boolean milling() { return jobs.get(Recipe.MILL).reserved; }
    boolean millStaffed() { return jobs.get(Recipe.MILL).team>0; }
    public void load(Recipe type) {
        if (!waiting(type)) throw new IllegalStateException("Партия уже погружена");
        jobs.get(type).waiting = 0;
    }
    public boolean unload(Recipe type) {
        if (network!=null) return network.deliver(0,Map.of(type.product,type.quantity));
        if (get(type.product) + type.quantity > CAPACITY) return false;
        give(type.product, type.quantity);
        return true;
    }

    boolean store(Trophies.Crate crate) {
        if (get(crate.item) + crate.quantity > CAPACITY) return false;
        give(crate.item, crate.quantity);
        return true;
    }

    static Map<Item,Integer> supplies(int players) {
        return Map.of(Item.FOOD,Profile.scale(100,players), Item.ARROWS,Profile.scale(256,players),
            Item.TIMBER,Profile.scale(128,players), Item.IRON,Profile.scale(32,players),
            Item.MATERIAL,Profile.scale(20,players), Item.BANDAGE,Profile.scale(16,players),
            Item.SHELLS,Profile.scale(6,players));
    }

    boolean recover(Wreckage cargo) {
        for (var line : cargo.goods.entrySet())
            if (get(line.getKey())+line.getValue()>CAPACITY) return false;
        cargo.goods.forEach(this::give);
        return true;
    }

    public void deliver(int players) {
        supplies(players).forEach(this::give);
        recruits(players);
    }
    void recruits(int players) {
        reserve += Profile.scale(5, players);
        delivered++;
    }

    public String report() {
        return "Резерв " + reserve + " • Рабочие " + workers() + " • Возницы " + drivers + " • Пайки " + get(Item.FOOD)
            + " • Комплекты " + get(Item.KIT) + " • Стрелы " + get(Item.ARROWS)
            + " • Материалы " + get(Item.MATERIAL) + " • Усиленные " + get(Item.REINFORCED)
            + " • Строители " + builders + " • Дерево " + get(Item.TIMBER)
            + " • Камень " + get(Item.STONE) + " • Уголь " + get(Item.COAL)
            + " • Руда " + get(Item.ORE) + " • Слитки " + get(Item.IRON)
            + " • Зерно " + get(Item.GRAIN) + " • Мука " + get(Item.FLOUR);
    }

    public String shifts(Predicate<String> available) {
        StringBuilder text = new StringBuilder();
        for (Recipe type : Recipe.values()) {
            Job job = jobs.get(type);
            if (job.team == 0) continue;
            String state=status(type,job,available);
            text.append(" • ").append(type.name().toLowerCase(Locale.ROOT)).append(' ')
                .append(job.team).append('/').append(type.team).append(" (").append(state).append(')');
        }
        return text.toString();
    }

    public void validate() {
        upgradeShifts();
        if(availableDrivers<0 || availableDrivers>drivers || storekeepers<0 || storekeepers>16
                || openingBuilders<0 || openingBuilders>builders || !openingPaid && openingBuilders!=0
                || protectedPeople<0 || protectedBandages<0 || protectedMaterials<0
                || !openingPaid && (availableDrivers+storekeepers+protectedPeople+protectedBandages+protectedMaterials)!=0)
            throw new IllegalArgumentException("Повреждён стартовый состав");
        if(!driverTrips.keySet().containsAll(permanentDrivers)
                || staff!=null && driverTrips.size()!=drivers
                || !driverTrips.isEmpty() && driverTrips.values().stream().filter(v->v==0).count()!=availableDrivers
                || driverTrips.entrySet().stream().anyMatch(e->e.getKey()<=0 || e.getValue()<0
                    || e.getValue()==0 && !permanentDrivers.contains(e.getKey())
                    || staff!=null && !staff.staff(e.getKey(),"driver")))
            throw new IllegalArgumentException("Повреждён список возниц");
        if (winterActive && !winterStarted || reserve < 0 || builders < 0 || drivers < 0 || lostDrivers < 0 || rationSeconds < 0 || rationSeconds >= 900 || consumed < 0 || delivered < 0)
            throw new IllegalArgumentException("Повреждён резерв");
        for (Item i : Item.values()) if (items.get(i) < 0 || items.get(i) > CAPACITY ||
                returning(i)<0 || returning(i)>CAPACITY)
            throw new IllegalArgumentException("Недопустимый остаток " + i);
        for (Recipe t : Recipe.values()) {
            Job job = jobs.get(t);
            if (job.team < 0 || job.team > t.team || job.work < 0 || job.work >= CYCLE * t.team
                || job.priority<1 || job.priority>5 || job.limit<0 || job.limit>999 || job.completed<0
                || job.made<job.completed || job.rear<0 || job.elsewhere<0 || job.lost<0 || job.lastStock<0 || job.lastStock>CAPACITY
                || (job.rear==0?job.lastStock!=0:job.lastStock<t.quantity)
                || (long)job.rear+job.elsewhere+job.lost+(job.waiting==0?0:1)>job.made
                || job.limit>0 && job.completed>job.limit || job.recipient<0
                || job.remaining < 0 || job.remaining > t.deposit() || (job.waiting != 0 && job.waiting != t.quantity))
                throw new IllegalArgumentException("Некорректное производство " + t);
        }
    }
}
