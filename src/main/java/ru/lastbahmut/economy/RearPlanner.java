package ru.lastbahmut.economy;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import ru.lastbahmut.campaign.Campaign;
import ru.lastbahmut.economy.Depot.Item;
import ru.lastbahmut.economy.Depot.Recipe;

/** Persistent goals. The depot owns staff, paid inputs and batches, including during mode changes. */
public final class RearPlanner {
    public enum Mode { MANUAL, MIXED, AUTO }
    public enum Goal {
        MATERIALS(Recipe.WORKSHOP,100), HOSPITAL(Recipe.BANDAGE,16),
        BATTERY(Recipe.SHELLS,12), ARROWS(Recipe.ARROWS,128);
        final Recipe recipe;
        final int target;
        Goal(Recipe recipe,int target) { this.recipe=recipe; this.target=target; }
    }
    public enum Status {
        READY, SATISFIED, WAITING, CLOSED, CAPACITY, WORKERS, DRIVER, SUPPLY, STALE, PAUSED, NO_STORE, NO_PATH;
        public String key() { return "lastbahmut.04.rear."+name().toLowerCase(java.util.Locale.ROOT); }
    }
    public record Battery(int id,int x,int z,int ammo) {}
    public record Request(Goal goal,long squad,int priority,int maxWorkers,int battery) {
        public Request(Goal goal,long squad,int priority,int maxWorkers) {
            this(goal,squad,priority,maxWorkers,0);
        }
    }
    public record Quote(Request request,long revision,int available,int reserved,int incoming,int need,
                        int batches,int output,int surplus,Recipe next,int made,Map<Item,Integer> cost,
                        int workers,String site,int x,int z,int flagX,int flagZ,int seconds,int eta,
                        Status status,String reason,int destination,int targetX,int targetZ,
                        int shipment,int expected,String reasonKey,List<String> reasonArgs) {}
    private record Destination(int id,int x,int z,int target) {}
    private record Preview(int store,int amount,long revision,int seconds) {}
    private transient Map<Goal,Preview> previews;
    private transient List<Battery> batteries;
    public void batteries(List<Battery> current) { batteries=List.copyOf(current); }
    private Mode mode=Mode.MIXED;
    private long revision;
    private final Map<Goal,Request> requests=new EnumMap<>(Goal.class);

    public Mode mode() { return mode; }
    boolean supplyArrows(long squad) {
        var request=requests.get(Goal.ARROWS);
        return request!=null && request.squad==squad && mode!=Mode.MANUAL;
    }
    public void mode(Mode value) {
        if(mode!=value) {
            mode=java.util.Objects.requireNonNull(value);
            revision++;
        }
    }

    private static boolean valid(Request request) {
        return request.goal!=null && request.priority>=1 && request.priority<=5
                && request.maxWorkers>=1 && request.maxWorkers<=8
                && (request.goal==Goal.ARROWS?request.squad>0:request.squad==0)
                && (request.goal==Goal.BATTERY?request.battery>0:request.battery==0);
    }

    private boolean targetPresent(Campaign c,Request request) {
        if(request.goal==Goal.BATTERY)return batteries!=null && batteries.stream().anyMatch(b->b.id==request.battery);
        return request.goal!=Goal.ARROWS || c.units().stream().anyMatch(f->f.human()
                && f.squad()==request.squad && f.role().equals("archer"));
    }

    public boolean request(Campaign c,Request request) {
        if(!valid(request) || c.paused() || c.finished() || !targetPresent(c,request)
                || request.equals(requests.get(request.goal)))return false;
        requests.put(request.goal,request);
        revision++;
        preview(c,request);
        return true;
    }

    public boolean drop(Goal goal) {
        if(requests.remove(goal)==null)return false;
        revision++;
        return true;
    }

    private List<Request> queue() {
        return requests.values().stream().sorted(Comparator.comparingInt(Request::priority)
                .thenComparing(Request::goal)).toList();
    }

    public List<Quote> quotes(Campaign c) {
        var result=new ArrayList<Quote>();
        for(var request:queue())result.add(quote(c,request));
        return List.copyOf(result);
    }

    private static int incoming(Logistics l,Recipe recipe) {
        var progress=l.progress(recipe);
        int waiting=l.depot().recipient(recipe)==0 && !l.traffic().collecting(recipe)?progress.waiting():0;
        return l.incoming(0,recipe.product)+waiting+l.depot().scheduled(recipe);
    }

    private Destination destination(Campaign c,Request request) {
        var l=c.logistics();
        if(request.goal==Goal.ARROWS) {
            for(var unit:c.units())if(unit.human() && unit.squad()==request.squad && unit.role().equals("archer"))
                return new Destination(0,(int)unit.x(),(int)unit.z(),l.depot().arrowNeed(request.squad));
        }
        if(request.goal==Goal.HOSPITAL) {
            var field=c.rescue().field();
            if(field!=null && c.rescue().prefersField())
                return new Destination(l.supplied(field.store())?field.store():-1,field.x(),field.z(),16);
            var ward=l.map().point("hospital");
            int id=c.ready("hospital")?l.receivingStore(ward.x(),ward.z(),Item.BANDAGE,24):-1;
            return new Destination(id,ward.x(),ward.z(),16);
        }
        if(request.goal==Goal.BATTERY && batteries!=null)for(var battery:batteries) {
            if(battery.id!=request.battery)continue;
            int id=l.receivingStore(battery.x,battery.z,Item.SHELLS,24);
            return new Destination(id,battery.x,battery.z,Math.max(0,6-battery.ammo));
        }
        var rear=l.point(0);
        return new Destination(0,rear.x(),rear.z(),request.goal.target);
    }

    private static Recipe supplier(Item item) {
        for(var recipe:Recipe.values())if(recipe.product==item)return recipe;
        throw new IllegalArgumentException("Нет производства для "+item);
    }

    /** Follow the first missing input. Never replace a manual shift or move a paid batch. */
    private static Recipe next(Logistics l,Recipe recipe) {
        while(true) {
            var progress=l.progress(recipe);
            if(progress.workers()>0 || progress.reserved() || progress.waiting()>0 || progress.trip()!=0)return recipe;
            Item missing=null;
            // A depleted emergency stock is not an input of every recipe.
            var inputs=recipe.inputs();
            for(var item:Item.values()) {
                if(!inputs.containsKey(item))continue;
                if(inputs.get(item)>l.depot().get(item)-l.depot().protectedStock(item)) {
                    missing=item;
                    break;
                }
            }
            if(missing==null)return recipe;
            recipe=supplier(missing);
            if(incoming(l,recipe)>0)return recipe;
        }
    }

    private Quote quote(Campaign c,Request request) {
        return quote(c,request,destination(c,request));
    }

    /** A quote never advances a path search while a client is reading a snapshot. */
    private void preview(Campaign c,Request request) {
        var quote=quote(c,request);
        if(quote.shipment<=0 || request.goal==Goal.ARROWS)return;
        if(previews==null)previews=new EnumMap<>(Goal.class);
        var nav=c.navigation();
        int seconds=c.logistics().freight().preview(nav,c.logistics(),quote.destination,
                request.goal.recipe.product,quote.shipment);
        previews.put(request.goal,new Preview(quote.destination,quote.shipment,nav.routing().revision(),seconds));
    }

    private Quote quote(Campaign c,Request request,Destination destination) {
        var l=c.logistics();
        var goal=request.goal;
        var product=goal.recipe.product;
        int store=destination.id;
        int available=store<0?0:l.amount(store,product);
        int reserved=store<0?0:l.store(store).goods().getOrDefault(product,0)-available;
        int incoming=store<0?0:store==0?incoming(l,goal.recipe):l.incoming(store,product)+l.freight().pending(store,product);
        int target=destination.target;
        boolean arrows=goal==Goal.ARROWS;
        if(arrows)incoming=l.traffic().arrowCargo(request.squad);
        int need=Math.max(0,target-(arrows?0:available)-incoming);
        int supply=store>0?Math.max(0,l.depot().get(product)-l.depot().protectedStock(product)
                -l.freight().outgoing(0,product)):0;
        if(arrows) {
            int origin=l.depot().arrowSource(request.squad,need);
            supply=origin<0?0:l.amount(origin,product);
            if(origin>=0) {
                store=origin;
                available=supply;
                reserved=l.store(origin).goods().getOrDefault(product,0)-available;
            }
        }
        int shipment=Math.min(need,supply);
        int expected=store>0 || arrows?incoming(l,goal.recipe):0;
        int toProduce=Math.max(0,need-shipment-expected);
        int batches=Math.ceilDiv(toProduce,goal.recipe.quantity);
        int output=batches*goal.recipe.quantity;
        var recipe=toProduce==0 || shipment>0?goal.recipe:next(l,goal.recipe);
        var progress=l.progress(recipe);
        String site=l.location(recipe);
        var point=l.map().point(site);
        var flag=l.sector(site);
        Status status=Status.READY;
        var reason=ProductionPlan.Restriction.OPEN;
        if(c.paused() || c.finished())status=Status.PAUSED;
        else if(!targetPresent(c,request))status=Status.STALE;
        else if(need==0)status=goal==Goal.ARROWS && target>0 || available<target?Status.WAITING:Status.SATISFIED;
        else if(store<0)status=Status.NO_STORE;
        else if(arrows && l.traffic().arrowBusy(request.squad))status=Status.WAITING;
        else if(!l.supplied(0) && (!arrows || shipment==0))status=Status.CLOSED;
        else if(!arrows && store>0 && l.space(store,product)<need)status=Status.CAPACITY;
        else if(shipment>0)status=l.depot().readyDrivers()==0?Status.DRIVER:Status.READY;
        else if(toProduce==0)status=Status.WAITING;
        else if(!(reason=ProductionPlan.restriction(c,site)).text().isEmpty())status=Status.SUPPLY;
        else if(progress.workers()>0 || progress.waiting()>0 || progress.reserved() || progress.trip()>0
                || recipe!=goal.recipe && incoming(l,recipe)>0)status=Status.WAITING;
        else if(!l.depot().canProduce(recipe))status=Status.SUPPLY;
        else if(!l.room(0,recipe.product,recipe.quantity,false))status=Status.CAPACITY;
        else if(recipe.team>request.maxWorkers || recipe.team>l.depot().availableWorkers())
            status=Status.WORKERS;
        else if(!site.equals("workshop") && l.depot().readyDrivers()==0)status=Status.DRIVER;
        int seconds=shipment>0?0:progress.workers()>0?progress.left():progress.seconds();
        int eta=arrows && (shipment>0 || incoming>0)?l.traffic().arrowEta(request.squad):
                store>0?l.freight().eta(store,product):progress.trip()!=0?progress.eta():site.equals("workshop")?0:-1;
        var preview=previews==null?null:previews.get(goal);
        if(!arrows && shipment>0 && preview!=null && preview.store==store && preview.amount==shipment
                && preview.revision==c.navigation().routing().revision()) {
            if(preview.seconds==-2 && status==Status.READY)status=Status.NO_PATH;
            if(eta<0)eta=Math.max(-1,preview.seconds);
        }
        long version=31*revision+Integer.toUnsignedLong(java.util.Objects.hash(goal.name(),request.squad,
                request.priority,request.maxWorkers,request.battery,store,shipment,expected,available,reserved,incoming,target,recipe.name(),
                progress.made(),site,status.name(),l.depot().hireable(),l.depot().freeStorekeepers(),l.depot().readyDrivers(),
                l.space(0,recipe.product),recipe.inputs().keySet().stream().sorted().map(l.depot()::get).toList()));
        return new Quote(request,version,available,reserved,incoming,need,batches,output,output-toProduce,
                recipe,progress.made(),shipment>0?Map.of(product,shipment):recipe.inputs(),
                shipment>0?1:recipe.team,site,point.x(),point.z(),flag.x,flag.z,
                seconds,eta,status,reason.text(),store,destination.x,destination.z,shipment,expected,
                reason.key(),reason.args());
    }

    private boolean start(Campaign c,Quote quote) {
        if(quote.status!=Status.READY)return false;
        if(quote.shipment>0) {
            var l=c.logistics();
            if(quote.request.goal==Goal.ARROWS) {
                if(!l.depot().sendArrows(quote.request.squad,quote.shipment))return false;
                revision++;
                return true;
            }
            int id=l.order(Logistics.Mode.ONCE,0,quote.destination,quote.next.product,quote.shipment,quote.shipment,
                    quote.request.priority,ru.lastbahmut.logistics.Transport.WAGON,0,
                    Logistics.Path.AUTO,null,15,"");
            if(id<0)return false;
            l.freight().automatic(id);
            revision++;
            return true;
        }
        // A single funded batch preserves emergency stocks through later shortages.
        if(!c.logistics().depot().schedule(quote.next,1,quote.request.priority))return false;
        revision++;
        return true;
    }

    public boolean approve(Campaign c,Goal goal,long expectedRevision,int made) {
        var request=requests.get(goal);
        if(request==null)return false;
        var quote=quote(c,request);
        return quote.revision==expectedRevision && quote.made==made && start(c,quote);
    }

    public void tick(Campaign c) {
        if(c.paused() || c.finished())return;
        for(var request:queue()) {
            if(!targetPresent(c,request)) {
                if(request.goal==Goal.BATTERY && batteries==null)continue;
                drop(request.goal);
                continue;
            }
            preview(c,request);
            if(mode==Mode.MANUAL)continue;
            var quote=quote(c,request);
            if(mode==Mode.MIXED && (quote.next!=request.goal.recipe || request.goal!=Goal.HOSPITAL
                    && request.goal!=Goal.ARROWS))continue;
            if(start(c,quote))return;
        }
        if(mode==Mode.MANUAL || c.muster()==null || c.muster().state()!=ru.lastbahmut.campaign.opening.Muster.State.LANDED)
            return;
        var depot=c.logistics().depot();
        if(!requests.containsKey(Goal.HOSPITAL) && depot.get(Item.BANDAGE)<depot.protectedStock(Item.BANDAGE)) {
            var home=c.logistics().point(0);
            var quote=quote(c,new Request(Goal.HOSPITAL,0,1,6),new Destination(0,home.x(),home.z(),16));
            if(mode==Mode.AUTO || quote.next()==Recipe.BANDAGE)start(c,quote);
        }
    }

    void validate() {
        if(mode==null || revision<0 || requests.entrySet().stream().anyMatch(e->e.getKey()!=e.getValue().goal
                || !valid(e.getValue())))throw new IllegalArgumentException("Повреждены цели интенданта");
    }
}
