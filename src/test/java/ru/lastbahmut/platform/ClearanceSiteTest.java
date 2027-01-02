package ru.lastbahmut.platform;

import java.util.ArrayList;
import org.junit.jupiter.api.Test;
import ru.lastbahmut.campaign.Campaign;
import ru.lastbahmut.economy.Depot.Item;
import ru.lastbahmut.maps.BattleMap;
import ru.lastbahmut.maps.MapPlan;
import ru.lastbahmut.maps.debris.Debris;
import ru.lastbahmut.simulation.Navigation;
import static org.junit.jupiter.api.Assertions.*;

final class ClearanceSiteTest {
    @Test void eachBlockCanBeWorkedFromAnAdjacentSupportAfterRemovingThePreviousOne() {
        var map=BattleMap.load("long");
        var nav=new Navigation(map);
        for(var d:MapPlan.forMap(map).debris()) {
            var removed=new ArrayList<MapPlan.Change>();
            for(int i=0;i<d.blocks().size();i++) {
                var rest=d.slice(i,d.blocks().size());
                var p=ClearanceSite.stand(rest,nav,(x,z)->true);
                assertNotNull(p,rest::toString);
                assertTrue(rest.blocks().stream().noneMatch(c->c.x()==p.x() && c.z()==p.z()));
                var c=rest.blocks().getFirst();
                assertEquals(c.tile(),nav.tileAt(c.x(),c.y(),c.z()));
                assertTrue(Math.abs(p.x()-c.x())+Math.abs(p.z()-c.z())<=2);
                removed.add(new MapPlan.Change(c.x(),c.y(),c.z(),MapPlan.Tile.AIR));
                nav.changes("debris",java.util.List.copyOf(removed));
                assertEquals(MapPlan.Tile.AIR,nav.tileAt(c.x(),c.y(),c.z()));
            }
            assertNull(ClearanceSite.stand(d,nav,(x,z)->false));
        }
    }

    @Test void actualCampaignLedgerPersistsAllThreeResources() {
        var campaign=Campaign.start("long",1,3,4107);
        var stores=campaign.logistics();
        var before=stores.available(0);
        for(var kind:Debris.Kind.values())assertTrue(ClearanceSite.deposit(stores,kind.materials));
        var after=Campaign.load(campaign.save()).logistics().available(0);
        assertEquals(before.get(Item.TIMBER)+10,after.get(Item.TIMBER));
        assertEquals(before.get(Item.IRON)+3,after.get(Item.IRON));
        assertEquals(before.get(Item.STONE)+6,after.get(Item.STONE));
    }
}
