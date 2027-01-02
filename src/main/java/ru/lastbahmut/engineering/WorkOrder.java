package ru.lastbahmut.engineering;

import static ru.lastbahmut.maps.TerrainText.ru;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.function.IntPredicate;
import ru.lastbahmut.campaign.Campaign;
import ru.lastbahmut.maps.relief.Relief;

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
    /** A road order can be cancelled while the middle of the section is still impassable.
     * Return its unused bundle from the actual unloading spot, outside the work area. */
    public double dropX,dropY,dropZ;
    public void unload(int quantity,double x,double y,double z) {
        if(delivery==null || quantity<=0 || quantity>cost+steel-unloaded || !(x>0 && z>0)
                || !Double.isFinite(x) || !Double.isFinite(z) || !(y>0 && y<=Relief.MAX_Y_EXCLUSIVE-2 && y==Math.rint(y)))throw new IllegalStateException("Invalid unload");
        unloaded+=quantity;
        dropX=x;
        dropY=y;
        dropZ=z;
        if(unloaded==cost+steel) {
            delivery=null;
            status=ru("lastbahmut.01.crew.delivered");
        }
    }
    /** RoadNetwork owns section progress. Each reserved bill travels in the same shuttle
     * as building materials, under a distinct, globally unique delivery ID. */
    public record Road(int order,int x,int z) {}
    public Road road;
    public static WorkOrder section(int id,int order,int x,int z,int ticks,int priority,int cost,
                                    String owner,int depot,int pickupX,int pickupZ) {
        if(id<=0 || order<=0 || cost<=0 || ticks<=0)throw new IllegalArgumentException("Invalid section");
        var section=new WorkOrder(id,-2,ticks,priority,cost,owner);
        section.road=new Road(order,x,z);
        section.prepaid(depot,pickupX,pickupZ);
        return section;
    }
    public transient String status;

    public WorkOrder(int id, int site, int duration, int priority, int cost, String owner) {
        this.id=id;
        this.site=site;
        this.remaining=this.total=duration*10;
        this.priority=checkedPriority(priority);
        this.cost=cost;
        this.owner=owner;
        workers.add(owner);
        status=ru("lastbahmut.01.crew.queue");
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
        if(priority<1 || priority>5) throw new IllegalArgumentException(ru("lastbahmut.01.crew.priority"));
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
        return delivery==null?ru("lastbahmut.01.crew.queue"):delivery.status();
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
        if(ready.isEmpty()) { status=ru("lastbahmut.01.crew.near"); return false; }
        int count=0,trained=0;
        for(String id:ready) if(!assigned.contains(id)) {
            count++;
            if(engineers.contains(id)) trained++;
        }
        if(count==0) { status=ru("lastbahmut.01.crew.busy"); return false; }
        if(!paid && cost>0 && !spend.test(cost)) { status=ru("lastbahmut.01.crew.needed", cost); return false; }
        paid=true;
        assigned.addAll(ready);
        int rate=Blueprint.labor(count,trained);
        remaining=Math.max(limit,remaining-rate);
        status=ru("lastbahmut.01.crew.seconds", (remaining+rate*20-1)/(rate*20));
        return remaining==0;
    }
}
