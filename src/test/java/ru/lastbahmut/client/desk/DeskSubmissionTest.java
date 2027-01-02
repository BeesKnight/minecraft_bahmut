package ru.lastbahmut.client.desk;

import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import ru.lastbahmut.api.Board;
import ru.lastbahmut.engineering.Blueprint;
import ru.lastbahmut.engineering.Planner;
import static org.junit.jupiter.api.Assertions.*;

class DeskSubmissionTest {
    @Test void pendingReportNeverClearsAnEditedOrUnrelatedNote() {
        var pending=new DeskSubmission.Report(Set.of(3L),"note");
        assertFalse(pending.sent("note",List.of()));
        var sent=List.of(new Board.Letter(3L,"untranslated","note",0));
        assertFalse(pending.sent("new note",sent));
        assertFalse(pending.sent("note",List.of(new Board.Letter(3L,"","note",1))));
        assertFalse(pending.sent("note",List.of(new Board.Letter(4L,"","note",0))));
        assertTrue(pending.sent("note",sent));
    }

    @Test void unchangedOrPartialPlotDoesNotClearDraft() {
        var a=new Blueprint(Blueprint.Kind.WALL,50,12,0,1);
        var b=new Blueprint(Blueprint.Kind.WALL,60,12,0,1);
        var first=new Planner.Plot(a,1,1,0,false);
        var second=new Planner.Plot(b,2,1,0,false);
        var pending=new DeskSubmission.Works("request",List.of(a,b));
        assertFalse(pending.appeared("request",List.of(),List.of(first)));
        assertFalse(pending.appeared("edited",List.of(),List.of(first,second)));
        assertFalse(pending.appeared("request",List.of(first),List.of(first,second)));
        assertTrue(pending.appeared("request",List.of(),List.of(first,second)));
    }
}
