package ru.lastbahmut.client.desk;

import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import ru.lastbahmut.api.Board.Mark;
import static org.junit.jupiter.api.Assertions.*;

class FrontHistoryTest {
    private final Mark flag=new Mark(9,115,"west",Mark.ALLY,"flag");
    @AfterEach void clear(){FrontHistory.clear();}

    @Test void ignoresIntelAndLanguageChangesAndDoesNotInventEarlyHistory() {
        var hidden=new Mark(1,2,"old",44,"stale");
        FrontHistory.observe("A",500,List.of(hidden,flag));
        FrontHistory.observe("A",600,List.of(new Mark(9,115,"запад",Mark.ALLY,"flag")));
        assertEquals(1,FrontHistory.size());
        assertTrue(FrontHistory.at(0).changes().isEmpty());
        assertEquals(1,FrontHistory.at(0).points().size());
        FrontHistory.observe("A",700,List.of(new Mark(9,115,"west",42,"flag")));
        assertEquals(2,FrontHistory.size());
        assertEquals(42,FrontHistory.at(1).changes().getFirst().color());
        assertEquals(700,FrontHistory.at(1).tick());
    }

    @Test void clearsOnRollbackCampaignOrExit() {
        FrontHistory.observe("A",500,List.of(flag));
        FrontHistory.observe("A",100,List.of(flag));
        assertEquals(100,FrontHistory.at(0).tick());
        FrontHistory.observe("B",800,List.of(flag));
        assertEquals(800,FrontHistory.at(0).tick());
        FrontHistory.record(null);
        assertEquals(0,FrontHistory.size());
    }
}
