package ru.lastbahmut.client.planning;

import com.google.gson.Gson;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import ru.lastbahmut.api.Board;
import ru.lastbahmut.client.cartography.MapSurvey.Point;
import static org.junit.jupiter.api.Assertions.*;
import static ru.lastbahmut.client.planning.WorkPreview.*;

class WorkPreviewTest {
    private final Point start=new Point(500,64,460),end=new Point(580,85,460);
    private final Selection route=new Selection(Kind.ROAD,List.of(start,end));
    private final Offer quote=new Offer(42,180,route,Stage.QUOTE,
            List.of(new Section(start,false,true,false),new Section(end,true,false,false)),
            2,12,50,0,4,300,0,new Materials(2,0,0),new Materials(0,0,0),
            new Trip(80,320,345,350),false,false);
    private static Board frame() {
        return new Gson().fromJson("""
            {"phase":"ACTIVE","campaignId":"winter","ticks":120,"revision":7,"member":true,"field":{}}
            """,Board.class);
    }
    @AfterEach void clear(){bind(null,null,null,null);}

    @Test void noServerSupportMeansNoActionAndNoVisibleOffer() {
        var board=frame();
        assertNull(current(board));
        bind(board,Set.of(Kind.ROAD),null,r->"x".repeat(161));
        var adapter=current(board);
        assertNull(adapter.offer(route));
        assertNull(adapter.command(board,route,Action.ACCEPT));
        assertNull(adapter.command(board,route,Action.INSPECT));
        assertNull(adapter.command(board,new Selection(Kind.SECTOR,List.of(start)),Action.INSPECT));
    }

    @Test void noCreditFromEstimatesAndNoApprovalForABlockedSection() {
        assertEquals(2,quote.firstBlocked());
        assertEquals(2,quote.expected().wood());
        assertEquals(0,quote.credited().wood());
        assertFalse(quote.trip().savesTime());
        assertFalse(allowed(Action.ACCEPT,route,quote,130));
        assertFalse(allowed(Action.CANCEL,route,quote,130));
        assertFalse(allowed(Action.INSPECT,new Selection(Kind.ROAD,List.of(start)),null,130));
        assertTrue(allowed(Action.INSPECT,new Selection(Kind.AREA,List.of(start,end)),null,130));
    }

    @Test void explicitApprovalBindsThePlanTheHeightAndTheFrameAndCannotReplay() {
        var board=frame();
        var offer=new Offer(43,180,route,Stage.QUOTE,List.of(new Section(start,false,true,false)),0,12,50,0,
                4,300,0,new Materials(0,0,0),new Materials(0,0,0),new Trip(80,320,230,350),true,false);
        bind(board,Set.of(Kind.ROAD),offer,r->"approve "+r.plan());
        var adapter=current(board);
        assertTrue(offer.trip().savesTime());
        assertFalse(allowed(Action.ACCEPT,route,offer,181));
        var otherFloor=new Selection(Kind.ROAD,List.of(start,new Point(580,64,460)));
        assertNull(adapter.offer(otherFloor));
        assertNull(adapter.command(board,otherFloor,Action.ACCEPT));
        assertNull(adapter.command(frame(),route,Action.ACCEPT));
        assertEquals("approve 43",adapter.command(board,route,Action.ACCEPT));
        assertNull(adapter.command(board,route,Action.ACCEPT));
    }
}
