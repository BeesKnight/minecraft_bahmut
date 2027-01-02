package ru.lastbahmut.client.ui;

import java.util.List;
import ru.lastbahmut.api.Board;
import ru.lastbahmut.api.FieldExchange;

/** Personal event history is a rolling window. Only IDs above the first snapshot are live. */
public final class FieldEvents {
    private String campaign;
    private long revision, highest;
    private Board.Event order;
    private boolean paired;

    public void reset() {
        campaign = null;
        highest = 0;
        order = null;
        paired = false;
    }

    public void observe(String match, long version, List<Board.Event> history) {
        boolean live = match.equals(campaign);
        if (!live) reset();
        campaign = match;
        revision = version;
        order = null;
        paired = false;
        for (var event : history) {
            if (event.id() <= highest) continue;
            highest = event.id();
            // The server appends IDs in increasing order. One update needs only the latest confirmation.
            if (live && event.kind() == Board.Kind.ORDER_ACCEPTED && !event.key().isBlank()) order = event;
        }
    }

    /** The result shares a packet with the event and notice. Never overwrite a refusal or a keyed reply. */
    public void reply(FieldExchange.Reply reply) {
        paired = order != null && reply.campaignId().equals(campaign) && reply.revision() == revision
                && reply.outcome() == FieldExchange.Outcome.REPLY && reply.key().isEmpty();
        if (!paired) order = null;
    }

    /** A local hint also uses Link.notice. Only replace text paired with the current server reply. */
    public Board.Event notice() {
        boolean replace = paired;
        var next = take();
        return replace ? next : null;
    }

    /** Flush a standalone snapshot before the next packet or tick. */
    public Board.Event take() {
        var next = order;
        order = null;
        paired = false;
        return next;
    }
}
