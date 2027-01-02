package ru.lastbahmut.client.orders;

import java.util.List;
import org.junit.jupiter.api.Test;
import ru.lastbahmut.api.Board;
import ru.lastbahmut.engineering.Blueprint;
import ru.lastbahmut.engineering.Planner;
import ru.lastbahmut.medical.Triage;
import static org.junit.jupiter.api.Assertions.*;
import static ru.lastbahmut.client.orders.FieldSignals.*;

class FieldSignalsTest {
    private static Board.Mark mark(String kind,int x) {return new Board.Mark(x,99,"player data",0,kind);}
    private static final Board.Mark ME=mark("player",100);

    @Test void ignoresStaleAndUnavailableIntelligenceAndNeverInfersAnEnemyFromTheLabel() {
        assertNull(context(List.of(ME,mark("stale",100),mark("intel",120),
                new Board.Mark(100,99,"Враг",0,"other")),Board.Workshop.EMPTY,false,Triage.Prompt.NONE,null));
        var marks=List.of(ME,mark("pin",103),mark("intel",105));
        assertEquals(Context.INTEL,context(marks,Board.Workshop.EMPTY,false,Triage.Prompt.NONE,null));
        assertEquals(Context.REPLY,context(marks.subList(0,2),Board.Workshop.EMPTY,false,Triage.Prompt.NONE,null));
        assertEquals(Context.WOUND,context(marks,Board.Workshop.EMPTY,true,Triage.Prompt.NONE,null));
        assertEquals(Context.CARE,context(marks,Board.Workshop.EMPTY,false,
                new Triage.Prompt("aid bandage 2","", "", "", "", ""),null));
    }

    @Test void constructionAndSalvageMarkersDoNotMeanDamageOrAnOpenDepot() {
        var marks=List.of(ME,mark("work",100),mark("crate",100));
        assertNull(context(marks,Board.Workshop.EMPTY,false,Triage.Prompt.NONE,null));
        var wall=new Blueprint(Blueprint.Kind.WALL,101,99,0,1);
        var workshop=new Board.Workshop(List.of(new Planner.Plot(wall,4,50,100,true)),List.of(),
                0,0,0,false,false,List.of(),List.of(),ru.lastbahmut.api.FieldActions.NONE,null,List.of(),List.of());
        assertEquals(Context.DAMAGE,context(marks,workshop,false,Triage.Prompt.NONE,null));
    }

    @Test void onlyTacticalRequestsNearTheSenderExplainAPositionSignal() {
        var request=new ru.lastbahmut.campaign.FieldRequests.View(8,
                ru.lastbahmut.campaign.FieldRequests.Kind.SERGEANT,19,104,99,"","","");
        assertEquals(Context.CARE,context(List.of(ME),Board.Workshop.EMPTY,false,Triage.Prompt.NONE,request));
        assertNull(context(List.of(mark("player",85)),Board.Workshop.EMPTY,false,Triage.Prompt.NONE,request));
    }
}
