package ru.lastbahmut.economy;

import java.util.List;
import java.util.Map;
import ru.lastbahmut.economy.Depot.Item;

/** Bounded, read-only snapshot for an enrolled player's command desk. */
public record SupplyView(boolean manager,boolean commander,String quartermaster,List<String> roster,
                         List<Balance> stores,List<Freight.OrderView> orders,List<Freight.TripView> trips,
                         List<Depot.Shift> production,int players,Logistics.Shipment shipment,
                         Map<Item,Integer> goods,boolean bonus,int reserve,String vehicle,
                         List<ProductionPlan.Step> materials,Freight.Policy policy,
                         RearPlanner.Mode mode,List<RearPlanner.Quote> goals) {
    public record Balance(int id,int x,int z,int slots,int used,String status,Map<Item,Integer> available,
                          Map<Item,Integer> incoming,Map<Item,Integer> held,int wagons) {}
}
