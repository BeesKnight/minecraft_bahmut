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
        while(ticks-->0) {
            var before = c.withdrawal().wagons();
            c.tick(online,List.of());
            var visible = c.withdrawal().wagons().stream().filter(w -> !w.staging()).toList();
            for (var cart : visible) {
                assertTrue(cart.y() > 0);
                assertTrue(cart.driverId() > 0);
                for (var previous : before) if (previous.tripId() == cart.tripId() && !previous.staging()) {
                    assertEquals(previous.driverId(), cart.driverId());
                    assertTrue(Math.hypot(previous.x() - cart.x(), previous.z() - cart.z()) <= .301);
                }
                for (var other : visible) if (cart.id() < other.id() && !other.relief()) {
                    assertTrue(Math.abs(cart.y() - other.y()) >= 2
                            || Math.hypot(cart.x() - other.x(), cart.z() - other.z()) >= 3);
                }
            }
        }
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
        var first=c.withdrawal().wagons().getFirst();
        c.withdrawal().impact(first.x(),first.z(),3,c.ticks(),t->{});
        for(int i=0;i<800 && c.withdrawal().wagons().getLast().boxes()<4;i++)run(1);
        assertEquals(4,c.withdrawal().wagons().getLast().boxes(), c.withdrawal().wagons().toString());
        order("a","send 2");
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
        for(int i=0;i<600 && c.withdrawal().wagons().getFirst().boxes()!=0;i++)run(1);
        c=Campaign.load(c.save());
        c.commanders("b","a");
        assertFalse(order("a",offer.command()).contains("заберёт"));
        assertEquals(0,c.withdrawal().wagons().getFirst().boxes());
        assertEquals(5,c.withdrawal().wagons().getLast().boxes());
        for(int i=0;i<4000 && c.withdrawal().wagons().stream().anyMatch(w->w.id()==2);i++)run(1);
        assertEquals(150,c.logistics().store(target).goods().get(Item.FOOD),c.withdrawal().wagons().toString());
        assertTrue(c.withdrawal().wagons().stream().noneMatch(w->w.id()==2));
        assertTrue(c.withdrawal().wagons().stream().noneMatch(w->w.boxes()>0));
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
