package ru.lastbahmut.engineering;

import com.google.gson.Gson;
import java.util.ArrayList;
import java.util.Map;
import org.junit.jupiter.api.Test;
import ru.lastbahmut.campaign.Campaign;
import ru.lastbahmut.economy.Depot.Item;
import ru.lastbahmut.maps.BattleMap;
import static org.junit.jupiter.api.Assertions.*;

final class RoadDeliveryTest {
    private static final Gson JSON=new Gson();

    @Test void winterHollowUsesOnePhysicalLoadEvenWhenTheServerRestartsAndAnotherOrderIsCancelled() {
        var map=BattleMap.load("long");
        var target=map.point("hollowWest");
        var bed=map.point("hollowBed");
        var campaign=Campaign.start("long",1,3,101);
        var stock=new ConstructionStock();
        var wagon=new ConstructionWagon();
        var orders=new ArrayList<WorkOrder>();
        var source=campaign.logistics().store(0);
        int stockBefore=campaign.materials();
        assertTrue(campaign.logistics().reserve(0,Map.of(Item.MATERIAL,6)));
        for(int i=1;i<=2;i++)orders.add(WorkOrder.section(i,i,bed.x()+i*4,bed.z(),180,1,3,"builder",
                0,source.x(),source.z()));
        boolean restored=false;
        int expected=-1,actual=-1;
        for(int tick=0;tick<6000 && orders.getFirst().delivery!=null;tick++) {
            var nav=campaign.navigation();
            nav.advance();
            wagon.tick(nav,orders,j->fail("Road delivery looked up a building"),j->true,j->true,true);
            if(restored && expected<0 && wagon.ticksLeft()>0 && Double.isFinite(wagon.ticksLeft()))
                expected=tick+(int)Math.ceil(wagon.ticksLeft())+16; // mandatory unloading time
            if(orders.getFirst().delivery==null)actual=tick;
            for(var job:orders)if(wagon.carries(job.id))
                assertTrue(ConstructionStock.issue(campaign.logistics(),job,job.unloaded+wagon.amount(job.id)));
            if(!restored && Math.abs(wagon.z()-bed.z())<3 && wagon.y()<target.y() && wagon.load()==6) {
                // Restart on the descent, where using a flat ground-level route would strand cargo.
                double savedY=wagon.y();
                campaign=Campaign.load(campaign.save());
                wagon=JSON.fromJson(JSON.toJson(wagon),ConstructionWagon.class);
                orders.replaceAll(j->JSON.fromJson(JSON.toJson(j),WorkOrder.class));
                stock.validate(campaign.logistics(),map,orders);
                wagon.validate(map,orders,1);
                assertEquals(savedY,wagon.y());
                var cancelled=orders.removeLast();
                wagon.cancel(cancelled.id);
                assertEquals(new ConstructionStock.Balance(0,3,0),
                        stock.cancel(campaign.logistics(),cancelled,0,0,0,wagon.x(),wagon.y(),wagon.z()));
                assertEquals(wagon.y(),stock.returns().getFirst().y());
                assertEquals(3,wagon.load());
                assertEquals(stockBefore-6,campaign.materials());
                restored=true;
            }
        }
        assertTrue(restored,wagon.status()+" at "+wagon.x()+" / "+wagon.z());
        assertNull(orders.getFirst().delivery,wagon.status()+" at "+wagon.x()+" / "+wagon.z());
        assertTrue(expected>0);
        assertEquals(expected,actual,1.0);
        assertEquals(3,orders.getFirst().unloaded);
        assertEquals(3,orders.getFirst().issued);
        assertEquals(wagon.x(),orders.getFirst().dropX);
        assertEquals(wagon.y(),orders.getFirst().dropY);
        assertEquals(wagon.z(),orders.getFirst().dropZ);
        assertEquals(map.feet((int)wagon.x(),(int)wagon.z()),wagon.y());
        assertEquals(bed.y(),wagon.y(),"The delivery must reach the bottom, not stop above the cutting");
        assertTrue(Math.hypot(wagon.x()-orders.getFirst().road.x(),wagon.z()-target.z())<14);
        assertFalse(wagon.running());
        for(int i=0;i<3500 && !stock.returns().isEmpty();i++){
            campaign.navigation().advance();
            stock.tick(campaign.logistics(),campaign.navigation(),ignored->{});
        }
        assertTrue(stock.returns().isEmpty(),stock.returns()::toString);
        assertEquals(stockBefore-3,campaign.materials());
    }

    @Test void partialUnloadCannotBeDuplicatedAcrossRestart() {
        var order=WorkOrder.section(8,3,548,460,160,1,3,"builder",0,500,100);
        int y=BattleMap.load("long").feet(541,454);
        order.unload(2,541.5,y,454.5);
        var copy=JSON.fromJson(JSON.toJson(order),WorkOrder.class);
        assertEquals(2,copy.unloaded);
        assertEquals(3,copy.road.order());
        assertEquals(541.5,copy.dropX);
        assertEquals(y,copy.dropY);
        assertThrows(IllegalStateException.class,()->copy.unload(1,541.5,y+.5,454.5));
        assertThrows(IllegalStateException.class,()->copy.unload(2,541.5,y,454.5));
        assertEquals(2,copy.unloaded);
        copy.unload(1,541.5,y,454.5);
        assertNull(copy.delivery);
        assertThrows(IllegalStateException.class,()->copy.unload(1,541.5,y,454.5));
        assertEquals(3,copy.unloaded);
    }

    @Test void carrierCannotPickUpAParcelDirectlyAboveOrBelow() {
        var nav=new ru.lastbahmut.simulation.Navigation(BattleMap.load("long"));
        var home=nav.map().spawn(true);
        var parcel=new MaterialDelivery(0,home.x(),home.z());
        var result=parcel.step(nav,0,home.x()+.5,home.y()+4,home.z()+.5,
                home.x()+8,home.y(),home.z(),true);
        assertFalse(result.loaded());
        assertFalse(parcel.picked());
        assertEquals(-1,parcel.carrier());
    }
}
