package ru.lastbahmut.arrival;

import ru.lastbahmut.arrival.contract.Contract;

import java.util.List;
import java.util.UUID;

/** Personal, server-authored document. Keys are resolved by the reader's client. */
public record ArrivalView(Page page, Contract.View contract, String kit, String noticeKey, UUID requestId,
                          UUID self, boolean locked, boolean late, List<Option> options) {
    public enum Page { BOARD, DESK, CONTRACT, KIT }

    /** The opaque offer ID binds the destination and terms, but not the changing ETA. */
    public record Option(String id, String key, int available, int ticks, boolean danger) {}

    public ArrivalView {
        options = List.copyOf(options);
    }
}
