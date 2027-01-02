package ru.lastbahmut.client.orders;

import java.util.List;
import java.util.Set;
import java.util.Map;
import org.junit.jupiter.api.Test;
import ru.lastbahmut.client.orders.OrderProgress.Status;
import ru.lastbahmut.client.orders.OrderProgress.Progress;
import static org.junit.jupiter.api.Assertions.*;

class OrderProgressTest {
    private static Status status(long id,long version,Progress state,int arrived) {
        return new Status(id,version,state,"",41.5,118.5,90.5,arrived,6);
    }

    @Test void onlyExactRevisionAndOwnedSquadsCanUpdateTheDesk() {
        var current=status(7,8,Progress.ADVANCING,5);
        var blocked=status(9,31,Progress.BLOCKED,0);
        var list=List.of(current,blocked,status(11,8,Progress.COMPLETE,6),
                status(8,7,Progress.COMPLETE,6),status(10,9,Progress.ACCEPTED,0));
        var selected=OrderProgress.select(Set.of(7L,8L,9L,10L),
                Map.of(7L,8L,8L,8L,9L,31L,11L,8L),list);
        assertEquals(2,selected.size());
        assertSame(current,selected.get(7L));
        assertSame(blocked,selected.get(9L));
        assertEquals(118.5,current.y());
    }

    @Test void duplicatesAndImpossibleCountsDoNotBecomeFalseArrivals() {
        var sample=List.of(status(7,8,Progress.ACCEPTED,0),status(7,8,Progress.COMPLETE,6),
                status(8,8,Progress.COMPLETE,7),status(9,8,Progress.ADVANCING,-1));
        assertTrue(OrderProgress.select(Set.of(7L,8L,9L),Map.of(7L,8L,8L,8L,9L,8L),sample).isEmpty());
    }
}
