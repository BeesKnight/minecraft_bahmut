package ru.lastbahmut.client.interactions;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import ru.lastbahmut.military.Army;
import ru.lastbahmut.military.CommandPlan;
import static org.junit.jupiter.api.Assertions.*;

class SquadFocusTest {
    @Test void renamedOrReplacedEntityAndRevokedCommandCannotSelectSomeOtherSquad() {
        var army=new Army();
        var squad=army.form("hero",4,200,120,true);
        var entity=UUID.randomUUID();
        var map=new SquadFocus(Map.of(entity,squad.id),100);
        var owned=List.of(squad.id);
        var plans=CommandPlan.views(army,"hero",0);
        assertEquals(squad.id,map.resolve(entity,owned,plans,110));
        assertEquals(0,map.resolve(UUID.randomUUID(),owned,plans,110));
        assertEquals(0,map.resolve(entity,List.of(),plans,110));
        assertEquals(0,map.resolve(entity,owned,Map.of(),110));
        assertEquals(0,map.resolve(entity,owned,plans,2101));
    }
}
