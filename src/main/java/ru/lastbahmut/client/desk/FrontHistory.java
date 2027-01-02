package ru.lastbahmut.client.desk;

import java.util.ArrayList;
import java.util.List;
import ru.lastbahmut.api.Board;

/** Only captures objective ownership in snapshots actually received on this connection. */
public final class FrontHistory {
    private static final int LIMIT=512;
    private static final List<Frame> frames=new ArrayList<>();
    private static String campaign;
    private static long lastTick;
    private FrontHistory() {}

    public record Point(int x,int z,int color,boolean magnet) {}
    public record Frame(long tick,List<Point> points,List<Point> changes) {}

    public static void record(Board board) {
        if(board==null || !board.member() || board.profile().equals("mill")
                || !(board.phase().equals("ACTIVE") || board.phase().equals("FINISHED"))) {
            clear();
            return;
        }
        observe(board.campaignId(),board.ticks(),board.marks());
    }

    static void observe(String id,long tick,List<Board.Mark> marks) {
        if(!id.equals(campaign) || tick<lastTick)clear();
        campaign=id;
        lastTick=tick;
        List<Point> points=new ArrayList<>();
        for(var m:marks)if(m.kind().equals("flag") || m.kind().equals("magnet"))
            points.add(new Point(m.x(),m.z(),m.color(),m.kind().equals("magnet")));
        if(points.isEmpty())return;
        var old=frames.isEmpty()?List.<Point>of():frames.getLast().points();
        if(old.equals(points))return;
        List<Point> changes=old.isEmpty()?List.of():points.stream().filter(p->!old.contains(p)).toList();
        if(!old.isEmpty() && changes.isEmpty() && old.size()==points.size())return;
        if(frames.size()>=LIMIT)frames.removeFirst();
        frames.add(new Frame(tick,List.copyOf(points),changes));
    }

    public static void clear(){frames.clear();campaign=null;lastTick=0;}
    public static int size(){return frames.size();}
    public static Frame at(int index){return frames.get(index);}
}
