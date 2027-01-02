package ru.lastbahmut.client;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.Predicate;
import ru.lastbahmut.api.Board.Mark;

/** Fixed HUD legend. No large-map layer switches or client pins are consulted. */
final class MiniMap {
    private MiniMap() {}

    // Highest priority first. Each row is seven pixels, with a one-pixel dark outline added at draw time.
    enum Sign {
        GOAL   (0xffffd15e, 124,126,124,126,64,64,64),
        DANGER (0xffff8158, 8,28,54,54,62,119,127),
        OPEN   (0xffa5ddba, 0,1,3,70,108,56,16),
        CHANGE (0xffffe39b, 8,4,126,0,63,16,8),
        MEDIC  (0xff48fdab, 28,28,127,127,127,28,28),
        CARE   (0xffff98bc, 0,8,8,62,8,8,0),
        FRESH  (0xffff775d, 8,28,62,127,62,28,8),
        FRIEND (0xff70ecfa, 0,28,62,62,62,28,0),
        LATE   (0xffffbe60, 28,28,28,8,0,8,8),
        SQUAD  (0xff7eb9ff, 0,8,28,62,119,99,0),
        WAGON  (0xffffddb1, 0,127,127,127,0,34,34),
        HOSPITAL(0xffacecc3, 0,28,28,127,28,28,0),
        STALE  (0xffb3baba, 8,20,34,65,34,20,8);

        final int color;
        private final int[] rows;
        Sign(int color,int... rows) {
            this.color=color;
            this.rows=rows;
        }
        int row(int i) {return rows[i];}
    }

    /** Dispatch.visible also contains personal observations. Only the server can attest publication. */
    static Sign sign(Mark mark) {
        return switch(mark.kind()) {
            case "intel" -> mark.published()?Sign.FRESH:null;
            case "stale" -> mark.published()?Sign.STALE:null;
            case "friend" -> mark.medic()?Sign.MEDIC:Sign.FRIEND;
            case "care" -> Sign.CARE;
            case "hospital" -> Sign.HOSPITAL;
            case "wagon" -> mark.label().startsWith("✚")?Sign.HOSPITAL:Sign.WAGON;
            case "squad" -> Sign.SQUAD;
            default -> mark.kind().startsWith("straggler/")?Sign.LATE:null;
        };
    }

    /** Match the HUD bearing. Never turn an arbitrary mark or a missing friend into a destination. */
    static Mark goal(List<Mark> marks,Predicate<String> tracking,boolean casualty) {
        Mark priority=null,mission=null,duty=null;
        for(var mark:marks) {
            if(casualty) {
                if(mark.kind().equals("return"))return mark;
                continue;
            }
            switch(mark.kind()) {
                case "friend" -> {if(tracking.test(mark.label()))return mark;}
                case "priority" -> priority=mark;
                case "mission" -> mission=mark;
                case "duty" -> duty=mark;
            }
        }
        if(priority!=null)return priority;
        return mission!=null?mission:duty;
    }

    record Point(int x,int y) {}

    record Pin(Sign sign,int x,int y) {}
    record Placed(Pin pin,int x,int y) {}

    private static final int[][] SLOTS={{0,0},{12,0},{-12,0},{0,12},{0,-12},{12,-12},{12,12},{-12,12},{-12,-12}};

    /** Keep the heading legible. Stack nearby different symbols on short leaders, coalesce like symbols. */
    static List<Placed> layout(List<Pin> pins,int x,int y,int w,int h) {
        var result=new ArrayList<Placed>();
        pins.sort(Comparator.comparing(Pin::sign));
        next: for(var pin:pins) {
            if(pin.x<0 || pin.x>=w || pin.y<0 || pin.y>=h)continue;
            for(var placed:result) {
                Pin other=placed.pin;
                if((pin.sign==other.sign || pin.sign==Sign.STALE && other.sign==Sign.FRESH)
                        && Math.abs(pin.x-other.x)<6 && Math.abs(pin.y-other.y)<6)continue next;
            }
            slot: for(var offset:SLOTS) {
                int u=Math.clamp(pin.x+offset[0],5,w-6),v=Math.clamp(pin.y+offset[1],5,h-6);
                if(Math.abs(x-u)<12 && Math.abs(y-v)<12)continue;
                for(var placed:result)if(Math.abs(u-placed.x)<9 && Math.abs(v-placed.y)<9)continue slot;
                result.add(new Placed(pin,u,v));
                break;
            }
        }
        return result;
    }

    /** Only the destination may stick to an edge. Keep its bearing even at the edge of the world. */
    static Point destination(int x,int y,int tx,int ty,int w,int h) {
        int dx=tx-x,dy=ty-y;
        double scale=1;
        if(dx!=0)scale=Math.min(scale,((dx>0?w-6:5)-x)/(double)dx);
        if(dy!=0)scale=Math.min(scale,((dy>0?h-6:5)-y)/(double)dy);
        return new Point((int)Math.round(x+dx*scale),(int)Math.round(y+dy*scale));
    }
}
