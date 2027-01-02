package ru.lastbahmut.api;

import java.util.List;
import java.util.UUID;

/** Recipient-scoped offers. The only value sent back by the client is the opaque offer id. */
public final class FieldExchange {
    private FieldExchange() {}
    public enum Action { BOARD, JOIN, LOAD_WOUNDED, UNLOAD, TREAT, FIRE, TRANSFER }
    public enum Hand { MAIN, OFF }
    public record Cell(int x,int y,int z) {}
    public record Offer(UUID id,String campaignId,long revision,long validUntilTick,Action action,
                        long target,long recipient,List<Cell> cells,Hand hand,int cost,int seats,
                        String refusalKey,boolean confirmation) {
        public Offer { cells=List.copyOf(cells); }
        public String command() { return "offer "+id; }
    }
    /** REPLY only acknowledges command processing. It does not imply a successful state change. */
    public enum Outcome { APPLIED, REFUSED, EXPIRED, STALE, CHANGED, INVALID, BUSY, REPLY }
    public record Reply(UUID requestId,String campaignId,long revision,Outcome outcome,String key,List<String> args) {
        public Reply { args=List.copyOf(args); }
    }
}
