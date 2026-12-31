package ru.lastbahmut.economy;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import org.junit.jupiter.api.Test;
import ru.lastbahmut.campaign.Campaign;
import ru.lastbahmut.campaign.Profile;
import ru.lastbahmut.economy.Depot.Recipe;
import ru.lastbahmut.maps.BattleMap;
import ru.lastbahmut.maps.MapPlan;
import ru.lastbahmut.maps.Workstations;
import ru.lastbahmut.military.Army;

class FacilityBookTest {
    private final BattleMap map=BattleMap.load("long");

    @Test void furnaceActionsRespectManagerOwnershipSiteAndSavedShift() {
        var c=Campaign.start("long",1,6,42);
        var oven=Workstations.all(map).stream().filter(s->s.id().equals("workshop") && s.tile()==MapPlan.Tile.BLAST_FURNACE)
                .findFirst().orElseThrow();
        assertEquals(oven,Workstations.at(map,oven.x(),oven.y(),oven.z()));
        assertTrue(Workstations.hint("long",oven.x(),oven.y(),oven.z()).contains("кузница"));
        assertTrue(Workstations.hint("long",oven.x(),oven.y()+5,oven.z()).isEmpty());
        assertTrue(FacilityBook.book(c,map,"workshop",false).stream().allMatch(row->!row.lock().isBlank()));
        var rows=FacilityBook.book(c,map,"workshop",true);
        assertTrue(rows.stream().anyMatch(row->row.id().equals("SMELTER")));
        int before=c.reserve();
        FacilityBook.order(c,map,"workshop",false,"SMITH",4,0,1,1);
        FacilityBook.order(c,map,"foundry",true,"SMITH",4,0,1,1);
        FacilityBook.order(c,map,"workshop",true,"FARM",4,0,1,1);
        FacilityBook.order(c,map,"workshop",true,"SMITH",5,0,1,1);
        assertEquals(before,c.reserve());
        FacilityBook.order(c,map,"workshop",true,"SMITH",4,0,1,1);
        assertEquals(before-4,c.reserve());
        var restored=Campaign.load(c.save());
        var shift=FacilityBook.book(restored,map,"workshop",true).stream().filter(r->r.id().equals("SMITH")).findFirst().orElseThrow();
        assertEquals(4,shift.batch().workers());
        assertEquals(1,shift.batch().priority());
        assertEquals(1,shift.batch().orders());
    }

    @Test void transferredShiftUsesTheNewSupplyLineAndPhysicalCollectionPoint() {
        var d=new Depot(Profile.LONG,6,1);
        var convoys=new Convoys(6);
        var l=convoys.logistics(map,d);
        assertTrue(l.productionAt("farmEast",Recipe.FARM,6,0,1,3));
        for(int i=0;i<600;i++)d.second(0,"farm"::equals,true);
        assertFalse(d.waiting(Recipe.FARM));
        for(int i=0;i<600;i++)d.second(0,"farmEast"::equals,true);
        assertTrue(d.waiting(Recipe.FARM));
        assertFalse(l.productionAt("farm",Recipe.FARM,6,0,1,3));
        var army=new Army();
        convoys.dispatch(map,d,army,"farmEast"::equals);
        var stop=map.point("farmEast");
        double closest=Double.POSITIVE_INFINITY;
        int pickup=ConvoysTest.lightTrip(map.spawn(true).distance(stop));
        for(int i=1;i<=pickup && d.waiting(Recipe.FARM);i++) {
            convoys.tick(i,map,d,army,6,"farmEast"::equals,t->{});
            for(var trip:convoys.view())if(trip.human())closest=Math.min(closest,Math.hypot(trip.x()-stop.x(),trip.z()-stop.z()));
        }
        assertTrue(closest<3);
        assertFalse(d.waiting(Recipe.FARM));
        assertEquals("farmEast",l.location(Recipe.FARM));
    }

    @Test void everyProfileOffersOnlyValidSecondaryShops() {
        for(var id:List.of("blitz","normal","long")) {
            var map=BattleMap.load(id);
            for(Recipe r:Recipe.values())assertTrue(Workstations.all(map).stream().anyMatch(s->Logistics.produces(map,s.id(),r)));
            assertFalse(Logistics.produces(map,"hospital",Recipe.SMITH));
        }
    }
}
