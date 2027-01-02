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
        READY, SATISFIED, WAITING, CLOSED, CAPACITY, WORKERS, DRIVER, SUPPLY, STALE, PAUSED;
        public String key() { return "lastbahmut.04.rear."+name().toLowerCase(java.util.Locale.ROOT); }
    }
    public record Request(Goal goal,long squad,int priority,int maxWorkers) {}
    public record Quote(Request request,long revision,int available,int reserved,int incoming,int need,
                        int batches,int output,int surplus,Recipe next,int made,Map<Item,Integer> cost,
                        int workers,String site,int x,int z,int flagX,int flagZ,int seconds,int eta,
                        Status status,String reason) {}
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
                && (request.goal==Goal.ARROWS?request.squad>0:request.squad==0);
    }

    private static boolean squadPresent(Campaign c,Request request) {
        return request.goal!=Goal.ARROWS || c.units().stream().anyMatch(f->f.human()
                && f.squad()==request.squad && f.role().equals("archer"));
    }

    public boolean request(Campaign c,Request request) {
        if(!valid(request) || c.paused() || c.finished() || !squadPresent(c,request)
                || request.equals(requests.get(request.goal)))return false;
        requests.put(request.goal,request);
        revision++;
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
        int waiting=progress.waiting()>0 && progress.destination()==0 && progress.trip()==0?progress.waiting():0;
        return l.incoming(0,recipe.product)+waiting+l.depot().scheduled(recipe);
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
            for(var item:Item.values())if(recipe.inputs().getOrDefault(item,0)>
                    l.depot().get(item)-l.depot().protectedStock(item)) {
                missing=item;
                break;
            }
            if(missing==null)return recipe;
            recipe=supplier(missing);
            if(incoming(l,recipe)>0)return recipe;
        }
    }

    private Quote quote(Campaign c,Request request) {
        var l=c.logistics();
        var goal=request.goal;
        var product=goal.recipe.product;
        int available=l.depot().get(product);
        int reserved=l.store(0).goods().getOrDefault(product,0)-l.amount(0,product);
        int incoming=incoming(l,goal.recipe);
        int target=goal.target;
        if(goal==Goal.ARROWS) {
            target=l.depot().arrowNeed(request.squad);
            incoming+=l.traffic().arrowCargo(request.squad);
        }
        int need=Math.max(0,target-available-incoming);
        int batches=Math.ceilDiv(need,goal.recipe.quantity);
        int output=batches*goal.recipe.quantity;
        var recipe=need==0?goal.recipe:next(l,goal.recipe);
        var progress=l.progress(recipe);
        String site=l.location(recipe);
        var point=l.map().point(site);
        var flag=l.sector(site);
        Status status=Status.READY;
        String reason="";
        if(c.paused() || c.finished())status=Status.PAUSED;
        else if(!squadPresent(c,request))status=Status.STALE;
        else if(need==0)status=goal==Goal.ARROWS && target>0 || available<target?Status.WAITING:Status.SATISFIED;
        else if(!l.open(0))status=Status.CLOSED;
        else if(!(reason=ProductionPlan.access(c,site)).isEmpty())status=Status.SUPPLY;
        else if(progress.workers()>0 || progress.waiting()>0 || progress.reserved() || progress.trip()>0
                || recipe!=goal.recipe && incoming(l,recipe)>0)status=Status.WAITING;
        else if(!l.depot().canProduce(recipe))status=Status.SUPPLY;
        else if(!l.room(0,recipe.product,recipe.quantity,false))status=Status.CAPACITY;
        else if(recipe.team>request.maxWorkers || recipe.team>l.depot().hireable()+l.depot().storekeepers())
            status=Status.WORKERS;
        else if(!site.equals("workshop") && l.depot().readyDrivers()==0)status=Status.DRIVER;
        int seconds=progress.workers()>0?progress.left():progress.seconds();
        int eta=progress.trip()!=0?progress.eta():site.equals("workshop")?0:-1;
        long version=31*revision+Integer.toUnsignedLong(java.util.Objects.hash(goal.name(),request.squad,
                request.priority,request.maxWorkers,available,reserved,incoming,target,recipe.name(),
                progress.made(),site,status.name(),l.depot().hireable(),l.depot().storekeepers(),l.depot().readyDrivers(),
                l.space(0,recipe.product),recipe.inputs().keySet().stream().sorted().map(l.depot()::get).toList()));
        return new Quote(request,version,available,reserved,incoming,need,batches,output,output-need,
                recipe,progress.made(),recipe.inputs(),recipe.team,site,point.x(),point.z(),flag.x,flag.z,
                seconds,eta,status,reason);
    }

    private boolean start(Campaign c,Quote quote) {
        if(quote.status!=Status.READY)return false;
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
            if(!squadPresent(c,request)) {
                drop(request.goal);
                continue;
            }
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
            var quote=quote(c,new Request(Goal.HOSPITAL,0,1,6));
            if(mode==Mode.AUTO || quote.next()==Recipe.BANDAGE)start(c,quote);
        }
    }

    void validate() {
        if(mode==null || revision<0 || requests.entrySet().stream().anyMatch(e->e.getKey()!=e.getValue().goal
                || !valid(e.getValue())))throw new IllegalArgumentException("Повреждены цели интенданта");
    }
}
