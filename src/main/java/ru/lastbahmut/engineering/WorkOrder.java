package ru.lastbahmut.engineering;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.function.IntPredicate;
import ru.lastbahmut.campaign.Campaign;

/** Persisted as one element of FieldWorks.jobs. Remaining work is measured in tenths of a worker-tick. */
public final class WorkOrder {
    public static final Comparator<WorkOrder> ORDER = Comparator.comparingInt((WorkOrder w)->w.priority)
            .thenComparingInt(w->w.id);
    // Keep these original names for saved games created before the queue gained stable IDs.
    public int site, remaining;
    public List<String> workers=new ArrayList<>();

    public int id, priority, total, cost, refill, steel;
    public boolean rebuild;
    public String owner;
    public boolean paid;
    private boolean duty;
    /** Null for old saves, direct build/repair commands, free digs and completed deliveries. */
    public MaterialDelivery delivery;
    /** Cumulative quantities. Unissued goods are still held at the warehouse. */
    public int source=-1, issued, unloaded;
    public transient String status;

    public WorkOrder(int id, int site, int duration, int priority, int cost, String owner) {
        this.id=id;
        this.site=site;
        this.remaining=this.total=duration*10;
        this.priority=checkedPriority(priority);
        this.cost=cost;
        this.owner=owner;
        workers.add(owner);
        status="В очереди";
    }

    /** Earlier builds charged immediately on placement. Do not charge a second time after loading. */
    public void migrate(int number,int duration) {
        if(id!=0) return;
        id=number;
        total=Math.max(duration*10,remaining);
        priority=3;
        owner=workers.isEmpty()?"":workers.getFirst();
        paid=true;
    }

    public static int checkedPriority(int priority) {
        if(priority<1 || priority>5) throw new IllegalArgumentException("Приоритет от 1 до 5.");
        return priority;
    }

    public int percent() { return total==0?0:100-(remaining*100+total-1)/total; }
    /** A partial shipment pays for the same fraction of the work, rounded down. */
    public int materialLimit() {
        if(delivery==null)return 0;
        if(unloaded==0)return total;
        return total-(int)((long)total*unloaded/(cost+steel));
    }
    public boolean canManage(String player,boolean lead) { return lead || player.equals(owner); }

    public boolean duty(){return duty;}
    public boolean callBridgeCrew(Campaign campaign) {
        if(site!=-1 || duty || paid || cost!=8 || campaign.bridgeOpen()
                || campaign.materials()<cost || !campaign.hireWorkers(1))return false;
        duty=true;
        total=remaining=1200*10;
        return true;
    }
    public void releaseBridgeCrew(Campaign campaign) {
        if(!duty)return;
        campaign.releaseWorkers(1);
        duty=false;
    }

    /** Called once after Logistics has reserved the entire approved bill. */
    public void prepaid(int depot,int x,int z) {
        if (paid) return;
        paid=true;
        if (cost>0 || steel>0) {
            source=depot;
            delivery=new MaterialDelivery(depot,x,z);
            status=delivery.status();
        }
    }

    public String fieldStatus(ConstructionWagon wagon) {
        String progress=percent()+"%";
        if(delivery!=null) {
            progress+=" · "+unloaded+"/"+(cost+steel);
            if(wagon.carries(id))return progress+" · "+wagon.deliveryStatus();
        }
        return progress+" · "+progress();
    }

    public String progress() {
        if (status!=null) return status;
        return delivery==null?"В очереди":delivery.status();
    }

    /** A cancelled construction releases its footprint. Repairs never remove the underlying object. */
    public boolean cancel(List<WorkOrder> queue,List<?> sites,String actor,boolean lead,boolean construction) {
        if(!canManage(actor,lead) || !queue.contains(this)) return false;
        if(construction && (site<0 || site>=sites.size())) return false;
        queue.remove(this);
        delivery=null;
        if(construction) {
            sites.remove(site);
            for(var job:queue) if(job.site>site) job.site--;
        }
        return true;
    }

    /**
     * ready lists available workers within reach. A blocked or unfunded order yields its workers
     * to the next eligible job, including a different type of task.
     */
    public boolean advance(List<String> ready, Set<String> engineers, Set<String> assigned, IntPredicate spend) {
        int limit=materialLimit();
        if (delivery!=null && remaining<=limit) { status=delivery.status(); return false; }
        if(ready.isEmpty()) { status="Нужен боец рядом"; return false; }
        int count=0,trained=0;
        for(String id:ready) if(!assigned.contains(id)) {
            count++;
            if(engineers.contains(id)) trained++;
        }
        if(count==0) { status="Бригада занята"; return false; }
        if(!paid && cost>0 && !spend.test(cost)) { status="Нужно материалов "+cost; return false; }
        paid=true;
        assigned.addAll(ready);
        int rate=Blueprint.labor(count,trained);
        remaining=Math.max(limit,remaining-rate);
        status="В работе · "+((remaining+rate*20-1)/(rate*20))+" с";
        return remaining==0;
    }
}
