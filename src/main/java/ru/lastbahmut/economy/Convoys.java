package ru.lastbahmut.economy;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Predicate;
import ru.lastbahmut.campaign.Profile;
import ru.lastbahmut.economy.Depot.Recipe;
import ru.lastbahmut.front.Front;
import ru.lastbahmut.maps.BattleMap;
import ru.lastbahmut.military.Army;
import ru.lastbahmut.military.Army.Fighter;

/** Physical dispatch. Each load is removed from the source once and credited only at its destination. */
public final class Convoys {
    public record View(long id, boolean human, double x, double z, int boxes, String cargo) {}
    private record Corner(double x, double z) {}
    private enum Route { REINFORCEMENTS, COLLECTION, SUPPLY, FORGE, NECROPOLIS, SALVAGE }

    private static final class Trip {
        long id;
        boolean human, loaded, returning;
        Route route;
        Recipe type;
        int site, loading;
        Trophies.Crate crate;
        long squad;
        int quantity, leg, pressure;
        double x,z;
        List<Corner> path;

        Trip(long id, Route route, BattleMap.Point at, boolean human) {
            this.id = id;
            this.route = route;
            this.human = human;
            this.loaded = true;
            x = at.x();
            z = at.z();
        }

        void travel(BattleMap map, BattleMap.Point dest, boolean open) {
            leg = 0;
            path = new ArrayList<>();
            double road = map.point("bridge").x(), river = map.point("bridge").z();
            if ((z - river) * (dest.z() - river) < 0 && !open) {
                var north = map.point("westA");
                var south = map.point("westB");
                double entry = z < river ? north.z() : south.z();
                double exit = z < river ? south.z() : north.z();
                path.add(new Corner(x, entry));
                path.add(new Corner(north.x(), entry));
                path.add(new Corner(south.x(), exit));
                path.add(new Corner(road, exit));
            } else path.add(new Corner(road, z));
            path.add(new Corner(road, dest.z()));
            path.add(new Corner(dest.x(), dest.z()));
        }

        boolean move() {
            double remaining = (boxes() > 20 ? 4.0 : 6.0) / Profile.SECOND;
            while (remaining > 0 && leg < path.size()) {
                Corner p = path.get(leg);
                double dx = p.x-x, dz = p.z-z, distance = Math.hypot(dx,dz);
                if (distance <= remaining) {
                    x = p.x;
                    z = p.z;
                    remaining -= distance;
                    leg++;
                } else {
                    x += remaining * dx / distance;
                    z += remaining * dz / distance;
                    remaining = 0;
                }
            }
            return leg == path.size();
        }

        boolean hasDriver() { return human && route != Route.REINFORCEMENTS; }
        int boxes() {
            if (!loaded) return 0;
            return switch (route) {
                case REINFORCEMENTS -> quantity;
                case COLLECTION -> Math.ceilDiv(quantity, 50);
                case FORGE -> Math.ceilDiv(quantity,8);
                case NECROPOLIS -> Math.ceilDiv(quantity, 16);
                case SUPPLY -> Math.ceilDiv(quantity, 128);
                case SALVAGE -> 1;
            };
        }

        String label() {
            if (!loaded) return returning ? "К складу" : "За грузом";
            return switch (route) {
                case REINFORCEMENTS -> "Тыловое пополнение";
                case COLLECTION -> switch (type) {
                    case FARM -> "Зерно";
                    case MILL -> "Мука";
                    case LUMBER -> "Древесина";
                    case QUARRY -> "Камень";
                    case COAL -> "Уголь";
                    case IRON -> "Руда";
                    default -> throw new IllegalStateException("Нет рейса для " + type);
                };
                case FORGE -> "Оружие";
                case NECROPOLIS -> "Энергия";
                case SUPPLY -> "Стрелы";
                case SALVAGE -> "Трофеи · " + crate.label;
            };
        }
    }

    private long next = 1, arrivals, lost, enemyLost;
    private int weapons, energy;
    private final Map<Long, Trip> trips = new LinkedHashMap<>();
    private boolean open = true;
    private transient Front front;
    private Trophies trophies;

    public Convoys(int players) {
        weapons = Profile.scale(40,players);
        energy = Profile.scale(48,players);
    }

    public void attach(Front control, boolean initialize) {
        front = control;
        if (initialize) trophies = new Trophies(control);
        if (trophies == null) throw new IllegalArgumentException("Отсутствуют склады участков");
    }

    public Trophies trophies() { return trophies; }

    long collect(BattleMap map, int site, boolean human) {
        var t = new Trip(next++, Route.SALVAGE, map.spawn(human),human);
        t.site = site;
        t.loaded = false;
        t.travel(map,map.flags().get(site),open);
        trips.put(t.id,t);
        return t.id;
    }

    boolean hasShipment(long id, int site) {
        var trip = trips.get(id);
        return trip != null && trip.route == Route.SALVAGE && trip.site == site && !trip.returning;
    }

    public int active() { return trips.size(); }
    public long lost(boolean human) { return human ? lost : enemyLost; }
    public long arrivals() { return arrivals; }
    public int strength(int potential) { return Math.min(potential, energy); }
    public int weapons() { return weapons; }
    public void mobilize(int soldiers) {
        if (soldiers < 0 || soldiers > energy) throw new IllegalArgumentException("Недостаточно энергии");
        energy -= soldiers;
        weapons = Math.max(0, weapons - soldiers);
    }

    public List<View> view() {
        var views = new ArrayList<View>(trips.size());
        for (Trip t : trips.values()) views.add(new View(t.id,t.human,t.x,t.z,t.boxes(),t.label()));
        return List.copyOf(views);
    }

    /** Dispatch from the map's own rear edge. The original party size fixes the contents. */
    public void reinforcement(BattleMap map, int players) {
        var spawn = map.spawn(true);
        var t = new Trip(next++, Route.REINFORCEMENTS, new BattleMap.Point(spawn.x(),64,3), true);
        t.quantity = Math.ceilDiv(Profile.scale(100,players),30) + Math.ceilDiv(Profile.scale(256,players),128)
            + Math.ceilDiv(Profile.scale(128,players),50) + Math.ceilDiv(Profile.scale(32,players),32)
            + Math.ceilDiv(Profile.scale(20,players),50);
        t.travel(map,spawn,open);
        trips.put(t.id,t);
    }

    public void industrial(BattleMap map, int players, int difficulty, Predicate<String> controlled) {
        for (Route route : List.of(Route.FORGE, Route.NECROPOLIS)) {
            String site = route == Route.FORGE ? "foundry" : "necropolis";
            if (!controlled.test(site)) continue;
            var t = new Trip(next++,route,map.point(site),false);
            t.quantity = Profile.scale(12 + difficulty*4,players);
            t.travel(map,map.spawn(false),open);
            trips.put(t.id,t);
        }
    }

    public void dispatch(BattleMap map, Depot depot, Army army, Predicate<String> available) {
        for (Recipe type : Recipe.values()) {
            if (!depot.waiting(type) || !available.test(type.site)) continue;
            if (trips.values().stream().anyMatch(t -> t.type == type && !t.returning)) continue;
            if (!depot.driver()) break;
            var t = new Trip(next++,Route.COLLECTION,map.spawn(true),true);
            t.type = type;
            t.loaded = false;
            String site = type.site.equals("coal") && !map.points().containsKey("coal") ? "mine" : type.site;
            t.travel(map,map.point(site),open);
            trips.put(t.id,t);
        }

        for (var s : army.squads()) {
            int need = 0;
            for (long id : s.members) {
                var f = army.fighter(id);
                if (f.archer() && f.arrows < 6) need += 24-f.arrows;
            }
            if (need == 0 || trips.values().stream().anyMatch(t -> t.squad == s.id)) continue;
            if (s.human) {
                if (depot.get(Depot.Item.ARROWS) < need || !depot.driver()) continue;
                depot.spend(Depot.Item.ARROWS, need);
            } else {
                if (weapons < 1) continue;
                weapons--;
            }
            Fighter lead = army.lead(s);
            var t = new Trip(next++, Route.SUPPLY,map.spawn(s.human),s.human);
            t.squad = s.id;
            t.quantity = need;
            t.travel(map,new BattleMap.Point((int)lead.x,64,(int)lead.z),open);
            trips.put(t.id,t);
        }
    }

    public void bridge(BattleMap map, Depot depot, boolean intact, Consumer<String> message) {
        if (intact == open) return;
        open = intact;
        if (intact) return;
        var bridge = map.point("bridge");
        for (Trip t : List.copyOf(trips.values())) {
            if (Math.abs(t.z-bridge.z()) <= map.riverRadius() && Math.abs(t.x-bridge.x()) <= map.bridgeRadius()) {
                destroy(t.id,depot,message);
                continue;
            }
            var end = t.path.getLast();
            if ((t.z-bridge.z())*(end.z-bridge.z()) < 0) {
                t.travel(map,new BattleMap.Point((int)end.x,64,(int)end.z),false);
                if (t.human) message.accept("Обоз №" + t.id + " направлен к западному броду");
            }
        }
    }

    public void destroy(long id, Depot depot, Consumer<String> message) {
        Trip t = trips.remove(id);
        if (t == null) return;
        if (t.route == Route.SALVAGE) trophies.release(t.id);
        if (t.hasDriver()) depot.releaseDriver(false);
        if (t.human) { lost++; message.accept("Обоз №" + id + " потерян. Ящиков: " + t.boxes()); }
        else enemyLost++;
    }

    public void tick(long time, BattleMap map, Depot depot, Army army, int players, Predicate<String> available,
                     Consumer<String> message) {
        if (trips.isEmpty()) return;
        for (Trip t : List.copyOf(trips.values())) {
            // Live escorts and attackers fight in the level, remote ones use the same positions.
            if (time % Profile.SECOND == 0) {
                int danger = 0;
                for (Fighter f : army.fighters()) if (!f.local && f.distance2(t.x,t.z) < 100)
                    danger += f.human == t.human ? -1 : 1;
                t.pressure = danger > 0 ? t.pressure + 1 : 0;
                if (t.pressure >= 3) { destroy(t.id, depot,message); continue; }
            }
            if (!t.move()) continue;
            switch (t.route) {
                case SALVAGE -> {
                    if (!t.returning) {
                        if (++t.loading < 40) continue;
                        t.crate = trophies.load(front,t.site,t.id,t.human);
                        t.loaded = t.crate != null;
                        t.quantity = t.loaded ? t.crate.quantity : 0;
                        t.returning = true;
                        t.travel(map,map.spawn(t.human),open);
                        if (t.human && !t.loaded) message.accept("Доступ к трофеям потерян, обоз возвращается");
                        continue;
                    }
                    if (t.loaded && t.human) {
                        if (!available.test("store") || !depot.store(t.crate)) continue;
                        message.accept("Получены трофеи · " + t.crate.label + " × " + t.quantity);
                    } else if (t.loaded) {
                        if (t.crate == Trophies.Crate.FOOD) energy = Math.min(256, energy + 5);
                        else weapons = Math.min(256, weapons + 5);
                    }
                }
                case REINFORCEMENTS -> {
                    if (!available.test("store")) continue;
                    depot.deliver(players);
                    message.accept("Тыловая поставка прибыла в крепость");
                }
                case COLLECTION -> {
                    if (!t.returning) {
                        if (available.test(t.type.site) && depot.waiting(t.type)) {
                            depot.load(t.type);
                            t.loaded = true;
                            t.quantity = t.type.quantity;
                        }
                        // A captured factory cannot load the former owner's wagon.
                        t.returning = true;
                        t.travel(map,map.spawn(true),open);
                        continue;
                    } else if (t.loaded && (!available.test("store") || !depot.unload(t.type))) continue;
                }
                case SUPPLY -> {
                    var s = army.squad(t.squad);
                    if (t.returning) {
                        if (t.human && !available.test("store")) continue;
                        if (t.human) depot.returnArrows(t.quantity);
                    } else if (s != null) {
                        Fighter lead = army.lead(s);
                        if (lead.distance2(t.x,t.z) > 144) {
                            t.travel(map,new BattleMap.Point((int)lead.x,64,(int)lead.z),open);
                            continue;
                        }
                        for (long id : s.members) {
                            var f = army.fighter(id);
                            if (!f.archer()) continue;
                            int amount = Math.min(t.quantity,24-f.arrows);
                            f.arrows += amount;
                            t.quantity -= amount;
                        }
                    }
                    if (!t.returning && t.quantity > 0) {
                        t.returning = true;
                        t.travel(map,map.spawn(t.human),open);
                        continue;
                    }
                }
                case FORGE -> weapons = Math.min(256, weapons + t.quantity);
                case NECROPOLIS -> energy = Math.min(256, energy + t.quantity);
            }
            if (t.hasDriver()) depot.releaseDriver(true);
            if (t.human) arrivals++;
            trips.remove(t.id);
        }
    }

    public void validate(BattleMap map, Depot depot, boolean intact) {
        int count = 0;
        var shipped = new java.util.HashSet<Integer>();
        if (front != null) trophies.validate(front,this);
        if (next < 1 || lost < 0 || enemyLost < 0 || arrivals < 0 || open != intact
            || energy < 0 || energy > 256 || weapons < 0 || weapons > 256)
            throw new IllegalArgumentException("Неверное снабжение");
        for (Trip t : trips.values()) {
            if (t.id <= 0 || t.id >= next || trips.get(t.id) != t || t.route == null || t.leg < 0
                || t.leg > t.path.size() || t.path.isEmpty() || t.path.size() > 6 || t.boxes() > 40
                || t.quantity < 0 || t.quantity > 256 || t.pressure < 0 || t.pressure > 2
                || (t.route == Route.COLLECTION) != (t.type != null)
                || (t.route == Route.COLLECTION && (!t.human || t.quantity != (t.loaded ? t.type.quantity : 0)))
                || (t.route == Route.SUPPLY) != (t.squad > 0)
                || (t.route == Route.SALVAGE && (t.site < 0 || t.site >= map.flags().size()
                    || t.loading < 0 || t.loading > 40 || t.loaded != (t.crate != null)
                    || (t.loaded && (!t.returning || t.quantity != t.crate.quantity || !shipped.add(t.site)
                        || !trophies.shipped(t.site,t.crate)))))
                || (t.route == Route.REINFORCEMENTS && !t.human)
                || ((t.route == Route.FORGE || t.route == Route.NECROPOLIS) && t.human)
                || !(t.x >= 0 && t.x < map.width() && t.z >= 0 && t.z < map.length()))
                throw new IllegalArgumentException("Повреждён рейс " + t.id);
            for (Corner c : t.path)
                if (!(c.x >= 0 && c.x < map.width() && c.z >= 0 && c.z < map.length()))
                    throw new IllegalArgumentException("Повреждён маршрут " + t.id);
            if (t.hasDriver()) count++;
        }
        if (count != depot.drivers()) throw new IllegalArgumentException("Не сходится число возниц");
    }
}
