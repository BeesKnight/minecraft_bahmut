package ru.lastbahmut.client;

import java.util.List;
import org.junit.jupiter.api.Test;
import ru.lastbahmut.economy.FirstDelivery.View;
import ru.lastbahmut.economy.FirstDelivery.Phase;
import static org.junit.jupiter.api.Assertions.*;
import static ru.lastbahmut.economy.Depot.Recipe.LUMBER;

class DeliveryAlertTest {
    private final FieldAlerts alerts=new FieldAlerts((key,args)->key+java.util.Arrays.toString(args));
    private List<View> cart(long id,Phase phase) {
        return List.of(new View("sawmill",LUMBER,phase,502,600,id,3,0,124,""));
    }
    private String current(long now){return alerts.hint(null,null,null,now);}

    @Test void receiptAppearsOnceEvenWithAnOpenMapOrDanger() {
        var received=cart(10,Phase.RECEIVED);
        alerts.deliveries(cart(10,Phase.HAUL),received,100);
        assertEquals("Бой",alerts.hint("Бой",null,null,200));
        assertEquals("hud.delivery.arrived[10, hud.delivery.timber[], 80, 3]", current(250));
        alerts.deliveries(received,received,2000);
        assertNull(current(2150));
    }
    @Test void noHistoricalReceiptsOrLossForADifferentCart() {
        var lost=cart(7,Phase.LOST);
        alerts.deliveries(List.of(),lost,100);
        alerts.deliveries(cart(8,Phase.HAUL),lost,150);
        assertNull(current(200));
        alerts.deliveries(cart(7,Phase.HAUL),lost,250);
        assertEquals("hud.delivery.lost[7, hud.delivery.timber[]]", current(300));
        assertFalse(current(300).contains("502"));
    }

    @Test void receiptRendersInCurrentLanguageAndReplayCannotExtendIt() {
        var language=new StringBuilder("ru");
        var notifications=new FieldAlerts((key,args)->language+"."+key);
        notifications.deliveries(cart(17,Phase.HAUL),cart(17,Phase.RECEIVED),100);
        assertEquals("ru.hud.delivery.arrived",notifications.hint(null,null,null,101));
        language.replace(0,2,"en");
        notifications.deliveries(cart(17,Phase.HAUL),cart(17,Phase.RECEIVED),1900);
        assertEquals("en.hud.delivery.arrived",notifications.hint(null,null,null,1901));
        assertNull(notifications.hint(null,null,null,2100));
    }
}
