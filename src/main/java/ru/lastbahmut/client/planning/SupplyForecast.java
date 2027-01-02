package ru.lastbahmut.client.planning;

import java.util.EnumMap;
import java.util.Map;
import ru.lastbahmut.economy.Depot.Item;
import ru.lastbahmut.economy.Depot.Recipe;
import ru.lastbahmut.economy.Logistics;
import ru.lastbahmut.logistics.Transport;

/** Preview only. It never credits a shipment or reserves staff. */
public final class SupplyForecast {
    private SupplyForecast() {}

    public record Batch(int batches,int output,Map<Item,Integer> inputs,int staffLeft,int firstSeconds) {}

    /** A zero batch limit means continuous production. Show just the next batch in that case. */
    public static Batch batch(Recipe recipe,int limit,int assigned,int reserve,int workers,
                              int seconds,int left,boolean reserved) {
        int count=Math.max(1,limit);
        var inputs=new EnumMap<Item,Integer>(Item.class);
        recipe.inputs().forEach((item,units)->inputs.put(item,units*(reserved?count-1:count)));
        int time=workers==0?0:workers==assigned?left:Math.ceilDiv(seconds*recipe.team,workers);
        return new Batch(count,recipe.quantity*count,Map.copyOf(inputs),reserve+assigned-workers,time);
    }

    /** The opening batch can use an accelerated cycle. Use a regular cycle for later batches. */
    public static int productionSeconds(Batch plan,Recipe recipe,int workers,int regularCycle) {
        if(workers<=0)return -1;
        return plan.firstSeconds()+Math.ceilDiv((plan.batches()-1)*recipe.team*regularCycle,workers);
    }

    /** Available stock only. Stretchers have priority and can reduce the actual cargo space. */
    public record Load(int boxes,int capacity,int stretchers,int minimumLeft,int crewLimit) {}
    public static Load load(Map<Item,Integer> available,int wagons,boolean heavy,int limit) {
        var type=heavy?Transport.HEAVY_WAGON:Transport.WAGON;
        int slots=Math.clamp(limit,0,type.slots());
        int seats=0;
        while(2*(seats+1)<=slots && type.fits(0,seats+1))seats++;
        int boxes=Logistics.slots(available);
        return new Load(boxes,slots*wagons,seats*wagons,Math.max(0,boxes-slots*wagons),
                wagons*((heavy?3:2)+(seats>0?1:0)));
    }
}
