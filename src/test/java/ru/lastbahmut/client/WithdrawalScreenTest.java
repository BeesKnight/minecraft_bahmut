package ru.lastbahmut.client;

import java.util.List;
import org.junit.jupiter.api.Test;
import ru.lastbahmut.economy.Depot.Item;
import ru.lastbahmut.evacuation.Withdrawal.Draft;
import static org.junit.jupiter.api.Assertions.*;

class WithdrawalScreenTest {
    @Test void editIsScopedByMatchMemberAndSourceId() {
        var memory=new WithdrawalMemory();
        var edit=new Draft(27,0,180,2,false,12,Item.FOOD,76,290,49,true);
        memory.remember("A",17,edit);
        assertEquals(edit,memory.recall("A",17,-1));
        assertEquals(edit,memory.recall("A",17,27));
        assertNull(memory.recall("A",17,21));
        assertNull(memory.recall("B",17,27));
        assertNull(memory.recall("A",18,27));
        assertEquals("27 0 180 2 bridge 12 FOOD 76 290 49 heavy",edit.options());
    }

    @Test void stableSelectionSurvivesReorderingAndChangesOnlyOnExplicitStep() {
        assertEquals(8,WithdrawalMemory.cycle(List.of(54,27,8),27,1));
        assertEquals(54,WithdrawalMemory.cycle(List.of(27,8,54),27,-1));
        assertEquals(0L,WithdrawalMemory.cycle(List.of(0L,99L),76L,1));
        assertEquals(99L,WithdrawalMemory.cycle(List.of(0L,99L),76L,-1));
    }
}
