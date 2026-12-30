package ru.lastbahmut.economy;

import org.junit.jupiter.api.Test;
import ru.lastbahmut.campaign.Campaign.Player;
import ru.lastbahmut.campaign.Profile;
import ru.lastbahmut.front.Front;
import ru.lastbahmut.maps.BattleMap;
import ru.lastbahmut.military.Army;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class TrophiesTest {
    private final BattleMap map = BattleMap.load("blitz");
    private final Front front = new Front(true,330);
    private final Convoys traffic = new Convoys(6);
    private final Depot depot = new Depot(Profile.BLITZ,6,1);
    private final Army army = new Army();
    private final List<Player> engineer = List.of(new Player("alex",258,300,true));
    private long time;

    TrophiesTest() {
        for (var p : map.flags()) front.addFlag(p.x(),p.z(),p.z()<200 ? 1 : p.z()>=400 ? -1 : 0);
        front.supply();
        traffic.attach(front,true);
    }

    private void stay(boolean human,int duration) {
        for (int i=0;i<duration;i++) {
            front.present(258,300,human,true);
            front.advance(++time,ignored -> {});
            traffic.trophies().advance(front,map,traffic,army,human ? engineer : List.of(), ignored -> {});
            traffic.tick(time,map,depot,army,6,s -> true,ignored -> {});
        }
    }

    @Test void contestedPickupReturnsEmptyAndRecaptureNeverRefillsAnEmptyCache() {
        var site = traffic.trophies();
        int materials = depot.get(Depot.Item.MATERIAL);
        stay(true,1300);
        site.inspect(front,"alex",258,300);
        stay(true,300);
        site.salvage(front,map,depot,traffic,258,300);
        stay(false,1800);
        assertEquals(0,traffic.active());
        assertEquals(materials,depot.get(Depot.Item.MATERIAL));
        stay(true,1300);
        site.inspect(front,"alex",258,300);
        stay(true,300);
        site.salvage(front,map,depot,traffic,258,300);
        stay(true,910);
        stay(false,1300);
        assertEquals(materials + 50,depot.get(Depot.Item.MATERIAL));
        stay(true,1300);
        site.inspect(front,"alex",258,300);
        stay(true,300);
        assertEquals("Площадка пуста",site.status(front,258,300));
        traffic.validate(map,depot,true);
    }

    @Test void enemyGarrisonAlsoHasToInspectAndTransportTheLoad() {
        army.form(Army.ENEMY,4,258,300,true);
        int stock = traffic.weapons();
        stay(false,1300+298);
        assertEquals(0,traffic.active());
        stay(false,2);
        assertEquals(1,traffic.active());
        assertFalse(traffic.view().getFirst().human());
        assertEquals(stock,traffic.weapons());
        stay(false,1900);
        assertEquals(stock+5,traffic.weapons());
        assertEquals(0,traffic.active());
    }
}
