package ru.lastbahmut.campaign.settlement;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Predicate;
import ru.lastbahmut.campaign.Campaign;
import ru.lastbahmut.campaign.Chronicle;
import ru.lastbahmut.campaign.Profile;
import ru.lastbahmut.campaign.Winter;
import ru.lastbahmut.campaign.opening.Muster.Position;
import ru.lastbahmut.economy.Depot;
import ru.lastbahmut.economy.Logistics;
import ru.lastbahmut.evacuation.Withdrawal;
import ru.lastbahmut.front.Front;
import ru.lastbahmut.intelligence.Dispatch;
import ru.lastbahmut.maps.BattleMap;
import ru.lastbahmut.maps.BattleMap.Point;
import ru.lastbahmut.medical.Rescue;
import ru.lastbahmut.military.Army;
import ru.lastbahmut.siege.BattleDamage;
import ru.lastbahmut.simulation.Navigation;

/** Positions and work in progress for paid staff. Army issues IDs and Depot owns headcounts. */
public final class Settlement {
    public enum Activity { IDLE, WALK, WORK, SHELTER, WAITING, REST, UNLOADING }
    public record Assignment(long id, String duty, String site) {}
    public record Person(long id, double x, double y, double z, String duty, boolean active,
                         Activity activity, String site) {}
    public record Signal(long id, long tick, boolean alarm, int x, int y, int z) {}
    public record Repair(long damage, int done, int total, int material, int timber, boolean blocked) {}
    public record Hospital(int queued, int occupied, boolean shortage) {}
    public record Unloading(long trip, int boxes, int work, long worker) {}
    public enum ResidentState { QUEUED, TREATMENT, WOUNDED, WORKSHOP, RESERVE, SERVING, DEAD }
    public record Villager(int index, long id, ResidentState state, long squad) {}
    private static final int SECOND = Profile.SECOND;
    private static final int FRAME = 15 * SECOND;
    private static final int TOTAL = 45 * SECOND;
    private static final int CALM = 5 * SECOND;
    private static final int REST = 6 * SECOND;
    private static final int SHIFT = 4 * Profile.MINUTE;

    private static final class Staff {
        final long id;
        final String duty;
        final String site;
        double x, y, z;
        Activity activity = Activity.IDLE;
        int worked;
        long returnAt, restUntil;
        boolean active = true;
        Staff(Assignment assignment, Position start) {
            id = assignment.id();
            duty = assignment.duty();
            site = assignment.site();
            x = start.x();
            y = start.y();
            z = start.z();
        }
        Person view() { return new Person(id, x, y, z, duty, active, activity, site); }
    }

    private static final class Job {
        final long damage;
        int done, material, timber;
        boolean blocked;
        Job(long damage) { this.damage = damage; }
        Repair view() { return new Repair(damage, done, TOTAL, material, timber, blocked); }
    }

    private final Map<Long,Staff> people = new LinkedHashMap<>();
    private final Map<Long,Job> repairs = new LinkedHashMap<>();
    private final Map<Long,Unloading> unloading = new LinkedHashMap<>();
    private final Map<Integer,Long> residents = new LinkedHashMap<>();
    private boolean opened, alarm;
    private long lastTick, lastThreat, signals;
    private Signal lastSignal;
    private Hospital hospital = new Hospital(0, 0, false);
    private long guard, relief, nextShift;
    private final Incidents incidents = new Incidents();
    private final Map<Long,Incidents.Cause> patrols = new LinkedHashMap<>();
    private final Map<Long,Long> missing = new LinkedHashMap<>();
    private transient Chronicle chronicle;

    private Staff smith;
    public List<Person> staff() {
        var result = new ArrayList<Person>();
        for (var person : people.values()) result.add(person.view());
        if (smith != null) result.add(smith.view());
        return List.copyOf(result);
    }
    public List<Repair> repairs() { return repairs.values().stream().map(Job::view).toList(); }
    public Hospital hospital() { return hospital; }
    public List<Unloading> unloading() { return List.copyOf(unloading.values()); }

    /** Keep the village identity even when the same patient changes squads or returns to a bed. */
    public void admitVillager(long id, int index) {
        if (index < 0 || index > 1 || id <= 0 || residents.containsValue(id)
                || residents.putIfAbsent(index, id) != null)
            throw new IllegalArgumentException("Invalid village admission");
    }

    public List<Villager> villagers(Army army, Rescue rescue) {
        var result = new ArrayList<Villager>();
        for (var entry : residents.entrySet()) {
            long id = entry.getValue();
            var service = army.serviceRecord(id);
            var state = switch (service.state()) {
                case SERVING -> ResidentState.SERVING;
                case DEAD -> ResidentState.DEAD;
                case RESERVE -> id == rescue.availableSmith(army.veterans()) && smithAvailable(id)
                        ? ResidentState.WORKSHOP : ResidentState.RESERVE;
                case WOUNDED -> rescue.patients().stream().filter(p -> p.id() == id).findFirst()
                        .map(p -> switch (p.phase()) {
                            case QUEUED -> ResidentState.QUEUED;
                            case IN_BED -> ResidentState.TREATMENT;
                            default -> ResidentState.WOUNDED;
                        }).orElse(ResidentState.WOUNDED);
                default -> throw new IllegalStateException("Invalid village service");
            };
            result.add(new Villager(entry.getKey(), id, state, state == ResidentState.SERVING ? service.squad() : 0));
        }
        return List.copyOf(result);
    }

    public int villagerMask() {
        return (residents.containsKey(0) ? 1 : 0) | (residents.containsKey(1) ? 2 : 0);
    }
    public int busyStorekeepers() {
        int occupied = 0;
        for (var task : unloading.values()) if (task.worker() != 0) occupied++;
        return occupied;
    }

    /** A delivery remains on the cart while the warehouse crew works. */
    public boolean unload(long trip, int destination, int boxes) {
        if (!opened || destination != 0 || boxes <= 0) return true;
        if (trip <= 0) throw new IllegalArgumentException("Invalid trip");
        if (people.values().stream().noneMatch(Settlement::storekeeper)) {
            unloading.remove(trip);
            return true;
        }
        var current = unloading.computeIfAbsent(trip, key -> new Unloading(key, boxes, 0, 0));
        if (current.boxes() != boxes) throw new IllegalStateException("Cargo changed during unloading");
        if (current.work() < boxes * SECOND) return false;
        unloading.remove(trip);
        return true;
    }

    public void cancelUnloading(long trip) {
        var task = unloading.remove(trip);
        if (task != null && task.worker() != 0) people.get(task.worker()).activity = Activity.IDLE;
    }

    private static boolean storekeeper(Staff p) {
        return p.duty.equals("worker") && p.site.equals("store");
    }

    private void unloadCrates() {
        if (unloading.isEmpty()) return;
        var available = new ArrayList<Long>();
        for (var p : people.values())
            if (storekeeper(p) && p.activity == Activity.WORK) {
                p.activity = Activity.IDLE;
                available.add(p.id);
            }
        for (var entry : unloading.entrySet()) {
            var task = entry.getValue();
            if (task.work() >= task.boxes() * SECOND) {
                entry.setValue(new Unloading(task.trip(), task.boxes(), task.work(), 0));
                continue;
            }
            long worker = 0;
            if (available.remove(task.worker())) worker = task.worker();
            else if (!available.isEmpty()) worker = available.removeFirst();
            int done = task.work() + (worker == 0 ? 0 : 1);
            if (worker != 0 && done < task.boxes() * SECOND) people.get(worker).activity = Activity.UNLOADING;
            entry.setValue(new Unloading(task.trip(), task.boxes(), done, done == task.boxes() * SECOND ? 0 : worker));
        }
    }
    public Signal lastSignal() { return lastSignal; }
    public boolean alarm() { return alarm; }
    public Incidents incidents() { return incidents; }
    public boolean smithAvailable(long id) {
        return !opened || smith != null && smith.id == id && smith.activity == Activity.WORK;
    }

    public void validate(long time, BattleMap map, Army army) {
        validate(time);
        for (var entry : residents.entrySet()) {
            var record = army.serviceRecord(entry.getValue());
            if (!map.id().equals("long") || record == null || record.tours() == 0
                    || !record.role().equals("infantry") || record.duty() != null)
                throw new IllegalArgumentException("Invalid village service");
        }
        for (var person : people.values()) {
            if (person.x >= map.width() || person.z >= map.length()
                    || !validAssignment(map, new Assignment(person.id, person.duty, person.site))
                    || !person.duty.equals("driver") && !army.staff(person.id, person.duty))
                throw new IllegalArgumentException("Invalid settlement assignment");
        }
        if (smith != null && (smith.x < 0 || smith.x >= map.width() || smith.z < 0 || smith.z >= map.length()
                || smith.y <= 0 || smith.y > 320)) throw new IllegalArgumentException("Invalid smith position");
        for (var item : patrols.entrySet()) {
            var cause = item.getValue();
            if (cause == null || cause.kind() != Incidents.Kind.PATROL || item.getKey() != cause.source()
                    || cause.x() < 0 || cause.x() >= map.width() || cause.z() < 0 || cause.z() >= map.length())
                throw new IllegalArgumentException("Invalid patrol report");
        }
        for (var entry : missing.entrySet()) {
            if (!patrols.containsKey(entry.getKey()) || entry.getValue() < 0 || entry.getValue() > time + 90L * SECOND)
                throw new IllegalArgumentException("Invalid patrol deadline");
        }
    }

    public void observe(long time, BattleMap map, Army army, Front front, Depot depot, Rescue rescue,
                        Logistics stores, Withdrawal withdrawal, Dispatch mail, List<Campaign.Wreck> wrecks,
                        Chronicle chronicle, List<Campaign.Player> online, Navigation navigation,
                        Winter.Forecast weather) {
        if (!opened) return;
        this.chronicle = chronicle;
        var causes = new ArrayList<Incidents.Cause>();
        patrols.entrySet().removeIf(entry -> {
            if (army.squad(entry.getKey()) != null) return true;
            missing.putIfAbsent(entry.getKey(), time + 90L * SECOND);
            return false;
        });
        missing.entrySet().removeIf(entry -> {
            var report = patrols.get(entry.getKey());
            if (entry.getValue() > time && !investigated(report, army, online, navigation)) {
                causes.add(report);
                return false;
            }
            patrols.remove(entry.getKey());
            return true;
        });
        for (var squad : army.squads()) {
            if (!squad.human || squad.leader == 0) continue;
            var lead = army.lead(squad);
            int x = (int)lead.x, z = (int)lead.z;
            if (squad.action.equals("patrol"))
                patrols.put(squad.id, new Incidents.Cause(Incidents.Kind.PATROL, squad.id, x, z));
            if (!squad.guard() && !front.flag(front.slot(x, z)).supplied()
                    && !squad.retreating() && !squad.demobilizing)
                causes.add(new Incidents.Cause(Incidents.Kind.ISOLATED, squad.id, x, z));
        }
        if (mail != null) for (var post : mail.office().lofts()) {
            if (mail.office().damaged(post.id()))
                causes.add(new Incidents.Cause(Incidents.Kind.LINK, post.id(),
                        (int)post.at().x(), (int)post.at().z()));
        }
        for (var cart : withdrawal.breakdowns(stores))
            causes.add(new Incidents.Cause(Incidents.Kind.CART, cart.incident(), cart.x(), cart.z()));
        var ward = map.point("hospital");
        if (hospital.shortage())
            causes.add(new Incidents.Cause(Incidents.Kind.BANDAGES, 1, ward.x(), ward.z()));
        for (var cargo : wrecks) if (cargo.human() && cargo.boxes() > 0)
            causes.add(new Incidents.Cause(Incidents.Kind.CARGO, cargo.id(), (int)cargo.x(), (int)cargo.z()));
        if (weather != null && weather.now() == Winter.Weather.BLIZZARD) {
            var home = map.spawn(true);
            causes.add(new Incidents.Cause(Incidents.Kind.BLIZZARD, 1, home.x(), home.z()));
        }
        for (var shift : depot.shiftsView(site -> true)) {
            if (shift.workers() == 0 || !withdrawal.closed(map, shift.site())) continue;
            var plant = map.point(shift.site());
            causes.add(new Incidents.Cause(Incidents.Kind.WORKSHOP, shift.recipe().ordinal() + 1,
                    plant.x(), plant.z()));
        }
        for (var event : incidents.observe(time, causes)) {
            if (chronicle != null) chronicle.incident(time, event);
        }
    }

    private static boolean investigated(Incidents.Cause report, Army army, List<Campaign.Player> online,
                                        Navigation navigation) {
        double x = report.x() + .5, z = report.z() + .5;
        for (var player : online) {
            if (player.active() && Math.hypot(x - player.x(), z - player.z()) <= 8
                    && navigation.visible(player.x(), player.z(), x, z)) return true;
        }
        for (var squad : army.squads()) {
            if (!squad.human || squad.leader == 0) continue;
            var scout = army.lead(squad);
            if (scout.distance2(x, z) <= 64 && navigation.visible(scout.x, scout.z, x, z)) return true;
        }
        return false;
    }

    /** Commit the paid manifest once. All people enter at the actual unloading positions. */
    public void open(BattleMap map, List<Assignment> staff, Map<Long,Position> positions) {
        if (opened) throw new IllegalStateException("Settlement already opened");
        var roster = new LinkedHashMap<Long,Staff>();
        for (var assignment : staff) {
            var start = positions.get(assignment.id());
            if (!validAssignment(map, assignment) || !inside(map, start)
                    || roster.putIfAbsent(assignment.id(), new Staff(assignment, start)) != null)
                throw new IllegalArgumentException("Invalid settlement manifest");
        }
        people.putAll(roster);
        opened = true;
    }

    private static boolean inside(BattleMap map, Position p) {
        return p != null && p.x() > 0 && p.z() > 0 && p.x() < map.width()
                && p.z() < map.length() && p.y() > 0 && p.y() < 320;
    }

    private static boolean validAssignment(BattleMap map, Assignment a) {
        if (a.id() <= 0 || a.duty() == null || a.site() == null) return false;
        return switch (a.duty()) {
            case "builder" -> a.site().equals("gate");
            case "driver" -> a.site().equals("store");
            case "worker" -> map.points().containsKey(a.site());
            default -> false;
        };
    }

    /** A paid shift may consume inputs only after its people reach the workplace. */
    public boolean available(String site) {
        for (var person : people.values()) {
            if (person.duty.equals("worker") && person.site.equals(site)
                    && person.activity != Activity.WORK) return false;
        }
        return true;
    }

    public void tick(long time, BattleMap map, Army army, Depot depot, Rescue rescue,
                     Logistics stores, boolean yardThreat, BattleDamage damage, Navigation navigation,
                     Predicate<String> supplied, Consumer<String> message) {
        if (!opened || time <= lastTick) return;
        lastTick = time;
        boolean sample = time % SECOND == 0 || time == 1;
        if (sample || yardThreat) {
            var gate = gate(map);
            if (yardThreat || hostile(army, gate, 36)) lastThreat = time;
            boolean threat = lastThreat != 0 && time - lastThreat < CALM;
            if (threat != alarm) {
                alarm = threat;
                lastSignal = new Signal(++signals, time, alarm, gate.x(), gate.y(), gate.z());
                message.accept(alarm ? "Тревога у ворот · строители уходят в укрытие"
                        : "Отбой у ворот · бригада возвращается");
                int delay = 0;
                for (var p : people.values()) if (p.duty.equals("builder")) {
                    p.returnAt = alarm ? 0 : time + delay;
                    delay += SECOND;
                }
            }
        }
        if (sample) {
            reconcile(map, army, depot);
            updateHospital(map, rescue, stores, supplied);
            rotateWatch(map, army, time);
            if (damage != null) syncRepairs(map, damage);
        }
        long smithId = rescue.availableSmith(army.veterans());
        if (smith != null && smith.id != smithId) smith = null;
        if (smithId != 0 && smith == null) {
            var ward = map.point("hospital");
            var start = navigation.nearestFree(ward.x() + .5, ward.z() + 8.5);
            if (start != null) smith = new Staff(new Assignment(smithId, "smith", "workshop"),
                    new Position(start.x(), start.y(), start.z()));
        }
        if (smith != null) {
            var goal = map.point("workshop").offset(0, 0, 8);
            if (sample && (!supplied.test("workshop") || hostile(army, goal, 18))) smith.returnAt = time + CALM;
            boolean shelter = time < smith.returnAt;
            walk(smith, navigation, shelter ? map.spawn(true).offset(0, 0, 4) : goal,
                    shelter ? Activity.SHELTER : Activity.WORK);
        }
        var trips = depot.driverTrips();
        for (var person : people.values()) {
            if (person.duty.equals("driver")) {
                person.active = trips.getOrDefault(person.id, -1L) == 0;
                if (!person.active) {
                    person.activity = Activity.IDLE;
                    continue;
                }
            }
            var destination = target(map, person, damage);
            boolean danger = person.duty.equals("builder") && (alarm || time < person.returnAt);
            if (!person.duty.equals("builder") && sample
                    && (!supplied.test(person.site) || hostile(army, destination, 18))) person.returnAt = time + CALM;
            boolean shelter = danger || time < person.returnAt;
            if (!shelter && person.worked >= SHIFT) {
                person.restUntil = time + REST;
                person.worked = 0;
            }
            boolean resting = time < person.restUntil;
            if (shelter || resting) destination = map.spawn(true).offset(0, 0, 4);
            walk(person, navigation, destination, shelter ? Activity.SHELTER
                    : resting ? Activity.REST : Activity.WORK);
            if (person.activity == Activity.WORK) person.worked++;
        }
        if (!alarm && damage != null && !repairs.isEmpty())
            repair(depot, damage, smith != null && smith.activity == Activity.WORK && !stores.smithBusy(smithId));
        unloadCrates();
    }

    private static Point gate(BattleMap map) {
        var home = map.spawn(true);
        var yard = map.flags().stream().min(java.util.Comparator.comparingInt(home::distance)).orElseThrow();
        int dx = yard.x() - home.x(), dz = yard.z() - home.z();
        int scale = Math.max(1, Math.max(Math.abs(dx), Math.abs(dz)));
        int x = home.x() + 34 * dx / scale;
        int z = home.z() + 34 * dz / scale;
        return new Point(x, map.feet(x, z), z);
    }

    private static boolean hostile(Army army, Point point, int radius) {
        for (var f : army.fighters())
            if (!f.human && f.distance2(point.x(), point.z()) <= radius * radius) return true;
        return false;
    }

    private void updateHospital(BattleMap map, Rescue rescue, Logistics stores, Predicate<String> supplied) {
        int waiting = 0, beds = 0;
        boolean shortage = false;
        for (var patient : rescue.patients()) {
            if (patient.phase() == Rescue.Phase.QUEUED) {
                waiting++;
                var care = rescue.careStatus(patient.id(), lastTick);
                if (care != null && !care.field() && supplied.test("hospital")
                        && !Rescue.stocked(map.point("hospital"), stores)) shortage = true;
            }
            if (patient.phase() == Rescue.Phase.IN_BED) beds++;
        }
        hospital = new Hospital(waiting, beds, shortage);
    }

    private void reconcile(BattleMap map, Army army, Depot depot) {
        var required = new LinkedHashMap<String,Integer>();
        var trips = depot.driverTrips();
        required.put("store", depot.storekeepers());
        for (var shift : depot.shiftsView(site -> true))
            if (shift.workers() > 0) {
                String site = shift.site();
                if (site.equals("coal") && !map.points().containsKey(site)) site = "mine";
                required.merge(site, shift.workers(), Integer::sum);
            }
        int builders = depot.openingBuilders();
        var retired = new ArrayList<Long>();
        var engaged = new HashSet<Long>();
        for (var task : unloading.values()) {
            if (task.worker() != 0) engaged.add(task.worker());
        }
        required.merge("store", -engaged.size(), Integer::sum);
        for (var person : people.values()) {
            if (engaged.contains(person.id)) continue;
            if (person.duty.equals("driver")) {
                if (!trips.containsKey(person.id)) retired.add(person.id);
                continue;
            }
            if (person.duty.equals("builder") && builders > 0) {
                builders--;
            } else if (person.duty.equals("worker") && required.getOrDefault(person.site, 0) > 0) {
                required.merge(person.site, -1, Integer::sum);
            } else {
                retired.add(person.id);
                army.releaseStaff(person.id);
            }
        }
        retired.forEach(people::remove);
        for (int i = 0; i < builders; i++) hire(map, army, "builder", "gate");
        for (var entry : required.entrySet())
            for (int i = 0; i < entry.getValue(); i++) hire(map, army, "worker", entry.getKey());
    }

    private void hire(BattleMap map, Army army, String role, String site) {
        long id = army.issueStaff(role);
        var home = map.spawn(true);
        people.put(id, new Staff(new Assignment(id, role, site),
                new Position(home.x() + .5, home.y(), home.z() + .5)));
    }

    private Point target(BattleMap map, Staff person, BattleDamage damage) {
        if (!person.duty.equals("builder")) {
            if (storekeeper(person) && !unloading.isEmpty()) return map.spawn(true).offset(0, 0, 4);
            var site = map.point(person.site);
            return site.offset(0, 0, 8);
        }
        if (damage != null) for (var job : repairs.values()) {
            var d = damage.damage(job.damage);
            if (d != null && job.done < TOTAL)
                return new Point(d.x(), map.feet(d.x(), d.z()), d.z()).offset(0, 0, -4);
        }
        return gate(map).offset(0, 0, -5);
    }

    private static void walk(Staff person, Navigation navigation, Point destination, Activity arrival) {
        int offset = (int)(person.id % 5) - 2;
        double tx = destination.x() + .5 + offset, tz = destination.z() + .5;
        if (Math.hypot(person.x - tx, person.z - tz) < 1.5
                && navigation.canProject("worker", person.x, person.y, person.z)) {
            person.activity = arrival;
            return;
        }
        var goal = navigation.nearestFree(tx, tz);
        if (goal == null) {
            person.activity = Activity.WAITING;
            return;
        }
        var step = navigation.step(person.id, person.x, person.y, person.z, goal.x(), goal.y(),
                goal.z(), .17, "worker");
        if (step.y() > 0 && navigation.canProject("worker", step.x(), step.y(), step.z())) {
            person.x = step.x();
            person.y = step.y();
            person.z = step.z();
        }
        person.activity = step.arrived() ? arrival : Activity.WALK;
    }

    private void syncRepairs(BattleMap map, BattleDamage damage) {
        repairs.keySet().removeIf(id -> damage.damage(id) == null);
        var home = map.spawn(true);
        for (var d : damage.damage()) {
            if (d.gate() && Math.hypot(d.x() - home.x(), d.z() - home.z()) < 40)
                repairs.computeIfAbsent(d.id(), Job::new);
        }
    }

    private void repair(Depot depot, BattleDamage damage, boolean smith) {
        for (var job : repairs.values()) {
            var site = damage.damage(job.damage);
            if (site == null || job.done >= TOTAL || damage.repairs().stream().anyMatch(r -> r.damage() == job.damage))
                continue;
            int workers = 0;
            for (var person : people.values())
                if (person.duty.equals("builder") && person.activity == Activity.WORK
                        && site.distance2(person.x, person.z) <= 64) workers++;
            if (workers == 0) return;
            if (job.material == 0) {
                job.blocked = !depot.fundRepair(2, 0);
                if (job.blocked) return;
                job.material = 2;
            }
            if (job.done >= FRAME && job.timber == 0) {
                job.blocked = !depot.fundRepair(0, 4);
                if (job.blocked) return;
                job.timber = 4;
            }
            int limit = job.timber == 0 ? FRAME : TOTAL;
            job.done = Math.min(limit, job.done + Math.min(workers, 3) + (smith ? 1 : 0));
            return;
        }
    }

    public boolean canRestoreGate(long id) {
        var job = repairs.get(id);
        return !alarm && job != null && job.done == TOTAL;
    }

    public boolean prepaidGate(long id) {
        var job = repairs.get(id);
        return job != null && job.material != 0;
    }

    /** The world adapter confirms the original cells are clear before consuming the completed job. */
    public boolean restoreGate(BattleDamage damage, long id, boolean clear) {
        if (!canRestoreGate(id) || !damage.restoreGate(id, clear)) return false;
        repairs.remove(id);
        if (chronicle != null) chronicle.construction(lastTick, id);
        return true;
    }

    private static boolean autonomous(Army.Squad group) {
        return group != null && Army.SERGEANT.equals(group.controller()) && group.leader != 0
                && group.pinned() && !group.demobilizing && group.members.size() >= 2;
    }

    private void rotateWatch(BattleMap map, Army army, long time) {
        if (!autonomous(army.squad(guard))) {
            guard = relief = 0;
            nextShift = time + SHIFT;
            for (var s : army.squads()) if (autonomous(s)) {
                guard = s.id;
                break;
            }
        }
        if (guard == 0 || time < nextShift) return;
        var watch = army.squad(guard);
        var replacement = army.squad(relief);
        if (!autonomous(replacement)) {
            relief = 0;
            for (var s : army.squads()) if (s.id != guard && autonomous(s)) {
                relief = s.id;
                s.issue("hold", watch.x, watch.z, army.lead(s));
                return;
            }
            return;
        }
        for (long id : replacement.members)
            if (army.fighter(id).distance2(watch.x, watch.z) > 16 * 16) return;
        var home = map.spawn(true);
        watch.issue("hold", home.x(), home.z(), army.lead(watch));
        guard = relief;
        relief = 0;
        nextShift = time + SHIFT;
    }

    public void validate(long time) {
        var villageIds = new HashSet<Long>();
        for (var entry : residents.entrySet()) {
            if (entry.getKey() < 0 || entry.getKey() > 1 || entry.getValue() <= 0 || !villageIds.add(entry.getValue()))
                throw new IllegalArgumentException("Invalid village identities");
        }
        if (lastTick < 0 || lastTick > time || lastThreat < 0 || lastThreat > lastTick
                || signals < 0 || (lastSignal == null) != (signals == 0)
                || lastSignal != null && (lastSignal.id() != signals || lastSignal.tick() > lastTick
                    || lastSignal.alarm() != alarm)
                || hospital == null || hospital.queued() < 0 || hospital.occupied() < 0
                || !opened && (!people.isEmpty() || !repairs.isEmpty() || lastTick != 0)
                || guard < 0 || relief < 0 || guard > 0 && guard == relief || nextShift < 0)
            throw new IllegalArgumentException("Invalid settlement clock");
        var ids = new HashSet<Long>();
        for (var entry : people.entrySet()) {
            var person = entry.getValue();
            if (person == null || person.id <= 0 || entry.getKey() != person.id || !ids.add(person.id)
                    || !Double.isFinite(person.x) || !Double.isFinite(person.y) || !Double.isFinite(person.z)
                    || person.x <= 0 || person.z <= 0 || person.y <= 0 || person.y >= 320
                    || person.duty == null || person.site == null || person.activity == null
                    || person.worked < 0 || person.worked > SHIFT || person.restUntil < 0 || person.returnAt < 0)
                throw new IllegalArgumentException("Invalid settlement staff");
        }
        for (var entry : repairs.entrySet()) {
            var job = entry.getValue();
            if (job == null || job.damage <= 0 || entry.getKey() != job.damage
                    || job.done < 0 || job.done > TOTAL || job.material != (job.done == 0 ? 0 : 2)
                    || job.timber != (job.done <= FRAME ? 0 : 4))
                throw new IllegalArgumentException("Invalid settlement repair");
        }
        var workers = new HashSet<Long>();
        for (var entry : unloading.entrySet()) {
            var task = entry.getValue();
            if (task == null || entry.getKey() != task.trip() || task.trip() <= 0 || task.boxes() <= 0
                    || task.boxes() > 1000 || task.work() < 0 || task.work() > task.boxes() * SECOND
                    || task.worker() != 0 && (!workers.add(task.worker()) || !people.containsKey(task.worker())
                    || !storekeeper(people.get(task.worker())) || people.get(task.worker()).activity != Activity.UNLOADING))
                throw new IllegalArgumentException("Invalid unloading queue");
        }
        for (var person : people.values()) {
            if (person.activity == Activity.UNLOADING && !workers.contains(person.id))
                throw new IllegalArgumentException("Unassigned warehouse worker");
        }
        if (smith != null && (smith.id <= 0 || !ids.add(smith.id) || !("smith".equals(smith.duty))
                || !("workshop".equals(smith.site)) || !Double.isFinite(smith.x)
                || !Double.isFinite(smith.y) || !Double.isFinite(smith.z)))
            throw new IllegalArgumentException("Invalid smith");
        incidents.validate(time);
    }
}
