package ru.lastbahmut.engineering;

import static ru.lastbahmut.maps.TerrainText.ru;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import ru.lastbahmut.economy.Depot.Item;
import ru.lastbahmut.economy.Logistics;
import ru.lastbahmut.maps.BattleMap;
import ru.lastbahmut.simulation.Navigation;

/** Approved bills are held at their actual warehouse. A pickup transfers a contiguous
 * portion of the bill. Cancellation never credits issued stock before its return. */
public final class ConstructionStock {
    public record Return(int job,int store,int basic,int steel,double x,double y,double z,boolean loaded) {
        public int count(){return basic+steel;}
        public String title(){return ru("lastbahmut.01.plan.return",job,count(),store);}
    }
    public record Balance(int released,int returning,int spent) {}
    private final List<Return> returns=new ArrayList<>();
    private int cursor;
    public List<Return> returns(){return List.copyOf(returns);}

    private static Map<Item,Integer> goods(int basic,int steel) {
        Map<Item,Integer> result=new EnumMap<>(Item.class);
        if(basic>0)result.put(Item.MATERIAL,basic);
        if(steel>0)result.put(Item.REINFORCED,steel);
        return result;
    }
    private static int basic(WorkOrder job,int first,int end) {
        return Math.max(0,Math.min(end,job.cost)-first);
    }
    private static Map<Item,Integer> part(WorkOrder job,int first,int end) {
        int basic=basic(job,first,end);
        return goods(basic,end-first-basic);
    }

    public static boolean issue(Logistics l,WorkOrder job,int to) {
        if(to<job.issued || to>job.cost+job.steel || job.source<0)return false;
        if(to==job.issued)return true;
        if(!l.issue(job.source,part(job,job.issued,to)))return false;
        job.issued=to;
        return true;
    }

    private void sendBack(WorkOrder job,int from,int end,double x,double y,double z) {
        if(from>=end)return;
        int n=basic(job,from,end);
        returns.add(new Return(job.id,job.source,n,end-from-n,x,y,z,from==job.unloaded));
    }
    public Balance cancel(Logistics l,WorkOrder job,double siteX,double siteY,double siteZ,
                          double loadX,double loadY,double loadZ) {
        if(job.source<0)return new Balance(0,0,0);
        int n=job.cost+job.steel;
        int spent=Math.min(job.unloaded,(int)Math.ceilDiv((long)n*(job.total-job.remaining),job.total));
        if(job.issued<n)l.release(job.source,part(job,job.issued,n));
        sendBack(job,spent,job.unloaded,siteX,siteY,siteZ);
        sendBack(job,job.unloaded,job.issued,loadX,loadY,loadZ);
        job.source=-1;
        return new Balance(n-job.issued,job.issued-spent,spent);
    }

    public void tick(Logistics l,Navigation nav,Consumer<String> message) {
        // Bound pathfinding when many parts of the same line are cancelled together.
        int count=Math.min(8,returns.size());
        while(count-->0 && !returns.isEmpty()) {
            if(cursor>=returns.size())cursor=0;
            int index=cursor++;
            var cargo=returns.get(index);
            if(!l.supplied(cargo.store))continue;
            var depot=l.store(cargo.store);
            double x=depot.x()+.5,z=depot.z()+.5;
            double y=nav.floor(x,z);
            if(Math.abs(cargo.y-y)<=1 && Math.hypot(cargo.x-x,cargo.z-z)<=2.5) {
                if(l.deposit(cargo.store,goods(cargo.basic,cargo.steel))) {
                    returns.remove(index);
                    cursor--;
                    message.accept(ru("lastbahmut.01.plan.accepted",cargo.title()));
                }
                continue;
            }
            long path=Long.MIN_VALUE+1000L+cargo.job*2L+(cargo.loaded?1:0);
            var step=nav.step(path,cargo.x,cargo.y,cargo.z,x,y,z,.155,"worker");
            returns.set(index,new Return(cargo.job,cargo.store,cargo.basic,cargo.steel,step.x(),step.y(),step.z(),cargo.loaded));
        }
    }

    public void validate(Logistics l,BattleMap map,List<WorkOrder> jobs) {
        for(var cargo:returns)if(cargo.job<1 || cargo.basic<0 || cargo.steel<0 || cargo.count()<=0
                || cargo.count()>80 || l.store(cargo.store)==null || !(cargo.x>0 && cargo.x<map.width()
                && cargo.y>0 && cargo.y<=300 && cargo.z>0 && cargo.z<map.length()))throw new IllegalStateException(ru("lastbahmut.01.plan.refund_error"));
        var held=new java.util.HashMap<Integer,Map<Item,Integer>>();
        for(var job:jobs)if(job.source>=0) {
            if(job.unloaded<0 || job.unloaded>job.issued || job.issued>job.cost+job.steel
                    || job.delivery!=null && job.delivery.depot()!=job.source || l.store(job.source)==null)
                throw new IllegalStateException(ru("lastbahmut.01.plan.expense_error"));
            var bill=held.computeIfAbsent(job.source,key->new EnumMap<>(Item.class));
            part(job,job.issued,job.cost+job.steel).forEach((item,n)->bill.merge(item,n,Integer::sum));
        }
        held.forEach((store,bill)->{
            var stock=l.store(store).goods();
            var free=l.available(store);
            for(var e:bill.entrySet())if(stock.getOrDefault(e.getKey(),0)-free.getOrDefault(e.getKey(),0)<e.getValue())
                throw new IllegalStateException(ru("lastbahmut.01.plan.reserve_error"));
        });
    }
}
