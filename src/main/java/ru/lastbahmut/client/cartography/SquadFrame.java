package ru.lastbahmut.client.cartography;

import java.util.ArrayList;
import java.util.List;
import java.util.function.LongPredicate;
import ru.lastbahmut.api.Board;
import ru.lastbahmut.maps.MapLens;

/** Selection uses the same block centres and projected pixels as the order arrows. */
public final class SquadFrame {
    private SquadFrame() {}

    public record Dot(long id,int u,int v,boolean mobile) {}

    public static List<Dot> visible(Board b,MapLens lens,int width,int height) {
        var result=new ArrayList<Dot>();
        for(var arrow:b.field().arrows()) {
            var plan=b.field().commands().get(arrow.id());
            if(!b.squads().contains(arrow.id()) || plan==null || plan.demobilizing())continue;
            int u=lens.u(arrow.x()+.5),v=lens.v(arrow.z()+.5);
            if(u>=0 && u<width && v>=0 && v<height)
                result.add(new Dot(arrow.id(),u,v,plan.mobile()));
        }
        return result;
    }

    /** Never expand "all", silently restore a garrison, or issue orders to a different roster. */
    public static List<Long> boxed(List<Dot> visible,LongPredicate previous,
                                   double ax,double ay,double bx,double by) {
        return visible.stream().filter(Dot::mobile)
                .filter(p->previous.test(p.id) || p.u>=Math.min(ax,bx) && p.u<=Math.max(ax,bx)
                        && p.v>=Math.min(ay,by) && p.v<=Math.max(ay,by))
                .map(Dot::id).distinct().toList();
    }

    /** Exactly overlapping sergeants require a zoom or an explicit number in the roster. */
    public static long nearest(List<Dot> dots,double u,double v) {
        double best=81;
        long choice=0;
        for(var dot:dots) {
            double d=(dot.u-u)*(dot.u-u)+(dot.v-v)*(dot.v-v);
            if(d<best){best=d;choice=dot.id;}
            else if(d==best)choice=0;
        }
        return choice;
    }
}
