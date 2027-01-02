package ru.lastbahmut.client.orders;

import java.util.List;
import java.util.Set;
import ru.lastbahmut.military.Army;

/** Use the shared rules of this build. Never offer an order that the army cannot execute. */
public record OrderCatalog(List<String> desk, List<String> ring) {
    private static final List<String> DESK = List.of(
            "follow", "hold", "assault", "retreat", "cover", "patrol", "shelter", "gather");
    private static final List<String> CLOCKWISE = List.of(
            "follow", "shelter", "hold", "cover", "assault", "retreat", "gather", "patrol");

    public static final OrderCatalog CURRENT = forRules(Army.ORDERS);

    public static OrderCatalog forRules(Set<String> supported) {
        return new OrderCatalog(DESK.stream().filter(supported::contains).toList(),
                CLOCKWISE.stream().filter(supported::contains).toList());
    }

    public static List<String> known() {return DESK;}
}
