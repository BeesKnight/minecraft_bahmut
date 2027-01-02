package ru.lastbahmut.client.planning;

import java.util.Locale;
import ru.lastbahmut.client.ui.Texts;
import ru.lastbahmut.economy.Depot.Item;
import ru.lastbahmut.economy.Logistics;
import ru.lastbahmut.logistics.Transport;

public final class PlanText {
    private PlanText() {}
    public static String tr(String key,Object... values) {
        return Texts.get("plan."+key,values);
    }
    public static String name(Item item) { return tr("item."+item.name().toLowerCase(Locale.ROOT)); }
    public static String vehicle(Transport type) { return type==null?tr("auto"):tr("vehicle."+type.name().toLowerCase(Locale.ROOT)); }
    public static String title(Logistics.Shipment shipment) { return tr("shipment."+shipment.name().toLowerCase(Locale.ROOT)); }
}
