package ru.lastbahmut.strategy;

import ru.lastbahmut.maps.Grid;
import ru.lastbahmut.front.Front;
import java.util.ArrayList;
import java.util.List;
import ru.lastbahmut.maps.BattleMap;

/** One side's post. No references to units, the opposing staff, or the live map. */
public final class Recon {
    static final int FRESH = 2400;
    private static final String[] LANES = {"Запад", "Центр", "Восток"};

    public enum Source { SCOUT, PATROL, OFFICER }

    public record Contact(int x, int z, long seen, long due, int count, double strength,
                          Source source, long observer, int uncertainty) {
        public long expires() { return seen + FRESH; }
        public String label() {
            return count == 0 ? "Доклад разведчика" : "Дозор • замечено " + count;
        }
    }

    private final Contact[] latest = new Contact[3], previous = new Contact[3];
    private final List<Contact> mail = new ArrayList<>();

    private transient int width=500, depth=200, headquarters=50;

    void geography(BattleMap map) {
        width=map.width();
        depth=Grid.depth(map.length());
        headquarters=map.spawn(true).z();
    }
    private int lane(double x) { return Grid.lane((int)x,width); }

    /** At most one packet per lane per observation, even if several guards see the same group. */
    void send(int x, int z, int count, double strength, long seen, int delay) {
        send(x,z,count,strength,seen,delay,Source.PATROL,0,1);
    }

    void send(int x, int z, int count, double strength, long seen, int delay,
              Source source, long observer, int uncertainty) {
        if (delay < 1 || delay >= FRESH || count == 0) return;
        for (int i = mail.size() - 1; i >= 0; --i) {
            Contact old = mail.get(i);
            if (old.seen != seen) break;
            if (lane(old.x) != lane(x)) continue;
            if (old.strength >= strength) return;
            mail.remove(i);
            break;
        }
        mail.add(new Contact(x,z,seen,seen+delay,count,strength,source,observer,uncertainty));
    }

    public void publish(int x, int z, long seen, long time) {
        if (seen >= 0 && seen <= time && time - seen < FRESH)
            receive(new Contact(x,z,seen,time,0,0,Source.SCOUT,0,1));
    }

    private void receive(Contact c) {
        int i = lane(c.x);
        if (latest[i] != null && latest[i].seen >= c.seen) return;
        previous[i] = latest[i];
        latest[i] = c;
    }

    void deliver(long time) {
        mail.removeIf(c -> {
            if (c.due > time) return false;
            if (c.expires() > time) receive(c);
            return true;
        });
    }

    public List<Contact> reports(long time) {
        var result = new ArrayList<Contact>();
        for (var c : latest) if (c != null && c.expires() > time) result.add(c);
        return List.copyOf(result);
    }

    double defenders(int index, int z, long time) {
        Contact c = latest[index];
        if (c == null || c.expires() <= time || Math.abs(c.z-z) > depth) return 0;
        return c.strength * (c.expires()-time) / FRESH;
    }

    /** Infer the approach only from two timely, spatially plausible snapshots. */
    private String estimate(Contact c, long time) {
        Contact old = previous[lane(c.x)];
        if (old == null || old.expires() <= time || c.seen-old.seen < 100) return "";
        double dt = (c.seen-old.seen)/20.0;
        double speed = (old.z-c.z)/dt;
        if (Math.hypot(c.x-old.x,c.z-old.z) > dt*3.5 || Math.abs(speed) < .3) return "";
        if (speed < 0) return " • движение к тылу врага";
        int eta = (int)Math.max(0, (c.z-headquarters)/speed - (time-c.seen)/20.0);
        return eta < 30 ? " • у рубежа штаба" : " • к штабу через " + eta*3/4 + "–" + eta*5/4 + " с";
    }

    /** First report the actual observation, its source and age. Concentration is not an attack probability. */
    public String forecast(long time) {
        Contact peak=null;
        double weight=0;
        for(var c:reports(time)) {
            double evidence=(1+Math.sqrt(c.strength))*(c.expires()-time)/FRESH;
            if(evidence>weight) { weight=evidence; peak=c; }
        }
        if(peak==null)return "Данных недостаточно";
        return LANES[lane(peak.x)] + (peak.count == 0 ? " • состав неизвестен"
            : " • " + peak.count + "–" + Math.ceilDiv(peak.count*5,4) + " бойцов • сила ≈" + Math.round(peak.strength))
            + estimate(peak,time) + " • "+(peak.count==0?"разведчик":"дозор")
            +" · "+(time-peak.seen)/20+" с назад";
    }

    /** Coarse route estimate calibrated on controlled winter openings, never on a hidden enemy order. */
    public record Outlook(int primary,int alternative,int percent,long issued,long expires) {
        public String description() {
            return "Следующий выход по дорогам · "+LANES[primary]+" ("+percent+"% в модели), возможен "+LANES[alternative];
        }
        public String result(int actual,long now) {
            if(now<=issued || now>=expires || actual<0 || actual>2)return "";
            return "LB-FORECAST issued="+issued+" deployed="+now+" predicted="+primary+" percent="+percent
                    +" correct="+(actual==primary?1:0);
        }
    }

    public Outlook outlook(long time,Front front,BattleMap map) {
        if(!"long".equals(map.id()))return null;
        long expires=0;
        for(var c:reports(time))if(c.count()>0)expires=Math.max(expires,c.expires());
        if(expires<=time)return null;
        var start=map.spawn(false);
        var ford=map.point("westA");
        int a=-1,b=-1,first=Integer.MAX_VALUE,second=Integer.MAX_VALUE;
        for(int lane=0;lane<3;lane++) {
            Front.Point post=null;
            for(int i=map.sectors()-1;i>=0;i--) {
                var point=front.flag(i*3+lane);
                if(point.owner()!=Front.MOB) { post=point;break; }
            }
            if(post==null || post.owner()!=Front.HUMAN)return null;
            boolean detour=!front.bridgeOpen() && post.z<map.point("bridge").z();
            int via=detour?ford.x():start.x();
            int cost=Math.abs(start.x()-via)+Math.abs(via-post.x)+Math.abs(start.z()-post.z);
            if(cost<first) {
                b=a;second=first;a=lane;first=cost;
            } else if(cost<second) {b=lane;second=cost;}
        }
        return new Outlook(a,b,second-first<Grid.depth(map.length())?70:80,time,expires);
    }

    void validate(BattleMap map, long time) {
        geography(map);
        if (latest.length != 3 || previous.length != 3 || mail.size() > 72)
            throw new IllegalArgumentException("Состав почты");
        for (int i = 0; i < 3; i++) {
            if (latest[i] != null) check(latest[i],i,map,time,false);
            if (previous[i] != null) {
                check(previous[i],i,map,time,false);
                if (latest[i] == null || previous[i].seen >= latest[i].seen)
                    throw new IllegalArgumentException("Порядок донесений");
            }
        }
        for (Contact c : mail) check(c,lane(c.x),map,time,true);
    }

    private void check(Contact c, int i, BattleMap map, long time, boolean pending) {
        if (c.x < 0 || c.x >= map.width() || c.z < 0 || c.z >= map.length() || lane(c.x) != i
                || c.seen < 0 || c.seen > time || c.due < c.seen || c.due >= c.expires()
                || (!pending && c.due > time) || c.count < 0 || c.count > 36000
                || c.source == null || c.observer < 0 || c.uncertainty < 1 || c.uncertainty > 32
                || (c.source == Source.SCOUT) != (c.count == 0)
                || c.source == Source.OFFICER && c.observer == 0
                || !(c.strength >= 0 && c.strength <= 3*c.count))
            throw new IllegalArgumentException("Повреждено донесение");
    }
}
