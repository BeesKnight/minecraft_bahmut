package ru.lastbahmut.siege;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.LongPredicate;
import java.util.function.Predicate;
import ru.lastbahmut.campaign.Campaign;
import ru.lastbahmut.engineering.Blueprint;
import ru.lastbahmut.intelligence.Dispatch;

/** A fire mission needs its own ground crew. The map only receives occupied friendly cells. */
public final class FireSafety {
    private FireSafety() {}

    public static boolean crew(Blueprint gun,List<Campaign.Unit> units,Set<Long> taken,LongPredicate aboard) {
        return pair(gun,units,taken,u->u.human() && !aboard.test(u.id()));
    }

    public static boolean gunners(Blueprint gun,List<Campaign.Unit> units,Set<Long> taken,List<Long> assigned) {
        return pair(gun,units,taken,u->!u.human() && assigned.contains(u.id()));
    }

    private static boolean pair(Blueprint gun,List<Campaign.Unit> units,Set<Long> taken,Predicate<Campaign.Unit> eligible) {
        long first=0;
        for(var u:units) {
            if(u.health()<=0 || taken.contains(u.id()) || u.id()==first)continue;
            double dx=u.x()-gun.x()-.5,dz=u.z()-gun.z()-.5;
            double dy=u.y()==0?0:u.y()-gun.feet();
            if(dx*dx+dy*dy+dz*dz>36 || !eligible.test(u))continue;
            if(first==0)first=u.id();
            else {
                taken.add(first);
                taken.add(u.id());
                return true;
            }
        }
        return false;
    }

    /** One packed X/Z per cell. Do not lose stragglers when squad icons are reduced to one per squad. */
    public static List<Integer> allies(List<Campaign.Unit> units,List<Campaign.Convoy> convoys) {
        var cells=new LinkedHashSet<Integer>();
        for(var u:units)if(u.human() && u.health()>0)add(cells,u.x(),u.z());
        for(var c:convoys)if(c.human())add(cells,c.x(),c.z());
        return List.copyOf(cells);
    }

    private static void add(Set<Integer> cells,double x,double z) {
        if(x>=0 && x<65536 && z>=0 && z<65536)cells.add(((int)x<<16)|(int)z);
    }

    public static boolean near(List<Integer> cells,int x,int z,int radius) {
        for(int cell:cells)if(Math.hypot((cell>>>16)-x,(cell&65535)-z)<=radius+5)return true;
        return false;
    }

    public static boolean clear(FireControl.Order order,List<Campaign.Unit> units,List<Campaign.Convoy> convoys) {
        return clear(order,units,convoys,false);
    }

    public static boolean clear(FireControl.Order order,List<Campaign.Unit> units,List<Campaign.Convoy> convoys,
                                boolean friendlyFire) {
        if(order.round()==FireControl.Round.SMOKE || order.human() && friendlyFire)return true;
        double margin=order.round().radius+5;
        for(var u:units) {
            if(u.human()!=order.human() || u.health()<=0)continue;
            double dy=u.y()==0?0:u.y()-order.targetY();
            double dx=u.x()-order.x()-.5,dz=u.z()-order.z()-.5;
            if(dx*dx+dz*dz+dy*dy<=margin*margin)return false;
        }
        for(var cart:convoys) {
            if(cart.human()!=order.human())continue;
            double dy=cart.y()==0?0:cart.y()-order.targetY();
            double dx=cart.x()-order.x()-.5,dz=cart.z()-order.z()-.5;
            if(dx*dx+dz*dz+dy*dy<=margin*margin)return false;
        }
        return true;
    }

    /** Only the caller's own observations, publications at their post, and delivered patrol reports. */
    public static boolean reported(List<Dispatch.Spot> visible,List<Campaign.Report> patrols,long now,int x,int z) {
        return latest(evidence(visible,patrols,now),x,z)!=null;
    }

    /** Fixed locations only. Never include a scout's identity, note or unpublished reports by others. */
    public record Fix(int x,int z,long seen,String label) {}
    public static List<Fix> evidence(List<Dispatch.Spot> visible,List<Campaign.Report> patrols,long now) {
        var result=new LinkedHashSet<Fix>();
        for(var s:visible)if(s.confirmed(now))result.add(new Fix(s.x(),s.z(),s.seen(),s.label()));
        for(var r:patrols)if(r.patrol() && r.seen()<=now && r.expires()>now)
            result.add(new Fix(r.x(),r.z(),r.seen(),"Дозор · "+r.label()));
        return List.copyOf(result);
    }

    public static Fix latest(List<Fix> reports,int x,int z) {
        return reports.stream().filter(s->matches(x,z,s.x(),s.z()))
                .max(java.util.Comparator.comparingLong(Fix::seen)).orElse(null);
    }

    private static boolean matches(int x,int z,int seenX,int seenZ) {
        return Math.abs(x-seenX)<=5 && Math.abs(z-seenZ)<=5;
    }
}
