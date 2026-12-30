package ru.lastbahmut.strategy;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import ru.lastbahmut.campaign.Profile;
import ru.lastbahmut.front.Front;
import ru.lastbahmut.front.Front.Point;
import ru.lastbahmut.maps.BattleMap;
import ru.lastbahmut.military.Army;
import ru.lastbahmut.military.Army.Fighter;
import ru.lastbahmut.military.Army.Squad;

/** Headquarters knows its own objectives, couriers' contact reports and losses, not player coordinates. */
public final class General {
    public record Scout(double x, double z) {}
    private long nextOperation;
    private int lane = 1, failures, number, committed, startLosses;
    private boolean operating;
    private final long[] seenAt = {-1,-1,-1};
    private final double[] reported = {0,0,0};

    public General(long start) { nextOperation = start; }

    public int operation() { return number; }
    public long nextOperation() { return nextOperation; }
    public int lane() { return lane; }
    private static int laneOf(double x) { return x < 160 ? 0 : x < 340 ? 1 : 2; }

    /** Runs every five seconds. Only the sergeant samples nearby soldiers. */
    public void observe(Army army, List<Scout> players, BattleMap map, long time, boolean open, Consumer<String> message) {
        for (Squad s : army.squads()) {
            if (s.guard() || s.retreating() || s.leader == 0) continue;
            Fighter leader = army.lead(s);
            double own = 0, enemy = 0;
            int archers = 0, arrows = 0;
            boolean reinforcement = false, threatened = false;
            for (Fighter f : army.fighters()) {
                double d = leader.distance2(f.x, f.z);
                if (f.squad == s.id) {
                    own += f.strength();
                    if (f.archer()) { archers++; arrows += f.arrows; }
                } else if (f.human != s.human && d <= 32*32) {
                    enemy += f.strength();
                    if ((f.z-leader.z) * (s.human ? -1 : 1) > 5) threatened = true;
                } else if (s.human == f.human && d <= 60*60 && !army.squad(f.squad).retreating()) {
                    reinforcement = true;
                }
            }
            if (!s.human) {
                for (Scout p : players) if (leader.distance2(p.x, p.z) < 32*32) enemy += 3;
                int index = laneOf(leader.x);
                reported[index] = enemy;
                seenAt[index] = time;
            }
            Retreat.Decision decision = s.morale.assess(s.members.size(), s.initial, own, enemy,
                archers > 0 && 5*arrows < 24*archers, threatened || !open, false,
                reinforcement, false, true);
            if (decision == Retreat.Decision.RETREAT) {
                if (s.human) message.accept("Отряд №" + s.id + " отходит, угроза " + s.morale.score());
                withdraw(s, army, map, time);
            } else if (decision == Retreat.Decision.ASSIST && s.human && time >= s.resumeAt) {
                message.accept("Отряд №" + s.id + " просит помощи, угроза " + s.morale.score());
                s.resumeAt = time + 600;
            }
        }
    }

    private static void withdraw(Squad s, Army army, BattleMap map, long time) {
        var rear = map.spawn(s.human);
        s.issue("retreat", rear.x(), rear.z(), army.lead(s));
        s.resumeAt = time + 1200;
    }

    private int bestLane(long time, boolean open) {
        int chosen = 1;
        double best = Double.POSITIVE_INFINITY;
        for (int i = 0; i < 3; i++) {
            double cost = (i == 1 ? 0 : 1) + (open || i == 0 ? 0 : 5);
            if (seenAt[i] >= 0 && time - seenAt[i] < 2400) cost += reported[i];
            if (failures >= 2 && i == lane) cost += 1000;
            if (cost < best) { best = cost; chosen = i; }
        }
        return chosen;
    }

    private Point objective(Front front, int lane, int sectors) {
        for (int sector = sectors - 2; sector >= 0; sector--) {
            Point flag = front.flag(3*sector + lane);
            if (flag.owner() != Front.MOB) return flag;
        }
        for (Point p : front.magnets()) if (p.owner() == Front.HUMAN && !p.disabled()) return p;
        return null;
    }

    /** Every 15 s, choose a plan and return only the number of newly allocated fighters. */
    public int plan(Army army, Front front, BattleMap map, Profile profile, int difficulty, int players,
                    int reserve, int equipment, long time, long seed) {
        if (time < nextOperation) return 0;
        List<Squad> mobile = new ArrayList<>();
        int retreating = 0, size = 0;
        for (Squad s : army.squads()) {
            if (s.human || s.guard()) continue;
            mobile.add(s);
            size += s.members.size();
            if (s.retreating()) retreating++;
        }
        if (operating && (size == 0 || retreating * 2 >= mobile.size() ||
                army.losses(false) - startLosses >= committed * .75)) {
            for (Squad s : mobile) if (!s.retreating()) withdraw(s, army, map, time);
            int spread = profile.maxPause - profile.minPause;
            nextOperation = time + profile.minPause + Math.floorMod(seed + number * 8191L, spread+1)
                + (front.lost(Front.MOB) >= 2 ? 200 : 0);
            operating = false;
            failures++;
            return 0;
        }
        int spent = 0;
        if (!operating) {
            var rear = map.spawn(false);
            if (mobile.stream().anyMatch(s -> s.retreating() && (time < s.resumeAt ||
                    army.lead(s).distance2(rear.x(), rear.z()) > 144))) return 0;
            int previous = lane;
            lane = bestLane(time, front.bridgeOpen());
            if (previous != lane) failures = 0;
            number++;
            int target = Math.max(3, Profile.scale((number == 1 ? 12 : 22 + Math.min(number, 8)*3) + difficulty*4, players));
            int wanted = Math.min(reserve, target - size);
            while (wanted >= 3) {
                int count = Math.min(wanted, 16);
                Squad squad = army.form(Army.ENEMY, count, rear.x(), rear.z(), spent + count <= equipment);
                mobile.add(squad);
                wanted -= count;
                spent += count;
            }
            if (mobile.isEmpty()) return 0;
            committed = spent + size;
            startLosses = army.losses(false);
        }
        Point target = objective(front, lane, profile.sectors);
        if (target != null) {
            for (Squad s : mobile) {
                if (operating && s.retreating()) continue;
                // Allow the guards on the ground to finish their inspection before moving the line again.
                if (operating && s.assault() && front.flags().stream().anyMatch(p ->
                        p.x == s.x && p.z == s.z && p.owner() == Front.MOB
                        && p.capturedAt() > 0 && time - p.capturedAt() < 300)) continue;
                if (!s.assault() || s.x != target.x || s.z != target.z)
                    s.issue("assault", target.x, target.z, army.lead(s));
            }
        }
        operating = true;
        return spent;
    }

    public void validate() {
        if (nextOperation < 0 || lane < 0 || lane > 2 || failures < 0 || number < 0
                || startLosses < 0 || committed < 0 || seenAt.length != 3 || reported.length != 3)
            throw new IllegalArgumentException("Повреждён план операции");
    }
}
