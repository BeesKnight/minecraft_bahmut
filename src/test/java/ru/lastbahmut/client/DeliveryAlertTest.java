package ru.lastbahmut.client;

import java.util.List;
import org.junit.jupiter.api.Test;
import ru.lastbahmut.economy.FirstDelivery.View;
import ru.lastbahmut.economy.FirstDelivery.Phase;
import static org.junit.jupiter.api.Assertions.*;
import static ru.lastbahmut.economy.Depot.Recipe.LUMBER;

class DeliveryAlertTest {
    private final FieldAlerts alerts=new FieldAlerts();
    private List<View> cart(long id,Phase phase) {
        return List.of(new View("sawmill",LUMBER,phase,502,600,id,3,0,124,""));
    }
    private String current(long now){return alerts.hint(null,null,null,now);}

    @Test void receiptAppearsOnceEvenWithAnOpenMapOrDanger() {
        var received=cart(10,Phase.RECEIVED);
        alerts.deliveries(cart(10,Phase.HAUL),received,100);
        assertEquals("Бой",alerts.hint("Бой",null,null,200));
        assertTrue(current(250).contains("+80 → склад №3"));
        alerts.deliveries(received,received,2000);
        assertNull(current(2150));
    }
    @Test void noHistoricalReceiptsOrLossForADifferentCart() {
        var lost=cart(7,Phase.LOST);
        alerts.deliveries(List.of(),lost,100);
        alerts.deliveries(cart(8,Phase.HAUL),lost,150);
        assertNull(current(200));
        alerts.deliveries(cart(7,Phase.HAUL),lost,250);
        assertTrue(current(300).contains("№7 · потерян"));
        assertFalse(current(300).contains("502"));
    }
}
