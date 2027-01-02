package ru.lastbahmut.client.replay;

import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import ru.lastbahmut.api.Board;
import ru.lastbahmut.campaign.Chronicle.PublicChange;
import ru.lastbahmut.campaign.Chronicle.PublicKind;
import ru.lastbahmut.campaign.Chronicle.PublicPoint;
import ru.lastbahmut.campaign.Chronicle.PublicReplay;
import static org.junit.jupiter.api.Assertions.*;

class ReplayHistoryTest {
    private final PublicPoint start=new PublicPoint(140,90);
    private final PublicPoint captured=new PublicPoint(420,820);
    private final PublicReplay replay=new PublicReplay(100,300,true,List.of(start),List.of(
            new PublicChange(120,PublicKind.CLAIM,420,820,1,true),
            new PublicChange(120,PublicKind.LOST,140,90,1,false),
            new PublicChange(220,PublicKind.CARE,-1,-1,1,true),
            new PublicChange(300,PublicKind.FINISH,-1,-1,0,false)),null,1,List.of());

    @AfterEach void clear(){ReplayHistory.clear();}

    @Test void rewindRestoresTheInitialFrontAndKeepsSameTickEventsInOrder() {
        var timeline=new ReplayHistory.Timeline(replay);
        timeline.step(1);
        assertEquals(Set.of(start,captured),timeline.front());
        timeline.step(2);
        assertEquals(Set.of(captured),timeline.front());
        timeline.seek(300);
        assertEquals(4,timeline.cursor());
        assertEquals(Set.of(captured),timeline.front());
        timeline.seek(119);
        assertEquals(Set.of(start),timeline.front());
        timeline.seek(120);
        assertEquals(2,timeline.cursor());
        timeline.step(1);
        assertEquals(Set.of(start,captured),timeline.front());
        timeline.step(0);
        assertEquals(100,timeline.tick());
    }

    @Test void onlyTheCurrentParticipantMayOpenTheFinishedCampaign() {
        var gson=new com.google.gson.Gson();
        var board=gson.fromJson("""
                {"phase":"FINISHED","member":true,"campaignId":"session-a"}
                """,Board.class);
        ReplayHistory.receive("other",replay);
        assertNull(ReplayHistory.current(board));
        ReplayHistory.receive("session-a",replay);
        assertSame(replay,ReplayHistory.current(board));
        var active=gson.fromJson("""
                {"phase":"ACTIVE","member":true,"campaignId":"session-a"}
                """,Board.class);
        assertNull(ReplayHistory.current(active));
        ReplayHistory.clear();
        assertNull(ReplayHistory.current(board));
    }
}
