package ru.lastbahmut.solo;

import java.util.Comparator;
import java.util.function.Predicate;
import ru.lastbahmut.front.Front;
import ru.lastbahmut.maps.BattleMap.Point;
import ru.lastbahmut.military.Army;
import ru.lastbahmut.simulation.Navigation;

/** Only use a stable, connected rear flag behind the casualty. No advance by dying at base. */
public final class Relay {
    private Relay() {}
    public static Point select(Front front,Army army,long time,double x,double z,Point rear,Predicate<Point> safe) {
        return select(front,army,time,x,z,rear,-1,safe);
    }

    public static Point select(Front front,Army army,long time,double x,double z,Point rear,int lane,Predicate<Point> safe) {
        return select(front,army,time,x,z,rear,lane,safe,null);
    }

    public static Point select(Front front,Army army,long time,double x,double z,Point rear,int lane,
                               Predicate<Point> safe,Navigation navigation) {
        if(!Double.isFinite(x) || !Double.isFinite(z) || z<rear.z()+200)return rear;
        int depth=front.flags().size()>=6?front.flag(3).z-front.flag(0).z:0;
        var flags=front.flags().stream().filter(f->deployed(f,time) && f.z>rear.z()+80 && f.z<=z
                        && linked(front,army,time,x,f))
                .sorted(Comparator.<Front.Point>comparingInt(f->front.slot(f.x,f.z)%3==lane && z-f.z<=depth?0:1)
                        .thenComparingDouble(f->Math.hypot(f.x-x,f.z-32-z))).toList();
        for(var flag:flags) {
            if(army.fighters().stream().anyMatch(f->!f.human && f.distance2(flag.x,flag.z)<56*56))continue;
            for(int offset:new int[]{0,-8,8,16,-16}) {
                int px=flag.x+offset,pz=flag.z-32;
                if(Math.hypot(px+.5-x,pz+.5-z)<31 || Math.hypot(px-x,pz-z)+96>=Math.hypot(rear.x()-x,rear.z()-z))
                    continue;
                boolean busy=false;
                for(var f:army.fighters())if(f.distance2(px+.5,pz+.5)<(f.human?4:48*48)) {busy=true;break;}
                if(busy)continue;
                int y=rear.y();
                if(navigation!=null) {
                    if(px<0 || pz<0 || px>=navigation.map().width() || pz>=navigation.map().length())continue;
                    y=navigation.floor(px+.5,navigation.map().feet(px,pz),pz+.5);
                    if(y==0 || !navigation.fits(px+.5,y,pz+.5,.3,2))continue;
                }
                var point=new Point(px,y,pz);
                if(safe.test(point))return point;
            }
        }
        return rear;
    }

    private static boolean deployed(Front.Point f,long time) {
        return f.owner()==Front.HUMAN && f.ready(time) && !f.disputed() && f.planting()==0 && f.progress()==0;
    }

    /** A lateral return needs the whole cross street, not just two flags supplied by different roads. */
    private static boolean linked(Front front,Army army,long time,double x,Front.Point flag) {
        int from=front.slot((int)x,flag.z),to=front.slot(flag.x,flag.z);
        if(from==to)return true;
        var links=front.links();
        for(int i=Math.min(from,to);i<=Math.max(from,to);i++) {
            if(!deployed(front.flag(i),time))return false;
            if(i<Math.max(from,to)) {
                int first=i;
                if(links.stream().noneMatch(edge->edge.first()==first && edge.second()==first+1 && edge.open()))
                    return false;
            }
        }
        for(var f:army.fighters())if(!f.human) {
            double nearest=Math.clamp(f.x,Math.min(x,flag.x),Math.max(x,flag.x));
            if(f.distance2(nearest,flag.z)<48*48)return false;
        }
        return true;
    }
}
