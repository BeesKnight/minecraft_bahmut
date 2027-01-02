package ru.lastbahmut.client.desk;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import ru.lastbahmut.military.CommandPlan;
import static org.junit.jupiter.api.Assertions.*;

class DeskOrdersTest {
    private static CommandPlan.View view(boolean mobile) {
        var step=new CommandPlan.Stage(2,"hold",5,6,CommandPlan.Gate.ARRIVAL);
        return new CommandPlan.View(CommandPlan.Formation.LINE,false,4,List.of(step),"",false,List.of(),
                1,false,"A","A",false,false,false,mobile,"hold",5,5);
    }

    @Test void boxFreezesOnlyOwnedMobileIdsAndCountsTheirQueuesOnce() {
        var owned=List.of(1L,2L,3L);
        var views=Map.of(1L,view(true),2L,view(false),3L,view(true),4L,view(true));
        var selection=DeskOrders.group(List.of(3L,4L,1L,2L,1L),owned,views);
        assertEquals("mobile:3,1",selection.selection());
        assertEquals(2,selection.stages());
        for(String order:ru.lastbahmut.military.Army.ORDERS)assertTrue(selection.replaces(order));
        assertTrue(selection.replaces("clear"));
        assertFalse(selection.replaces("signal"));
        assertFalse(selection.replaces("add_ARRIVAL_assault"));
    }

    @Test void groupCannotSilentlyShrinkOrRedirectAfterLossOfMobility() {
        var views=Map.of(1L,view(true),2L,view(false));
        var selection=DeskOrders.capture(List.of(1L,2L),true,views);
        assertTrue(selection.ids().isEmpty());
        assertThrows(IllegalStateException.class,selection::selection);
        assertTrue(DeskOrders.capture(List.of(3L),false,views).ids().isEmpty());
        assertEquals("2",DeskOrders.capture(List.of(2L),false,views).selection());
    }
}
