package ru.lastbahmut.client.replay;

import java.util.LinkedHashSet;
import java.util.Set;
import ru.lastbahmut.api.Board;
import ru.lastbahmut.campaign.Chronicle.PublicChange;
import ru.lastbahmut.campaign.Chronicle.PublicKind;
import ru.lastbahmut.campaign.Chronicle.PublicPoint;
import ru.lastbahmut.campaign.Chronicle.PublicReplay;

/** Only the server's participant-safe history is kept, for the current campaign. */
public final class ReplayHistory {
    private static String campaign;
    private static PublicReplay replay;

    private ReplayHistory() {}

    public static void clear() {
        replay=null;
        campaign=null;
    }

    public static void receive(String id,PublicReplay incoming) {
        if(id==null || id.isBlank() || incoming==null || incoming.fromTick()<0
                || incoming.toTick()<incoming.fromTick())return;
        long tick=incoming.fromTick();
        for(var change:incoming.changes()) {
            if(change.tick()<tick || change.tick()>incoming.toTick())return;
            tick=change.tick();
        }
        campaign=id;
        replay=incoming;
    }

    public static PublicReplay current(Board board) {
        return board!=null && board.member() && board.phase().equals("FINISHED")
                && board.campaignId().equals(campaign) ? replay : null;
    }

    /** The cursor counts applied events, so simultaneous changes can be reviewed one at a time. */
    public static final class Timeline {
        private final PublicReplay replay;
        private final Set<PublicPoint> front=new LinkedHashSet<>();
        private final Set<PublicPoint> view=java.util.Collections.unmodifiableSet(front);
        private int cursor;
        private long tick;

        public Timeline(PublicReplay replay) {
            this.replay=replay;
            reset();
        }

        public long tick(){return tick;}
        public int cursor(){return cursor;}
        public Set<PublicPoint> front(){return view;}
        public PublicChange selected(){return cursor>0 ? replay.changes().get(cursor-1) : null;}

        public void reset() {
            front.clear();
            front.addAll(replay.initial());
            tick=replay.fromTick();
            cursor=0;
        }

        public void step(int index) {
            int target=Math.clamp(index,0,replay.changes().size());
            if(target<cursor)reset();
            while(cursor<target)apply(replay.changes().get(cursor++));
            tick=cursor==0?replay.fromTick():replay.changes().get(cursor-1).tick();
        }

        public void seek(long value) {
            long target=Math.clamp(value,replay.fromTick(),replay.toTick());
            if(target<tick)reset();
            while(cursor<replay.changes().size() && replay.changes().get(cursor).tick()<=target)
                apply(replay.changes().get(cursor++));
            tick=target;
        }

        private void apply(PublicChange change) {
            tick=change.tick();
            if(change.x()<0 || change.z()<0)return;
            if(change.kind()==PublicKind.CLAIM)front.add(new PublicPoint(change.x(),change.z()));
            if(change.kind()==PublicKind.LOST)front.remove(new PublicPoint(change.x(),change.z()));
        }
    }
}
