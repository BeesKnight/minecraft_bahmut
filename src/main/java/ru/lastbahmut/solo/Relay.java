package ru.lastbahmut.solo;

import java.util.Comparator;
import java.util.function.Predicate;
import ru.lastbahmut.front.Front;
import ru.lastbahmut.maps.BattleMap.Point;
import ru.lastbahmut.military.Army;

/** Only use a stable, connected rear flag behind the casualty. No advance by dying at base. */
public final class Relay {
    private Relay() {}
    public static Point select(Front front,Army army,long time,double x,double z,Point rear,Predicate<Point> safe) {
        if(!Double.isFinite(x) || !Double.isFinite(z) || z<rear.z()+200)return rear;
        var flags=front.flags().stream().filter(f->f.owner()==Front.HUMAN && f.ready(time)
                && !f.disputed() && f.planting()==0 && f.progress()==0 && f.z>rear.z()+80 && f.z<=z)
                .sorted(Comparator.comparingDouble(f->Math.hypot(f.x-x,f.z-z))).toList();
        int inspected=0;
        for(var flag:flags) {
            if(army.fighters().stream().anyMatch(f->!f.human && f.distance2(flag.x,flag.z)<56*56))continue;
            for(int offset:new int[]{0,-8,8,16,-16}) {
                int px=flag.x+offset,pz=flag.z-32;
                if(Math.hypot(px+.5-x,pz+.5-z)<31 || Math.hypot(px-x,pz-z)+96>=Math.hypot(rear.x()-x,rear.z()-z))
                    continue;
                boolean busy=false;
                for(var f:army.fighters())if(f.distance2(px+.5,pz+.5)<(f.human?4:48*48)) {busy=true;break;}
                if(busy)continue;
                var point=new Point(px,64,pz);
                if(safe.test(point))return point;
                if(++inspected>=15)return rear;
            }
        }
        return rear;
    }
}
