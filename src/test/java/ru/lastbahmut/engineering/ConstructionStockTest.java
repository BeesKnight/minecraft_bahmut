package ru.lastbahmut.engineering;

import com.google.gson.Gson;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import ru.lastbahmut.campaign.Campaign;
import ru.lastbahmut.economy.Depot.Item;
import ru.lastbahmut.maps.BattleMap;
import static org.junit.jupiter.api.Assertions.*;

class ConstructionStockTest {
    private final BattleMap map=BattleMap.load("long");
    private Campaign c=Campaign.start("long",1,6,42);
    private ConstructionStock stock=new ConstructionStock();
    private WorkOrder job=new WorkOrder(1,0,200,3,44,"chief");
    private final int before=c.materials();
    private int steel;

    private void approve() {
        var l=c.logistics();
        assertTrue(l.deposit(0,Map.of(Item.REINFORCED,6)));
        steel=l.available(0).get(Item.REINFORCED);
        assertTrue(l.reserve(0,Map.of(Item.MATERIAL,44,Item.REINFORCED,6)));
        job.steel=6;
        var bay=l.store(0);
        job.prepaid(0,bay.x(),bay.z());
        assertEquals(before-44,c.materials());
        assertEquals(before,l.store(0).goods().get(Item.MATERIAL));
    }

    private void reload() {
        var codec=new Gson();
        c=Campaign.load(c.save());
        job=codec.fromJson(codec.toJson(job),WorkOrder.class);
        stock=codec.fromJson(codec.toJson(stock),ConstructionStock.class);
        stock.validate(c.logistics(),map,job.source<0?List.of():List.of(job));
    }

    private ConstructionStock.Balance cancel() {
        return stock.cancel(c.logistics(),job,500.5,map.feet(500,220),220.5,500.5,map.feet(500,185),185.5);
    }

    private void returned(int trips) {
        var messages=new ArrayList<String>();
        for(int i=0;i<2400;i++) {
            c.navigation().advance();
            stock.tick(c.logistics(),c.navigation(),messages::add);
        }
        assertEquals(trips,messages.size(),stock.returns()::toString);
        assertTrue(stock.returns().isEmpty());
        assertEquals(steel,c.logistics().available(0).get(Item.REINFORCED));
        reload();
    }

    @Test void issueWillNotSpendUnreservedGoodsWhenPartOfTheBillIsMissing() {
        approve();
        var l=c.logistics();
        l.release(0,Map.of(Item.REINFORCED,1));
        var held=l.available(0);
        var goods=l.store(0).goods();
        assertFalse(ConstructionStock.issue(l,job,50));
        assertEquals(0,job.issued);
        assertEquals(held,l.available(0));
        assertEquals(goods,l.store(0).goods());
        assertTrue(l.reserve(0,Map.of(Item.REINFORCED,1)));
        assertTrue(ConstructionStock.issue(l,job,50));
        assertEquals(50,job.issued);
    }

    @Test void bothReturnTripsRememberTheirOwnHeightAfterLoading() {
        approve();
        assertTrue(ConstructionStock.issue(c.logistics(),job,50));
        job.unloaded=40;
        var low=map.point("hollowBed");
        var high=map.point("hollowWest");
        assertNotEquals(low.y(),high.y());
        stock.cancel(c.logistics(),job,low.x()+.5,low.y(),low.z()+.5,high.x()+.5,high.y(),high.z()+.5);
        reload();
        assertEquals(low.y(),stock.returns().getFirst().y());
        assertEquals(high.y(),stock.returns().getLast().y());
    }

    @Test void cancellingBeforePickupReleasesTheWholeBillWithoutTransport() {
        approve();
        reload();
        assertEquals(new ConstructionStock.Balance(50,0,0),cancel());
        assertEquals(new ConstructionStock.Balance(0,0,0),cancel());
        returned(0);
        assertEquals(before,c.materials());
    }

    @Test void onlyUnissuedMaterialsAreImmediatelyAvailableAndCargoSurvivesReload() {
        approve();
        assertTrue(ConstructionStock.issue(c.logistics(),job,40));
        assertTrue(ConstructionStock.issue(c.logistics(),job,40));
        assertFalse(ConstructionStock.issue(c.logistics(),job,51));
        assertEquals(before-40,c.logistics().store(0).goods().get(Item.MATERIAL));
        reload();
        assertEquals(new ConstructionStock.Balance(10,40,0),cancel());
        reload();
        assertEquals(before-40,c.materials());
        assertTrue(c.logistics().close(0,1));
        var pending=stock.returns();
        stock.tick(c.logistics(),c.navigation(),text->fail());
        assertEquals(pending,stock.returns());
        assertTrue(c.logistics().reopen(0));
        returned(1);
        assertEquals(before,c.materials());
    }

    @Test void partiallyBuiltSectionReturnsUnusedMaterialFromBothSiteAndWagonExactlyOnce() {
        approve();
        assertTrue(ConstructionStock.issue(c.logistics(),job,40));
        job.unloaded=40;
        job.remaining=job.total/2;
        assertTrue(ConstructionStock.issue(c.logistics(),job,50));
        reload();
        assertEquals(new ConstructionStock.Balance(0,25,25),cancel());
        assertEquals(before-44,c.materials());
        assertEquals(steel-6,c.logistics().available(0).get(Item.REINFORCED));
        reload();
        assertEquals(2,stock.returns().size());
        returned(2);
        assertEquals(before-25,c.materials());
    }
}
