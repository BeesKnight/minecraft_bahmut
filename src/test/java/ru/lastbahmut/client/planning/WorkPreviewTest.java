package ru.lastbahmut.client.planning;

import com.google.gson.Gson;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import ru.lastbahmut.api.Board;
import ru.lastbahmut.api.TerrainWindow;
import ru.lastbahmut.api.TerrainWindow.Versions;
import ru.lastbahmut.client.cartography.MapSurvey;
import ru.lastbahmut.api.FieldExchange.Cell;
import ru.lastbahmut.api.WorkOffer;
import ru.lastbahmut.api.WorkOffer.*;
import static org.junit.jupiter.api.Assertions.*;
import static ru.lastbahmut.client.planning.WorkPreview.*;

class WorkPreviewTest {
    private final Cell start=new Cell(500,64,460),end=new Cell(501,85,460);
    private final Selection route=new Selection(Kind.ROAD,List.of(start,end));
    private final Versions versions=new Versions(1,2,3);
    private final WorkOffer quote=offer(42,180,0,versions,end,"",List.of(),route,Stage.QUOTE,
            List.of(new Section(start,false,true,false),new Section(end,true,false,false)),
            2,12,50,0,4,300,0,new Materials(2,0,0),new Materials(0,0,0),
            new Trip(80,320,345,350),false,false);
    private static WorkOffer offer(long id,long until,long workId,Versions versions,Cell blockedAt,
                                  String key,List<String> args,Selection selection,Stage stage,List<Section> sections,
                                  int objects,int cost,int available,int reserved,int crew,long ticks,int progress,
                                  Materials expected,Materials credited,Trip trip,boolean accept,boolean cancel) {
        return new WorkOffer(id,workId,until,versions,key,args,blockedAt,selection.kind(),selection.points(),
                selection.debrisId(),stage,sections,objects,cost,available,reserved,crew,ticks,progress,
                expected,credited,trip,accept,cancel);
    }

    private Board frame() {
        MapSurvey.bind("winter","long",1000,5000,7);
        window(1,versions,"debris-42");
        return new Gson().fromJson("""
            {"phase":"ACTIVE","profile":"long","campaignId":"winter","ticks":120,"revision":7,"member":true,"field":{}}
            """,Board.class);
    }
    private void window(long serial,Versions version,String debris) {
        var column=new TerrainWindow.Column(500,460,63,64,TerrainWindow.Feature.GROUND,TerrainWindow.Road.NONE,debris);
        var second=new TerrainWindow.Column(501,460,84,85,TerrainWindow.Feature.GROUND,TerrainWindow.Road.NONE,"");
        assertTrue(MapSurvey.forMap("winter","long").replace(
                new TerrainWindow("winter",serial,500,460,2,1,version,List.of(column,second))));
    }

    @AfterEach void clear(){
        bind(null,null,null,null);
        MapSurvey.reset();
    }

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
        assertEquals(2,firstBlocked(quote));
        assertEquals(2,quote.expected().wood());
        assertEquals(0,quote.credited().wood());
        assertFalse(savesTime(quote.trip()));
        assertFalse(allowed(Action.ACCEPT,route,quote,130));
        assertFalse(allowed(Action.CANCEL,route,quote,130));
        assertFalse(allowed(Action.INSPECT,new Selection(Kind.ROAD,List.of(start)),null,130));
        assertTrue(allowed(Action.INSPECT,new Selection(Kind.AREA,List.of(start,end)),null,130));
    }

    @Test void explicitApprovalBindsThePlanTheHeightAndTheFrameAndCannotReplay() {
        var board=frame();
        var offer=offer(43,180,0,versions,null,"",List.of(),route,Stage.QUOTE,List.of(new Section(start,false,true,false)),0,12,50,0,
                4,300,0,new Materials(0,0,0),new Materials(0,0,0),new Trip(80,320,230,350),true,false);
        bind(board,Set.of(Kind.ROAD),offer,r->"approve "+r.plan());
        var adapter=current(board);
        assertTrue(savesTime(offer.trip()));
        assertFalse(allowed(Action.ACCEPT,route,offer,181));
        var otherFloor=new Selection(Kind.ROAD,List.of(start,new Cell(501,64,460)));
        assertNull(adapter.offer(otherFloor));
        assertNull(adapter.command(board,otherFloor,Action.ACCEPT));
        assertNull(adapter.command(new Gson().fromJson("{}",Board.class),route,Action.ACCEPT));
        assertEquals("approve 43",adapter.command(board,route,Action.ACCEPT));
        assertNull(adapter.command(board,route,Action.ACCEPT));
    }

    @Test void blockedCellOutsideTheSectionsForbidsApproval() {
        var offer=offer(51,180,0,versions,end,"lastbahmut.01.halt.path",List.of(),route,Stage.QUOTE,
                List.of(),0,0,0,0,0,0,0,null,null,null,true,false);
        assertEquals(0,firstBlocked(offer));
        assertFalse(allowed(Action.ACCEPT,route,offer,180));
    }

    @Test void revisionChangesHideAnOfferAndTheCancelledJobUsesTheOfferId() {
        var board=frame();
        var offer=offer(51,180,7,versions,null,"",List.of(),route,Stage.WORKING,
                List.of(),0,0,0,0,0,0,0,null,null,null,false,true);
        bind(board,Set.of(Kind.ROAD),offer,r->"cancel "+r.plan());
        var adapter=current(board);
        assertSame(offer,adapter.offer(route));
        assertTrue(allowed(Action.CANCEL,route,offer,180));
        assertFalse(allowed(Action.CANCEL,route,offer,181));
        window(2,new Versions(1,3,3),"debris-42");
        assertNull(adapter.offer(route));
        assertNull(adapter.command(board,route,Action.CANCEL));
        var refreshed=offer(52,180,7,new Versions(1,3,3),null,"",List.of(),route,Stage.WORKING,
                List.of(),0,0,0,0,0,0,0,null,null,null,false,true);
        bind(board,Set.of(Kind.ROAD),refreshed,r->"cancel "+r.plan());
        assertEquals("cancel 52",current(board).command(board,route,Action.CANCEL));
    }

    @Test void debrisMustStillBeVisibleAndMatchTheSelectedIdentity() {
        var board=frame();
        var selection=new Selection(Kind.DEBRIS,List.of(start),"debris-42");
        bind(board,Set.of(Kind.DEBRIS),null,r->"inspect "+r.selection().debrisId());
        var adapter=current(board);
        assertFalse(new Selection(Kind.DEBRIS,List.of(start)).complete());
        window(2,new Versions(1,2,4),"debris-43");
        assertNull(adapter.command(board,selection,Action.INSPECT));
        var next=new Selection(Kind.DEBRIS,List.of(start),"debris-43");
        assertEquals("inspect debris-43",adapter.command(board,next,Action.INSPECT));
    }

    @Test void onlyTheMatchingReplyReleasesARequestAcrossBoardUpdates() {
        var board=frame();
        var id=java.util.UUID.randomUUID();
        bind(board,Set.of(Kind.ROAD),null,r->"inspect");
        current(board).request(board,route,Action.INSPECT,(revision,line)->id);
        var next=new Gson().fromJson(new Gson().toJson(board),Board.class);
        bind(next,Set.of(Kind.ROAD),quote,r->"inspect");
        var adapter=current(next);
        assertTrue(adapter.waiting());
        assertNull(adapter.command(next,route,Action.INSPECT));
        var result=ru.lastbahmut.api.FieldExchange.Outcome.REPLY;
        assertFalse(reply(new ru.lastbahmut.api.FieldExchange.Reply(id,"other",7,result,"",List.of())));
        assertFalse(reply(new ru.lastbahmut.api.FieldExchange.Reply(id,"winter",6,result,"",List.of())));
        assertTrue(reply(new ru.lastbahmut.api.FieldExchange.Reply(id,"winter",7,result,"",List.of())));
        assertFalse(adapter.waiting());
        assertNull(adapter.command(next,route,Action.ACCEPT));
    }

    @Test void inspectionUsesCoordinatesAndTheWireLimitNeverTruncatesPoints() {
        assertEquals("works inspect road 500 460 501 460",new Request(Action.INSPECT,route,0).line());
        assertEquals("works inspect sector 2",new Request(Action.INSPECT,
                new Selection(Kind.SECTOR,List.of(new Cell(0,0,2))),0).line());
        assertEquals("works inspect debris debris-42",new Request(Action.INSPECT,
                new Selection(Kind.DEBRIS,List.of(start),"debris-42"),0).line());
        assertEquals("works accept 45",new Request(Action.ACCEPT,route,45).line());
        assertEquals("works cancel-offer 46",new Request(Action.CANCEL,route,46).line());
        assertTrue(fits(new Selection(Kind.SECTOR,List.of())));
        var points=java.util.stream.IntStream.range(0,32).mapToObj(i->new Cell(500+i,64,460)).toList();
        assertFalse(fits(new Selection(Kind.ROAD,points)));
        assertTrue(fits(new Selection(Kind.ROAD,points.subList(0,10))));
    }

    @Test void visibleFeetAreRequiredEvenWhenTheTerrainVersionDidNotChange() {
        var board=frame();
        bind(board,Set.of(Kind.ROAD,Kind.AREA,Kind.SECTOR),quote,Request::line);
        var adapter=current(board);
        assertTrue(adapter.visible(route));
        var survey=MapSurvey.forMap("winter","long");
        var blocked=new TerrainWindow.Column(501,460,84,0,TerrainWindow.Feature.BLOCKED,TerrainWindow.Road.NONE,"");
        assertTrue(survey.replace(new TerrainWindow("winter",2,501,460,1,1,versions,List.of(blocked))));
        assertFalse(adapter.visible(route));
        assertNull(adapter.command(board,route,Action.INSPECT));
        assertTrue(adapter.visible(new Selection(Kind.SECTOR,List.of(new Cell(0,0,0)))));
        assertFalse(adapter.visible(new Selection(Kind.SECTOR,List.of(new Cell(0,0,1)))));
        assertTrue(adapter.visible(new Selection(Kind.REPAIR,List.of(new Cell(501,0,460)))));
        assertFalse(adapter.visible(new Selection(Kind.REPAIR,List.of(new Cell(501,84,460)))));
    }

    @Test void incomingBoardCanQuoteAcceptAndCancelOnlyByItsOfferId() {
        var board=frame();
        var wire=new Gson();
        var payload=wire.toJsonTree(board).getAsJsonObject();
        payload.add("workKinds",wire.toJsonTree(List.of(Kind.ROAD)));
        var estimate=offer(19,320,0,versions,null,"",List.of(),route,Stage.QUOTE,
                List.of(),0,3,7,0,2,120,0,null,null,null,true,false);
        payload.add("workOffer",wire.toJsonTree(estimate));
        var incoming=wire.fromJson(payload,Board.class);
        bind(incoming,Set.copyOf(incoming.workKinds()),incoming.workOffer(),Request::line);
        assertEquals("works accept 19",current(incoming).command(incoming,route,Action.ACCEPT));
        assertNull(current(incoming).command(incoming,route,Action.ACCEPT));
        var active=offer(19,320,81,versions,null,"",List.of(),route,Stage.QUEUED,
                List.of(),0,3,4,3,2,120,0,null,null,null,false,true);
        payload.add("workOffer",wire.toJsonTree(active));
        var accepted=wire.fromJson(payload,Board.class);
        bind(accepted,Set.copyOf(accepted.workKinds()),accepted.workOffer(),Request::line);
        assertNull(current(accepted).command(accepted,route,Action.ACCEPT));
        assertEquals("works cancel-offer 19",current(accepted).command(accepted,route,Action.CANCEL));
    }
}
