package ru.lastbahmut.engineering.clearance;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import ru.lastbahmut.maps.BattleMap;
import ru.lastbahmut.maps.BattleMap.Point;
import ru.lastbahmut.maps.MapPlan;
import ru.lastbahmut.maps.MapPlan.Change;
import ru.lastbahmut.maps.debris.Debris;
import ru.lastbahmut.maps.debris.Debris.Yield;

/** Server-owned clearance ledger. A work order always captures a finite list of map IDs.
 * Labour, the removed prefix of each object and treasury receipts share the match save. */
public final class Clearance {
    public enum Status {
        ACCEPTED, EXISTING, DENIED, STALE, REPEATED, INVALID, EMPTY, CANCELLED,
        READY, WAITING, FIRE, BLOCKED, CHANGED, PENDING, COMPLETE
    }
    public record Receipt(Status status,int order,long revision) {}
    public record Task(int id,int priority,int x,int y,int z) {}
    public record Entry(Debris debris,Status status,int order) {}
    public record Preview(Status status,List<Entry> entries,Yield materials,int ticks,int cover,int blocked,long revision) {}
    public record Order(int id,String actor,int priority,Status status,int remaining,int total) {}

    /** Sector numbers run from zero. A strip includes both end caps. */
    public record Area(Shape shape,String id,int x,int z,int endX,int endZ,int radius) {
        public enum Shape { OBJECT, SECTOR, BOX, STRIP }
        public static Area object(String id) { return new Area(Shape.OBJECT,id,0,0,0,0,0); }
        public static Area sector(int sector) { return new Area(Shape.SECTOR,"",0,sector,0,0,0); }
        public static Area box(int x,int z,int endX,int endZ) { return new Area(Shape.BOX,"",x,z,endX,endZ,0); }
        public static Area strip(int x,int z,int endX,int endZ,int radius) {
            return new Area(Shape.STRIP,"",x,z,endX,endZ,radius);
        }
        private boolean valid(BattleMap map) {
            if(shape==null || id==null)return false;
            return switch(shape) {
                case OBJECT -> !id.isBlank() && id.length()<=128;
                case SECTOR -> z>=0 && z<map.sectors();
                case BOX, STRIP -> Math.min(x,endX)>=0 && Math.max(x,endX)<map.width()
                        && Math.min(z,endZ)>=0 && Math.max(z,endZ)<map.length() && radius>=0 && radius<=32;
            };
        }
        private boolean contains(Debris debris) {
            if(shape==Shape.OBJECT)return id.equals(debris.id());
            if(shape==Shape.SECTOR)return z==debris.sector();
            for(var c:debris.blocks()) {
                if(shape==Shape.BOX) {
                    if(c.x()>=Math.min(x,endX) && c.x()<=Math.max(x,endX)
                        && c.z()>=Math.min(z,endZ) && c.z()<=Math.max(z,endZ))return true;
                } else {
                    double dx=endX-x,dz=endZ-z,u=c.x()-x,v=c.z()-z;
                    double t=dx==0 && dz==0?0:Math.clamp((dx*u+dz*v)/(dx*dx+dz*dz),0,1);
                    u-=dx*t;
                    v-=dz*t;
                    if(u*u+v*v<=radius*radius)return true;
                }
            }
            return false;
        }
    }

    /** DENIED excludes an object from a player's view. BLOCKED and FIRE are temporary. */
    @FunctionalInterface public interface Access {
        Status check(Debris debris);
        default Point approach(Debris debris) { return debris.at(); }
    }
    public interface Site extends Access {
        boolean authorized(String actor);
        Status work(int order,String actor,Debris debris,Change target);
        /** Compare and remove precisely the supplied slice, without loot. */
        boolean remove(Debris slice);
        /** A remote treasury must deduplicate the token. The local one saves synchronously with us. */
        boolean credit(String token,Yield materials);
    }

    private static final class Job {
        int id,priority,total;
        String actor;
        List<String> objects=new ArrayList<>();
        Status status=Status.WAITING;
        int cursor;
    }

    private final Map<Integer,Job> jobs=new LinkedHashMap<>();
    private final Map<String,Integer> labour=new LinkedHashMap<>();
    private final Map<String,Integer> pending=new LinkedHashMap<>();
    private final Map<String,Integer> credited=new LinkedHashMap<>();
    private final Map<String,Integer> requests=new LinkedHashMap<>();
    private int sequence;
    private long revision;

    private transient BattleMap map;
    private transient String campaign;
    private transient Map<String,Debris> catalog;
    private transient List<Change> removed;
    private transient Map<Integer,Change> tops;
    private final transient Map<Integer,Change> targets=new LinkedHashMap<>();

    /** Rebuild only from the same authoritative map plan, never from nearby vanilla blocks. */
    public void restore(String campaignId,BattleMap map) {
        if(campaignId==null || campaignId.isBlank() || map==null)throw new IllegalArgumentException("clearance.invalid_match");
        targets.clear();
        this.map=map;
        campaign=campaignId;
        catalog=new LinkedHashMap<>();
        for(var d:MapPlan.forMap(map).debris())
            if(catalog.put(d.id(),d)!=null)throw new IllegalStateException("clearance.duplicate_debris");
        removed=null;
        tops=null;
        if(sequence<0 || revision<sequence || revision==Long.MAX_VALUE
                || requests.size()>256 || requests.values().stream().anyMatch(id->id==null || id<1 || id>sequence))
            throw new IllegalStateException("clearance.invalid_ledger");
        labour.forEach((key,ticks)->{
            Debris d=catalog.get(key);
            if(d==null || ticks<=0 || ticks>d.kind().ticks)throw new IllegalStateException("clearance.invalid_labour");
        });
        int maxTicks=catalog.values().stream().mapToInt(d->d.kind().ticks).sum();
        var assigned=new HashSet<String>();
        jobs.forEach((id,j)->{
            if(id!=j.id || id<1 || id>sequence || j.actor==null || j.actor.isBlank() || j.status==null
                    || j.priority<1 || j.priority>5 || j.cursor<0 || j.cursor>=Math.max(1,j.objects.size())
                    || j.objects.isEmpty() && !pending.containsValue(id)
                    || j.total<1 || j.total>maxTicks)
                throw new IllegalStateException("clearance.invalid_order");
            int remaining=0;
            for(var key:j.objects) {
                var d=catalog.get(key);
                if(!assigned.add(key) || d==null || complete(d))throw new IllegalStateException("clearance.invalid_claim");
                remaining+=d.kind().ticks-spent(d);
            }
            if(remaining>j.total)throw new IllegalStateException("clearance.invalid_duration");
        });
        pending.forEach((key,id)->{
            if(!catalog.containsKey(key) || !complete(catalog.get(key)) || !jobs.containsKey(id))
                throw new IllegalStateException("clearance.invalid_pending");
        });
        credited.forEach((key,id)->{
            var debris=catalog.get(key);
            if(debris==null || !complete(debris) || pending.containsKey(key) || id==null || id<1 || id>sequence)
                throw new IllegalStateException("clearance.invalid_credit");
        });
        for(var key:labour.keySet()) {
            if(complete(catalog.get(key)) && !pending.containsKey(key) && !credited.containsKey(key))
                throw new IllegalStateException("clearance.missing_credit");
        }
    }

    public long revision() { return revision; }

    /** A deposit belongs to the order that finished the object, even after cancellation. */
    public Yield credited(int order) {
        var result=new Yield(0,0,0);
        for(var payment:credited.entrySet())if(payment.getValue()==order)
            result=result.plus(catalog.get(payment.getKey()).kind().materials);
        return result;
    }

    /** Only surviving blocks. A partially dismantled object retains its original ID. */
    public List<Debris> remaining() {
        return catalog.values().stream().filter(d -> !complete(d)).map(this::remaining).toList();
    }

    /** Server survey target. A low obstacle can have no walkable floor but still
     * have a visible top. The caller must apply its visibility and current terrain checks. */
    public Change topAt(int x,int z) {
        if(map==null || x<0 || z<0 || x>=map.width() || z>=map.length())return null;
        if(tops==null) {
            tops=new LinkedHashMap<>();
            for(var d:remaining())for(var c:d.blocks())
                tops.putIfAbsent(c.z()*map.width()+c.x(),c);
        }
        return tops.get(z*map.width()+x);
    }

    private boolean complete(Debris d) { return spent(d)==d.kind().ticks; }
    private int spent(Debris d) { return labour.getOrDefault(d.id(),0); }
    private int count(Debris d,int ticks) { return ticks*d.blocks().size()/d.kind().ticks; }
    private Debris remaining(Debris d) {
        int n=count(d,spent(d));
        return n==0?d:d.slice(n,d.blocks().size());
    }

    public List<Change> changes() {
        if(removed==null) {
            var cells=new ArrayList<Change>();
            labour.forEach((key,ticks)->{
                var d=catalog.get(key);
                int n=count(d,ticks);
                for(int i=0;i<n;i++) {
                    var c=d.blocks().get(i);
                    cells.add(new Change(c.x(),c.y(),c.z(),MapPlan.Tile.AIR));
                }
            });
            removed=List.copyOf(cells);
        }
        return removed;
    }

    public List<Order> orders() {
        var result=new ArrayList<Order>();
        for(var j:jobs.values()) {
            int left=0;
            for(var id:j.objects) {
                var d=catalog.get(id);
                left+=d.kind().ticks-spent(d);
            }
            result.add(new Order(j.id,j.actor,j.priority,j.status,left,j.total));
        }
        return List.copyOf(result);
    }

    public Preview preview(Area area,Access access) {
        var materials=new Yield(0,0,0);
        if(area==null || !area.valid(map))return new Preview(Status.INVALID,List.of(),materials,0,0,0,revision);
        var entries=new ArrayList<Entry>();
        int ticks=0,cover=0,blocked=0;
        Status result=Status.EMPTY;
        for(var d:catalog.values()) {
            if(complete(d))continue;
            var rest=remaining(d);
            if(!area.contains(rest))continue;
            Status status=access.check(rest);
            if(status==Status.READY && access.approach(rest)==null)status=Status.BLOCKED;
            if(status==Status.DENIED)continue;
            int order=0;
            for(var j:jobs.values())if(j.objects.contains(d.id())) {
                order=j.id;
                break;
            }
            if(order>0) {
                status=Status.EXISTING;
                if(result!=Status.READY)result=status;
            } else if(status==Status.READY || status==Status.FIRE || status==Status.BLOCKED) {
                materials=materials.plus(d.kind().materials);
                ticks+=d.kind().ticks-spent(d);
                if(d.kind().cover)cover++;
                if(status!=Status.READY)blocked++;
                result=Status.READY;
            } else {
                blocked++;
                if(result==Status.EMPTY)result=status;
            }
            entries.add(new Entry(rest,status,order));
        }
        return new Preview(result,List.copyOf(entries),materials,ticks,cover,blocked,revision);
    }

    private Receipt guard(String actor,boolean authorized,long expected,String request) {
        if(!authorized || actor==null || actor.isBlank())return new Receipt(Status.DENIED,0,revision);
        if(actor.length()>64 || request==null || request.isBlank() || request.length()>64)
            return new Receipt(Status.INVALID,0,revision);
        Integer previous=requests.get(actor+"/"+request);
        if(previous!=null)return new Receipt(Status.REPEATED,previous,revision);
        return expected==revision?null:new Receipt(Status.STALE,0,revision);
    }

    private Receipt commit(String actor,String request,int order,Status status) {
        if(requests.size()>=256)requests.remove(requests.keySet().iterator().next());
        requests.put(actor+"/"+request,order);
        return new Receipt(status,order,++revision);
    }

    public Receipt order(String actor,boolean authorized,long expected,String request,Area area,int priority,Access access) {
        Receipt failure=guard(actor,authorized,expected,request);
        if(failure!=null)return failure;
        if(priority<1 || priority>5 || sequence==Integer.MAX_VALUE)return new Receipt(Status.INVALID,0,revision);
        var preview=preview(area,access);
        if(preview.status()!=Status.READY) {
            for(var entry:preview.entries())if(entry.order()>0)return new Receipt(Status.EXISTING,entry.order(),revision);
            return new Receipt(preview.status(),0,revision);
        }
        var job=new Job();
        for(var entry:preview.entries())if(entry.order()==0 &&
                (entry.status()==Status.READY || entry.status()==Status.FIRE || entry.status()==Status.BLOCKED))
            job.objects.add(entry.debris().id());
        job.id=++sequence;
        job.actor=actor;
        job.total=preview.ticks();
        job.priority=priority;
        jobs.put(job.id,job);
        return commit(actor,request,job.id,Status.ACCEPTED);
    }

    public Receipt cancel(String actor,boolean authorized,long expected,String request,int order) {
        Receipt failure=guard(actor,authorized,expected,request);
        if(failure!=null)return failure;
        var job=jobs.get(order);
        if(job==null || job.objects.isEmpty())return new Receipt(Status.INVALID,0,revision);
        targets.remove(order);
        // Keep the removed prefix and any completed but unpaid salvage.
        if(pending.containsValue(order)) {
            job.cursor=0;
            job.objects.clear();
            job.status=Status.PENDING;
        } else jobs.remove(order);
        return commit(actor,request,order,Status.CANCELLED);
    }

    private record Choice(Status status,Debris debris,Point approach) {}
    private Choice choose(Job j,Site site) {
        if(j.objects.isEmpty())return new Choice(Status.PENDING,null,null);
        if(!site.authorized(j.actor))return new Choice(Status.DENIED,null,null);
        Status reason=null;
        for(int i=0;i<j.objects.size();i++) {
            var d=remaining(catalog.get(j.objects.get((j.cursor+i)%j.objects.size())));
            Status status=site.check(d);
            if(status==Status.READY) {
                Point p=site.approach(d);
                if(p!=null)return new Choice(status,d,p);
                status=Status.BLOCKED;
            }
            if(reason==null)reason=status;
        }
        return new Choice(reason,null,null);
    }

    /** The strike position of the current assignment. Recomputed after every shift. */
    public Change target(int order) { return targets.get(order); }

    public List<Task> tasks(Site site) {
        targets.clear();
        if(jobs.isEmpty())return List.of();
        var tasks=new ArrayList<Task>();
        for(var j:jobs.values()) {
            var choice=choose(j,site);
            Point p=choice.approach();
            if(p==null)continue;
            tasks.add(new Task(j.id,j.priority,p.x(),p.y(),p.z()));
            targets.put(j.id,choice.debris().blocks().getFirst());
        }
        return tasks;
    }

    public void tick(Site site) {
        if(jobs.isEmpty() && pending.isEmpty())return;
        targets.clear();
        for(var j:jobs.values()) {
            var choice=choose(j,site);
            j.status=choice.status();
            var rest=choice.debris();
            if(rest==null)continue;
            var d=catalog.get(rest.id());
            j.cursor=j.objects.indexOf(d.id());
            j.status=site.work(j.id,j.actor,rest,rest.blocks().getFirst());
            if(j.status!=Status.READY) {
                if(j.status==Status.BLOCKED)j.cursor=(j.cursor+1)%j.objects.size();
                continue;
            }
            int next=spent(d)+1;
            if(count(d,next)>count(d,next-1)) {
                if(!site.remove(rest.slice(0,1))) {
                    j.status=Status.CHANGED;
                    continue;
                }
                removed=null;
                tops=null;
                revision++;
            }
            labour.put(d.id(),next);
            if(complete(d)) {
                pending.put(d.id(),j.id);
                j.objects.remove(j.cursor);
                if(j.objects.isEmpty()) {
                    j.cursor=0;
                    j.status=Status.PENDING;
                } else j.cursor%=j.objects.size();
            }
        }
        var payments=pending.keySet().iterator();
        while(payments.hasNext()) {
            String id=payments.next();
            if(site.credit(campaign+"/"+id,catalog.get(id).kind().materials)) {
                int order=pending.get(id);
                credited.put(id,order);
                payments.remove();
                if(jobs.get(order).objects.isEmpty() && !pending.containsValue(order))jobs.remove(order);
                revision++;
            }
        }
    }

    public int pending() { return pending.size(); }
}
