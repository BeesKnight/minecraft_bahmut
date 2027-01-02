package ru.lastbahmut.campaign;

import com.google.gson.Gson;
import com.google.gson.JsonParser;
import java.util.List;
import org.junit.jupiter.api.Test;
import ru.lastbahmut.economy.Depot.Item;
import ru.lastbahmut.evacuation.Withdrawal;
import static org.junit.jupiter.api.Assertions.*;

class WagonTransferTest {
    private Campaign c=Campaign.start("long",1,3,4107);
    private final List<Campaign.Player> online=List.of(new Campaign.Player("a",500,100,true));
    private void run(int ticks) {
        while(ticks-->0)c.tick(online,List.of());
    }
    private String order(String who,String action) {
        return c.withdraw(who,("withdraw "+action).split(" "));
    }
    private Withdrawal.Panel panel() {
        return new Gson().fromJson(c.withdrawal().display(c.logistics(),c.ticks(),c.rescue()),Withdrawal.Panel.class);
    }
    private int convoy() {
        c.roster(List.of("a","b","c"));
        c.commanders("a","b");
        assertTrue(c.skipPreparation());
        run(20);
        int target=c.logistics().create(540,125,100);
        assertTrue(target>0);
        order("a","move 0 "+target+" 180 2 bridge 6 food");
        for(int i=0;i<1800 && c.withdrawal().wagons().getFirst().boxes()==0;i++)run(1);
        assertEquals(1,c.withdrawal().wagons().getFirst().boxes());
        order("a","send 1");
        run(120);
        order("a","send 2");
        var first=c.withdrawal().wagons().getFirst();
        c.withdrawal().impact(first.x(),first.z(),3,c.ticks(),t->{});
        run(20);
        return target;
    }

    @Test void incidentToDeputyOrderToWarehouseWithOneSavedPickup() {
        int target=convoy();
        var offer=panel().transfers().getFirst();
        var request=c.request("a");
        assertNotNull(request);
        assertEquals(FieldRequests.Kind.CART,request.kind());
        assertEquals(offer.incident(),request.source());
        assertTrue(request.action().contains("перегрузить"));
        assertTrue(order("c",offer.command()).contains("ведущий"));
        assertFalse(panel().transfers().getFirst().ordered());
        assertTrue(order("b",offer.command()).contains("заберёт"));
        assertFalse(order("a",offer.command()).contains("заберёт"));
        run(20);
        assertNull(c.request("a"));
        c=Campaign.load(c.save());
        c.commanders("a","b");
        assertTrue(panel().transfers().getFirst().ordered());
        assertFalse(order("b",offer.command()).contains("заберёт"));
        run(130);
        c=Campaign.load(c.save());
        c.commanders("b","a");
        assertFalse(order("a",offer.command()).contains("заберёт"));
        assertEquals(0,c.withdrawal().wagons().getFirst().boxes());
        assertEquals(5,c.withdrawal().wagons().getLast().boxes());
        run(950);
        assertEquals(150,c.logistics().store(target).goods().get(Item.FOOD));
        assertEquals(1,c.withdrawal().wagons().size());
        assertTrue(c.withdrawal().wagons().getFirst().broken());
    }

    @Test void saveCannotInventARemoteHandoffOrAnotherReceiver() {
        convoy();
        order("a",panel().transfers().getFirst().command());
        for(var field:List.of("work","incident","from","to")) {
            var json=JsonParser.parseString(c.save()).getAsJsonObject();
            var pickup=json.getAsJsonObject("withdrawal").getAsJsonObject("pickup");
            pickup.addProperty(field,field.equals("work")?1:99);
            assertThrows(IllegalArgumentException.class,()->Campaign.load(json.toString()),field);
        }
    }
}
