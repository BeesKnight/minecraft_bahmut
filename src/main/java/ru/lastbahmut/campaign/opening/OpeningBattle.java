package ru.lastbahmut.campaign.opening;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.BiPredicate;
import ru.lastbahmut.economy.Convoys;
import ru.lastbahmut.front.Front;
import ru.lastbahmut.maps.BattleMap;
import ru.lastbahmut.military.Army;
import ru.lastbahmut.simulation.Navigation;
import ru.lastbahmut.strategy.General;
import ru.lastbahmut.strategy.Mobilization;

import static ru.lastbahmut.campaign.Profile.MINUTE;
import static ru.lastbahmut.campaign.Profile.SECOND;

/** The opening uses real enemy detachments and the normal contested flag, including its supply effects. */
public final class OpeningBattle {
    public enum Phase { ORIENT, PATROL, ASSAULT, HELD, LOST }
    public record View(Phase phase, int x, int z, long changed, List<Long> squads) {
        public boolean active() { return phase != Phase.HELD && phase != Phase.LOST; }
    }
    private final int flag, x, z;
    private final int approachX, approachZ;
    private final General.Character character;
    private final List<Long> squads = new ArrayList<>();
    private Phase phase = Phase.ORIENT;
    private long changed;

    public static Front.Point yard(BattleMap map, Front front) {
        var spawn = map.spawn(true);
        return front.flags().stream().filter(p -> p.owner() == Front.HUMAN)
                .min(Comparator.comparingDouble(p -> Math.hypot(p.x-spawn.x(),p.z-spawn.z())))
                .orElseThrow();
    }

    public OpeningBattle(BattleMap map, Front front, General.Character character) {
        this.character = character;
        var yard = yard(map,front);
        flag = front.flags().indexOf(yard);
        x = yard.x;
        z = yard.z;
        var approach = front.flags().stream().filter(p -> p.owner() == Front.NEUTRAL)
                .min(Comparator.comparingDouble(p -> Math.hypot(p.x-x,p.z-z))).orElseThrow();
        approachX = approach.x;
        approachZ = approach.z;
    }

    public int flag() { return flag; }
    public View view() { return new View(phase,x,z,changed,List.copyOf(squads)); }
    public boolean active() { return phase != Phase.HELD && phase != Phase.LOST; }
    public boolean threat(Army army) {
        return active() && squads.stream().map(army::squad).anyMatch(s -> s != null && !s.retreating()
                && s.members.stream().map(army::fighter).anyMatch(f -> f.distance2(x,z) <= 144*144));
    }

    public void tick(long time, BattleMap map, Front front, Army army, Convoys traffic, Mobilization strength,
                     Navigation nav, int difficulty, int players, boolean command, boolean supplied,
                     General general, Consumer<String> message, BiPredicate<Integer,Integer> clear) {
        if (!active()) return;
        var yard = front.flag(flag);
        if (yard.owner() == Front.MOB) {
            finish(time, true, general, message);
            return;
        }
        if (time % SECOND != 0) return;
        if (phase == Phase.ORIENT && time >= MINUTE) {
            if (!command || !supplied || traffic.available(strength.available()) < 2) {
                finish(time,false,general,message);
                return;
            }
            if (!send(army,traffic,strength,nav,2+difficulty/2,true,clear)) {
                if (time >= 2 * MINUTE) finish(time,false,general,message);
                return;
            }
            phase = Phase.PATROL;
            changed = time;
            var scout = army.lead(army.squad(squads.getFirst()));
            message.accept("Дозор на подходе к внешнему двору · от ("+(int)scout.x+", "+(int)scout.z+
                    ") к ("+x+", "+z+")");
        }
        if (phase == Phase.PATROL && !threat(army)
                && (!command || !supplied || traffic.available(strength.available()) < 2)) {
            finish(time,false,general,message);
            return;
        }
        if (phase == Phase.PATROL && time >= assaultAt()) {
            int defenders = general.reports(time).stream()
                    .filter(c -> Math.hypot(c.x()-x,c.z()-z)<=120)
                    .mapToInt(c -> c.count() * (int)(c.expires()-time) / (int)(c.expires()-c.seen())).sum();
            int size = Math.min(16, 3 + difficulty + players / 2 + defenders / 3);
            if (command && supplied && send(army,traffic,strength,nav,size,false,clear))
                message.accept("Штурм внешнего двора ("+x+", "+z+")");
            phase = Phase.ASSAULT;
            changed = time;
        }
        if (phase == Phase.ASSAULT && (time >= 8 * MINUTE || squads.stream().map(army::squad)
                .noneMatch(s -> s != null && !s.retreating()))) {
            for (long id : squads) {
                var s = army.squad(id);
                if (s != null && !s.retreating())
                    s.issue("retreat",approachX,approachZ,army.lead(s));
            }
            finish(time,false,general,message);
        }
    }

    private long assaultAt() {
        return switch (character) {
            case AGGRESSIVE -> 4 * MINUTE;
            case MANEUVER -> 4 * MINUTE + 30 * SECOND;
            case SIEGE -> 5 * MINUTE;
            case CAUTIOUS -> 5 * MINUTE + 30 * SECOND;
        };
    }

    private boolean send(Army army, Convoys traffic, Mobilization strength,
                         Navigation nav, int wanted, boolean scout, BiPredicate<Integer,Integer> clear) {
        int count = Math.min(wanted,traffic.available(strength.available()));
        if (count < 2) return false;
        double distance = Math.hypot(approachX-x,approachZ-z);
        for (int step = 100; step <= 144 && step < distance; step += 4) {
            int px = (int)Math.round(x+(approachX-x)*step/distance);
            int pz = (int)Math.round(z+(approachZ-z)*step/distance);
            if (!clear.test(px,pz) || army.fighters().stream().anyMatch(f -> f.human && f.distance2(px,pz)<48*48)) continue;
            if (!assemblyClear(nav,army,px,pz,count,scout)) continue;
            var squad = traffic.muster(army,count,px,pz,scout,false);
            strength.deploy(count,false);
            squads.add(squad.id);
            squad.issue("assault",x,z,army.lead(squad));
            return true;
        }
        return false;
    }

    private static boolean assemblyClear(Navigation nav, Army army, int x, int z, int count, boolean scout) {
        for (int i = 0; i < count; i++) {
            int px = x + i % 5 - 2, pz = z - i / 5;
            boolean spider = scout && i == 1 || i == 5 || i == 13;
            if (!nav.canProject(spider ? "spider" : "infantry",px,pz)) return false;
            for (var fighter : army.fighters())
                if (fighter.distance2(px,pz) < 1) return false;
        }
        return true;
    }

    private void finish(long time, boolean lost, General general, Consumer<String> message) {
        phase = lost ? Phase.LOST : Phase.HELD;
        changed = time;
        general.startAt(Math.max(time+MINUTE,general.nextOperation()));
        message.accept(lost ? "Внешний двор потерян · можно отбить знамя" : "Внешний двор удержан · передышка");
    }

    public void validate(long time, BattleMap map, Front front, Army army) {
        if (flag < 0 || flag >= front.flags().size() || front.flag(flag).x != x || front.flag(flag).z != z
                || map.flags().stream().noneMatch(p -> p.x()==approachX && p.z()==approachZ)
                || phase == null || character == null || changed < 0 || changed > time || squads.size() > 2
                || phase == Phase.ORIENT && (changed != 0 || !squads.isEmpty() || time >= 2 * MINUTE)
                || phase == Phase.PATROL && (changed < MINUTE || changed > 2 * MINUTE
                    || changed % SECOND != 0 || squads.size() != 1 || time >= assaultAt())
                || phase == Phase.ASSAULT && (changed != assaultAt() || squads.isEmpty() || time >= 8 * MINUTE)
                || !active() && changed < MINUTE
                || squads.stream().distinct().count() != squads.size()
                || squads.stream().anyMatch(id -> army.squad(id) == null ? !army.wasIssued(id) : army.squad(id).human))
            throw new IllegalArgumentException("Invalid opening battle");
    }
}
