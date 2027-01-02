package ru.lastbahmut.client.ui;

import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import ru.lastbahmut.api.Board;
import ru.lastbahmut.api.FieldExchange;
import static org.junit.jupiter.api.Assertions.*;

class FieldEventsTest {
    private final FieldEvents events = new FieldEvents();

    private static Board.Event order(long id) {
        return new Board.Event(id, 20, Board.Kind.ORDER_ACCEPTED, "lastbahmut.06.event.order", List.of());
    }

    private static FieldExchange.Reply reply(String campaign, long revision, FieldExchange.Outcome outcome, String key) {
        return new FieldExchange.Reply(UUID.randomUUID(), campaign, revision, outcome, key, List.of());
    }

    @Test void firstSnapshotReconnectionAndAnotherCampaignAreSilent() {
        events.observe("a", 1, List.of(order(100)));
        assertNull(events.take());
        events.observe("b", 1, List.of(order(1)));
        assertNull(events.take());
        events.observe("b", 2, List.of(order(2)));
        assertEquals(order(2), events.take());
        events.reset();
        events.observe("b", 5, List.of(order(2), order(3)));
        assertNull(events.take());
    }

    @Test void aRollingWindowAndOldSnapshotsCannotReplayAnOrder() {
        events.observe("a", 1, List.of(order(1)));
        events.observe("a", 4, List.of(order(3), order(4)));
        assertEquals(order(4), events.take());
        events.observe("a", 2, List.of(order(2)));
        events.observe("a", 4, List.of(order(3), order(4)));
        assertNull(events.take());
    }

    @Test void anAcknowledgementAloneIsNotSuccessAndTextCannotSelectAnEventType() {
        events.observe("a", 1, List.of());
        events.observe("a", 2, List.of(new Board.Event(1, 20, Board.Kind.BLOCKED, order(1).key(), List.of())));
        events.reply(reply("a", 2, FieldExchange.Outcome.REPLY, ""));
        assertNull(events.take());
    }

    @Test void singleNoticeUsesTheEventOnceAndTheTickDoesNotEchoIt() {
        events.observe("a", 1, List.of());
        events.observe("a", 2, List.of(order(1)));
        events.reply(reply("a", 2, FieldExchange.Outcome.REPLY, ""));
        assertEquals(order(1), events.notice());
        assertNull(events.take());
    }

    @Test void unpairedNoticeKeepsItsOwnTextAndIsNotEchoed() {
        events.observe("a", 1, List.of());
        events.observe("a", 2, List.of(order(1)));
        assertNull(events.notice());
        assertNull(events.take());
    }

    @Test void explicitReceiptsAndDifferentSnapshotsKeepTheirOwnMessages() {
        for (var outcome : FieldExchange.Outcome.values()) {
            if (outcome != FieldExchange.Outcome.REPLY)
                keepReceipt(reply("a", 2, outcome, ""));
        }
        keepReceipt(reply("a", 2, FieldExchange.Outcome.REPLY, "lastbahmut.06.action.stale"));
        keepReceipt(reply("a", 1, FieldExchange.Outcome.REPLY, ""));
        keepReceipt(reply("b", 2, FieldExchange.Outcome.REPLY, ""));
    }

    private void keepReceipt(FieldExchange.Reply receipt) {
        events.reset();
        events.observe("a", 1, List.of());
        events.observe("a", 2, List.of(order(1)));
        events.reply(receipt);
        assertNull(events.take());
    }
}
