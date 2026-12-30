package ru.lastbahmut.economy;

import org.junit.jupiter.api.Test;
import ru.lastbahmut.campaign.Profile;
import static org.junit.jupiter.api.Assertions.*;
import static ru.lastbahmut.economy.Depot.Item.*;

class DepotTest {
    @Test void sixHourReserveCountsActiveTimeAndElevenDeliveriesBeforeSixHours() {
        var d = new Depot(Profile.LONG, 6, 1);
        d.assign("farm",6);
        d.assign("mill",3);
        d.assign("bakery",3);
        for (int i=1;i<=21600;i++) {
            d.second(88, sector -> true);
            if (i%1800 == 0 && i < 21600) d.deliver(6);
        }
        assertEquals(2400,d.consumed());
        assertEquals(11,d.delivered());
        assertEquals(300-12+55,d.reserve());
        d.validate();
    }

    @Test void noDoubleChargeAndFoodRateMatchesOneWorkingHour() {
        var d = new Depot(Profile.LONG,6,1);
        d.assign("coal",6);
        d.assign("farm",6);
        d.assign("mill",3);
        d.assign("bakery",3);
        for (int i = 0;i<1200;i++) d.second(0, sector -> true);
        int food = d.get(FOOD);
        long eaten = d.consumed();
        for (int i = 0;i<3600;i++) d.second(0, sector -> true);
        assertEquals(480,d.get(FOOD)-food+d.consumed()-eaten);
        int timber = d.get(TIMBER), output = d.get(MATERIAL);
        d.assign("workshop",2);
        for (int i=0;i<300;i++) d.second(0, sector -> true);
        d.assign("workshop",0);
        for (int i=0;i<300;i++) d.second(0, sector -> true);
        d.assign("workshop",2);
        for (int i=0;i<900;i++) d.second(0, sector -> true);
        assertEquals(timber-40,d.get(TIMBER));
        assertEquals(output+40,d.get(MATERIAL));
    }

    @Test void embargoStopsProductionAndDepositsDoNotRefill() {
        var d = new Depot(Profile.LONG,6,1);
        d.assign("quarry",6);
        int stone = d.get(STONE);
        for (int i=0; i<601; i++) d.second(0, sector -> false);
        assertEquals(stone,d.get(STONE));
        for (int i=0; i<600*51; i++) d.second(0, sector -> true);
        assertEquals(stone+6000,d.get(STONE));
        assertFalse(d.spend(STONE,-1));
        assertFalse(d.enlist(295,true));
        assertEquals(294,d.reserve());
        assertEquals(300,d.get(KIT));
    }
}
