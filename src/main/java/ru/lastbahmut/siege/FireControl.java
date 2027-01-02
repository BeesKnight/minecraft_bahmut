package ru.lastbahmut.siege;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.function.Predicate;
import ru.lastbahmut.engineering.Blueprint;
import ru.lastbahmut.engineering.Shell;

/** Persistent server-clock orders and flights. An order only ever stores a fixed point. */
public final class FireControl {
    public static final int RELOAD = 240, MAGAZINE = 6, MAX_DELAY = 300;
    public static final String ENEMY = "@battery";
    private static final int LIMIT = 513;

    public enum Round {
        HE("Фугасный",25,6,150),
        SIEGE("Осадный",14,4,250),
        SMOKE("Дымовой",0,0,0);

        public final String title;
        public final int damage, radius, structure;
        Round(String title,int damage,int radius,int structure) {
            this.title=title;
            this.damage=damage;
            this.radius=radius;
            this.structure=structure;
        }
        public static Round parse(String value) {
            try { return valueOf(value.toUpperCase(Locale.ROOT)); }
            catch (IllegalArgumentException ex) { throw new IllegalArgumentException("Тип снаряда — he, siege или smoke."); }
        }
    }

    public enum Status { READY, DELAYED, RELOADING, NO_CREW, NO_AMMO, DISABLED, NO_REPORT, ALLIES }
    public record Station(Blueprint gun, int ammunition, long reload, boolean crew, boolean intact) {}
    public record Contact(int x, int z, long seen, long delivered, long expires, double strength) {}
    public record Order(long id, String owner, Blueprint gun, int x, int z, double targetY, Round round,
                        int rounds, int left, long due, Status status) {
        public boolean human() { return !ENEMY.equals(owner); }
        private Order update(int count,long when,Status next) {
            return new Order(id,owner,gun,x,z,targetY,round,rounds,count,when,next);
        }
    }
    public record Shot(long id, boolean human, Round round, Shell path) {}
    public record Impact(Shot shot, Shell.Position at) {}

    private long nextOrder = 1, nextShot = 1;
    private final List<Order> orders = new ArrayList<>();
    private final List<Shot> flights = new ArrayList<>();

    public int active() { return orders.size(); }
    public int airborne() { return flights.size(); }
    public List<Order> orders() { return List.copyOf(orders); }
    public List<Shot> flights() { return List.copyOf(flights); }
    public Order at(Blueprint gun) {
        for (Order o : orders) if (o.gun.equals(gun)) return o;
        return null;
    }

    /** A later order never consumes ammunition that is still committed to another salvo. */
    public Order schedule(Station station, String owner, int x, int z, Round type, int count,
                          int delaySeconds, long now, boolean confirmed) {
        return schedule(station,owner,x,z,station.gun.feet(),type,count,delaySeconds,now,confirmed);
    }

    public Order schedule(Station station, String owner, int x, int z, double targetY, Round type, int count,
                          int delaySeconds, long now, boolean confirmed) {
        if (owner == null || owner.isBlank() || owner.length()>128 || type == null || now<0)
            throw new IllegalArgumentException("Не указан командир или тип снаряда.");
        if (count < 1 || count > MAGAZINE) throw new IllegalArgumentException("В серии от 1 до 6 выстрелов.");
        if (delaySeconds < 0 || delaySeconds > MAX_DELAY)
            throw new IllegalArgumentException("Задержка от 0 до 300 секунд.");
        if (!station.intact) throw new IllegalArgumentException("Орудие выведено из строя.");
        if (at(station.gun) != null) throw new IllegalArgumentException("Эта батарея уже выполняет задачу.");
        if (orders.size() >= LIMIT) throw new IllegalArgumentException("Предел огневых задач.");
        Shell.fire(station.gun,x,z,now,targetY);
        if (!confirmed) throw new IllegalArgumentException("Нужна прямая видимость до 96 блоков или актуальная разведка.");
        if (station.ammunition < count)
            throw new IllegalArgumentException("Снарядов " + station.ammunition + " из " + count + ". Инженер может пополнить запас.");
        if (!station.crew) throw new IllegalArgumentException("Нужны два бойца или наводчик рядом с орудием.");
        var order = new Order(nextOrder++,owner,station.gun,x,z,targetY,type,count,count,now + 20L*delaySeconds,
                delaySeconds > 0 ? Status.DELAYED : station.reload>now ? Status.RELOADING : Status.READY);
        orders.add(order);
        return order;
    }

    public boolean cancel(long id, String player, boolean lead) {
        return orders.removeIf(o -> o.human() && o.id==id && (lead || o.owner.equals(player)));
    }

    /** Missing guns are permanently retired. A gun under repair can resume its order. */
    public void retire(Blueprint plan) { orders.removeIf(o -> o.gun.equals(plan)); }

    /** Re-check the actual magazine, operator and weapon before every single discharge. */
    public Shot step(long id, Station station, long now) {
        return step(id,station,now,true,true);
    }

    public Shot step(long id, Station station, long now, boolean confirmed, boolean clear) {
        for (int i=0; i<orders.size(); i++) {
            Order o = orders.get(i);
            if (o.id != id || !o.gun.equals(station.gun)) continue;
            Status wait = !station.intact ? Status.DISABLED : !station.crew ? Status.NO_CREW :
                    station.ammunition < 1 ? Status.NO_AMMO : now < o.due && o.left == o.rounds
                    ? Status.DELAYED : now < o.due || now < station.reload ? Status.RELOADING :
                    !confirmed ? Status.NO_REPORT : !clear ? Status.ALLIES : Status.READY;
            if (wait != Status.READY) {
                if (o.status != wait) orders.set(i,o.update(o.left,o.due,wait));
                return null;
            }
            Shot shot = new Shot(nextShot++,o.human(),o.round,Shell.fire(o.gun,o.x,o.z,now,o.targetY));
            flights.add(shot);
            if (o.left == 1) orders.remove(i);
            else orders.set(i,o.update(o.left-1,now+RELOAD,Status.RELOADING));
            return shot;
        }
        return null;
    }

    /** Version 0.2 kept human HE projectiles in FieldWorks. Transfer them exactly once. */
    public void migrate(List<Shell> legacy) {
        if (legacy == null || legacy.isEmpty()) return;
        for (Shell path : legacy) flights.add(new Shot(nextShot++,true,Round.HE,path));
        legacy.clear();
    }

    /**
     * At up to two blocks per tick even a thin obstruction can lie between samples.
     * Traverse the segment in small increments and accept its first collision.
     */
    public static Impact trace(Shot shot, long now, Predicate<Shell.Position> obstacle) {
        Shell path = shot.path;
        if (now <= path.launch()) return null;
        long end = Math.min(now,path.arrival());
        for (int n=1; n<=12; n++) {
            Shell.Position p = path.at(end-1+n/12.0);
            if (obstacle.test(p) || (end == path.arrival() && n == 12)) return new Impact(shot,p);
        }
        return null;
    }

    /** A relief face can intersect the arc between two sampled collision shapes. */
    public static Impact trace(Shot shot,long now,Predicate<Shell.Position> obstacle,
                               java.util.function.IntBinaryOperator feet) {
        var block=trace(shot,now,obstacle);
        var path=shot.path;
        var ground=path.terrainHit(now,feet);
        if(ground==null)return block;
        if(block!=null) {
            double dx=path.targetX()-path.x(), dz=path.targetZ()-path.z();
            if((block.at.x()-ground.x())*dx+(block.at.z()-ground.z())*dz<0)return block;
        }
        return new Impact(shot,ground);
    }

    /** The flight itself is the one-use receipt. Remove it before any damage callback can run. */
    public boolean claim(Impact impact) { return flights.remove(impact.shot); }

    /** A hostile spotter can nominate only received, fresh, in-sector coordinates. */
    public static Contact target(Blueprint gun, List<Contact> reports, long now, long after) {
        return target(gun,reports,now,after,false);
    }

    public static Contact target(Blueprint gun, List<Contact> reports, long now, long after,boolean preparing) {
        var latest=Comparator.comparingLong(Contact::seen).thenComparingDouble(Contact::strength);
        var strongest=Comparator.comparingDouble(Contact::strength).thenComparingLong(Contact::seen);
        return reports.stream().filter(r -> r.seen>after && r.seen>=0 && r.seen<=r.delivered
                        && r.delivered<=now && now<r.expires && Double.isFinite(r.strength) && r.strength>0
                        && (!preparing || now-r.seen<=1200))
                .filter(r -> {
                    try { Shell.fire(gun,r.x,r.z,now); return true; }
                    catch (IllegalArgumentException outside) { return false; }
                }).max(preparing?strongest:latest).orElse(null);
    }

    public void validate(int width,int length,long now) {
        require(nextOrder>0 && nextShot>0 && nextOrder<Long.MAX_VALUE && nextShot<Long.MAX_VALUE
                && orders.size()<=LIMIT && flights.size()<=LIMIT && now>=0);
        var guns = new HashSet<Blueprint>();
        var ids = new HashSet<Long>();
        for (var o : orders) {
            require(o.id>0 && o.id<nextOrder && ids.add(o.id) && o.owner!=null && !o.owner.isBlank()
                    && o.owner.length()<=128 && guns.add(o.gun) && o.status!=null && o.round!=null
                    && o.rounds>=1 && o.rounds<=MAGAZINE && o.left>=1 && o.left<=o.rounds
                    && o.due>=0 && o.due<=now+MAX_DELAY*20L && inside(o.x,o.z,width,length)
                    && inside(o.gun.x(),o.gun.z(),width,length));
            Shell.fire(o.gun,o.x,o.z,now,o.targetY);
        }
        ids.clear();
        for (var shot : flights) {
            var p=shot.path;
            double distance=Math.hypot((double)p.targetX()-p.x(),(double)p.targetZ()-p.z());
            require(shot.id>0 && shot.id<nextShot && ids.add(shot.id) && shot.round!=null
                    && inside(p.x(),p.z(),width,length) && inside(p.targetX(),p.targetZ(),width,length)
                    && distance>=40 && distance<=240 && p.duration()==(int)Math.ceil(distance/2)
                    && p.launch()>=0 && p.launch()<=now);
        }
    }

    private static boolean inside(int x,int z,int width,int length) {
        return x>=1 && z>=1 && x<width-1 && z<length-1;
    }
    private static void require(boolean valid) {
        if (!valid) throw new IllegalArgumentException("Повреждён журнал огневых задач.");
    }
}
