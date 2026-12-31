package ru.lastbahmut.economy;

import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import ru.lastbahmut.campaign.Profile;
import ru.lastbahmut.maps.BattleMap;
import ru.lastbahmut.military.Army;
import static org.junit.jupiter.api.Assertions.*;
import static ru.lastbahmut.economy.ConvoysTest.lightTrip;

class EnemySupplyTest {
    private final BattleMap map = BattleMap.load("long");
    private final Depot depot = new Depot(Profile.LONG,6,1);
    private final Army army = new Army();
    private final Convoys traffic = new Convoys(6);
    private final BattleMap.Point enemy=map.spawn(false);
    private int time;

    private void run(int ticks) {
        for (int i=0;i<ticks;i++) traffic.tick(++time,map,depot,army,6,s -> true,m -> {});
    }

    @Test void supplyCoversTheLastFighterWithoutNegativeStocks() {
        for (int size=1;size<=16;size++) {
            var t = new Convoys(6);
            int expected = t.available(500);
            while (t.available(500)>0) {
                int count = Math.min(t.available(500),size);
                t.muster(army,count,enemy.x(),enemy.z(),false,true);
                expected -= count;
                assertTrue(t.available(500) <= expected); // some kits can also be issued to undead archers
                expected = t.available(500);
                t.validate(map,depot,true);
            }
            assertThrows(IllegalArgumentException.class, () -> t.muster(army,1,enemy.x(),enemy.z(),false,true));
        }
    }

    @Test void depletedFoundryLeavesOnlyUnarmedUndeadAndTheSiegeWorkshopControlsSpecialists() {
        traffic.mobilize(40);
        traffic.muster(army,8,enemy.x(),enemy.z(),false,true);
        assertTrue(army.fighters().stream().allMatch(f -> f.role.equals("infantry")));
        var supplied = new Convoys(6);
        int stock = supplied.shells();
        supplied.muster(army,16,enemy.x(),enemy.z(),false,false);
        assertTrue(army.fighters().stream().noneMatch(Army.Fighter::siege));
        assertEquals(stock,supplied.shells());
        supplied.muster(army,16,enemy.x(),enemy.z(),false,true);
        assertEquals(stock-4,supplied.shells());
        var roles = army.fighters().stream().map(f -> f.role).collect(Collectors.toSet());
        assertTrue(roles.containsAll(Set.of("spider","witch","sapper","ravager","vindicator","archer","pillager")));
    }

    @Test void aLostShellWagonNeverRefillsAnEmptyArsenal() {
        assertTrue(traffic.issueShells(traffic.shells()));
        traffic.support(map,6,1,site -> site.equals("siege"));
        assertEquals(1,traffic.active());
        traffic.destroy(traffic.view().getFirst().id(),depot,m -> {});
        int travel=lightTrip(enemy.distance(map.point("siege")));
        run(travel);
        assertEquals(0,traffic.shells());
        traffic.support(map,6,1,site -> true);
        assertEquals(2,traffic.active());
        run(Math.max(travel,lightTrip(enemy.distance(map.point("camp")))));
        assertEquals(8,traffic.shells());
        assertEquals(0,traffic.active());
    }

    @Test void interceptedShellsReachTheMagazineAsShellsAndCanBeIssuedOnlyOnce() {
        int shells=depot.get(Depot.Item.SHELLS),iron=depot.get(Depot.Item.IRON);
        assertTrue(traffic.issueShells(traffic.shells()));
        traffic.support(map,6,1,site -> site.equals("siege"));
        var wagon=traffic.view().getFirst();
        assertEquals(2,wagon.boxes()); // Eight shells occupy a full crate and a partial one.
        traffic.destroy(wagon.id(),depot,m -> {});
        var remains=traffic.wrecks().getFirst();
        assertEquals(1,remains.boxes());
        assertTrue(remains.cargo().contains("снаряды × 4"));
        traffic.recover(map,depot,remains.x(),remains.z());
        traffic.recover(map,depot,remains.x(),remains.z());
        assertEquals(1,traffic.active());
        int oneWay=lightTrip(map.spawn(true).distance(map.point("siege")));
        run(oneWay+2*Profile.SECOND);
        assertTrue(traffic.wrecks().isEmpty());
        assertEquals(1,traffic.active());
        assertEquals(shells,depot.get(Depot.Item.SHELLS));
        run(oneWay);
        assertTrue(traffic.wrecks().isEmpty());
        assertEquals(0,traffic.active());
        assertEquals(0,traffic.shells());
        assertEquals(iron,depot.get(Depot.Item.IRON));
        assertEquals(shells+4,depot.get(Depot.Item.SHELLS));
        var at=map.spawn(true);
        var stores=traffic.logistics(map,depot);
        assertTrue(stores.takeNear(at.x(),at.z(),Depot.Item.SHELLS,shells+4,24));
        assertFalse(stores.takeNear(at.x(),at.z(),Depot.Item.SHELLS,1,24));
        traffic.validate(map,depot,true);
    }

    @Test void reinforcedMaterialNeedsBothInputsAndTenMinutesAtFullStrength() {
        int basic=depot.get(Depot.Item.MATERIAL),iron=depot.get(Depot.Item.IRON);
        int reinforced=depot.get(Depot.Item.REINFORCED);
        depot.assign("reinforced",4);
        for (int i=1;i<600;i++) depot.second(0,site -> true,true);
        assertEquals(basic-20,depot.get(Depot.Item.MATERIAL));
        assertEquals(iron-10,depot.get(Depot.Item.IRON));
        assertEquals(reinforced,depot.get(Depot.Item.REINFORCED));
        depot.second(0,site -> true,true);
        assertEquals(reinforced+10,depot.get(Depot.Item.REINFORCED));
    }

    @Test void cratersSlowAConvoyButDoNotDuplicateTheShipment() {
        traffic.reinforcement(map,6);
        traffic.craters((x,z) -> true);
        int regular=lightTrip(map.spawn(true).z()-3);
        run(regular);
        assertEquals(0,depot.delivered());
        assertEquals(1,traffic.active());
        run(2*regular);
        assertEquals(1,depot.delivered());
        assertEquals(0,traffic.active());
    }

    @Test void controlAndSupplyAreRequiredForRepairAndCargoCannotBeCreditedTwice() {
        var industry = new EnemyIndustry();
        var forge = map.point("foundry");
        industry.hit(map,forge.x(),forge.z(),20,6);
        assertFalse(industry.running("foundry"));
        assertTrue(industry.running("necropolis"));
        for (int i=0;i<200;i++) industry.second(s -> false);
        assertFalse(industry.running("foundry"));
        for (int i=0;i<120;i++) industry.second(s -> true);
        assertTrue(industry.running("foundry"));
        int stock = traffic.weapons();
        traffic.industrial(map,6,1,s -> s.equals("foundry"));
        traffic.receiving(false);
        run(lightTrip(enemy.distance(forge)));
        assertEquals(stock,traffic.weapons());
        assertEquals(1,traffic.active());
        var waiting=traffic.view().getFirst();
        assertEquals(enemy.x(),waiting.x(),0);
        assertEquals(enemy.z(),waiting.z(),0);
        traffic.receiving(true);
        run(20);
        assertEquals(stock+16,traffic.weapons());
        assertEquals(0,traffic.active());
    }
}
