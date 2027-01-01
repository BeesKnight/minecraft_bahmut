package ru.lastbahmut.api;

import java.util.List;
import org.junit.jupiter.api.Test;
import ru.lastbahmut.engineering.Blueprint;
import ru.lastbahmut.engineering.Planner;
import ru.lastbahmut.maps.BattleMap;
import ru.lastbahmut.maps.Workstations;
import static org.junit.jupiter.api.Assertions.*;

class FieldActionsTest {
    @Test void arrowsQuoteOnlyFreeStockAndExactWorkstation() {
        var stops=Workstations.all(BattleMap.load("long"));
        var rear=stops.stream().filter(s->s.id().equals("fort")).findFirst().orElseThrow();
        var regional=stops.stream().filter(s->s.id().equals("store")).findFirst().orElseThrow();
        var quote=FieldActions.Arrows.quote("archer","fort",0,52,500);
        assertEquals(12,quote.count());
        assertEquals(0,quote.missing());
        assertEquals("interact arrows 506 64 97 0 12",quote.command(rear));
        assertEquals("",quote.command(regional));
        assertEquals(rear,Workstations.at("long",506,64,97));
        var limited=FieldActions.Arrows.quote("sniper","fort",0,52,5);
        assertEquals(5,limited.count());
        assertEquals(7,limited.missing());
        assertTrue(limited.description().contains("не хватает 7"));
        var empty=FieldActions.Arrows.quote("sniper","fort",0,52,0);
        assertTrue(empty.description().contains("нет стрел"));
        assertTrue(empty.command(rear).isEmpty());
        assertNull(FieldActions.Arrows.quote("sniper","fort",0,64,30));
        for(var role:List.of("knight","scout","reserve","engineer"))
            assertNull(FieldActions.Arrows.quote(role,"fort",0,0,30));
    }

    @Test void nearestWorkIsNeverSubstitutedForTheAimedPlot() {
        var a=new Blueprint(Blueprint.Kind.WALL,125,225,0,-1);
        var b=new Blueprint(Blueprint.Kind.WALL,145,225,0,-1);
        var job=new FieldActions.Job(41,"40/80",false,false,true);
        var hints=new FieldActions(null,List.of(job));
        var plots=List.of(new Planner.Plot(a,35,0,0,false),new Planner.Plot(b,41,0,0,false));
        assertNull(hints.at(plots,125,64,225));
        assertNull(hints.at(plots,145,80,225));
        assertEquals(job,hints.at(plots,145,64,225));
        assertTrue(job.hint("F",true).contains("F вступить"));
        assertTrue(job.hint("F",false).contains("топор"));
        assertTrue(new FieldActions.Job(41,"40/80",true,true,true).hint("F",true).contains("F держать"));
    }
}
