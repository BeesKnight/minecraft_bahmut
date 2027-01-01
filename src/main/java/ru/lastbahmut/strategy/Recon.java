package ru.lastbahmut.strategy;

import ru.lastbahmut.maps.Grid;
import java.util.ArrayList;
import java.util.List;
import ru.lastbahmut.maps.BattleMap;

/** One side's post. No references to units, the opposing staff, or the live map. */
public final class Recon {
    static final int FRESH = 2400;
    private static final String[] LANES = {"Запад", "Центр", "Восток"};

    public record Contact(int x, int z, long seen, long due, int count, double strength) {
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
        if (delay < 1 || delay >= FRESH || count == 0) return;
        for (int i = mail.size() - 1; i >= 0; --i) {
            Contact old = mail.get(i);
            if (old.seen != seen) break;
            if (lane(old.x) != lane(x)) continue;
            if (old.strength >= strength) return;
            mail.remove(i);
            break;
        }
        mail.add(new Contact(x,z,seen,seen+delay,count,strength));
    }

    public void publish(int x, int z, long seen, long time) {
        if (seen >= 0 && seen <= time && time - seen < FRESH)
            receive(new Contact(x,z,seen,time,0,0));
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

    public String forecast(long time) {
        double[] votes = {1,1,1};
        Contact peak = null;
        double weight = 0;
        for (Contact c : reports(time)) {
            double evidence = (1 + Math.sqrt(c.strength)) * (c.expires()-time) / FRESH;
            votes[lane(c.x)] += evidence;
            if (evidence > weight) { weight = evidence; peak = c; }
        }
        if (peak == null) return "Данных недостаточно";
        double sum = votes[0]+votes[1]+votes[2];
        int west = (int)Math.round(votes[0]*100/sum);
        int center = (int)Math.round(votes[1]*100/sum);
        int confidence = (int)((peak.count > 0 ? 80 : 45) * (peak.expires()-time) / FRESH);
        return LANES[lane(peak.x)] + (peak.count == 0 ? " • состав неизвестен"
            : " • " + peak.count + "–" + Math.ceilDiv(peak.count*5,4) + " бойцов • сила ≈" + Math.round(peak.strength))
            + estimate(peak,time) + " • З " + west + "% Ц " + center + "% В " + (100-west-center)
            + "% • надёжность " + confidence + "% • "+(peak.count==0?"разведчик":"дозор")
            +" · "+(time-peak.seen)/20+" с назад";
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
                || !(c.strength >= 0 && c.strength <= 3*c.count))
            throw new IllegalArgumentException("Повреждено донесение");
    }
}
