package ru.lastbahmut.medical;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Time advances only on a campaign tick. Work is exclusive at both ends, so two medics
 * cannot consume two kits for one action. Arrivals are sorted by medical urgency.
 */
public final class MedicalStation {
    public static final int DOWN_TICKS = 30 * 20;
    public static final int EVACUATION_TICKS = 8 * 60 * 20;
    public static final int TREATMENT_TICKS = 60 * 20;

    public enum State { DOWN, STABLE, CARRIED, RIDING, QUEUED, TREATMENT, ACTIVE, DEAD }

    public record Patient(String id, State state, int deadline, String wagon,
                          int admittedAt, boolean fieldReviveUsed, int healthPercent) {
        public boolean transportable() { return state == State.STABLE || state == State.CARRIED; }

        Patient move(State next, String carrier) {
            return new Patient(id, next, deadline, carrier, admittedAt, fieldReviveUsed, healthPercent);
        }
    }

    private record Work(String helper, int due, boolean revive) {}

    private final Map<String, Patient> patients = new LinkedHashMap<>();
    private final Map<String, Work> tasks = new LinkedHashMap<>();
    private final int beds;
    private int kits;
    private int bandages;
    private int clock;

    public MedicalStation(int beds, int kits, int bandages) {
        if (beds < 0 || kits < 0 || bandages < 0) throw new IllegalArgumentException("Invalid hospital");
        this.beds = beds;
        this.kits = kits;
        this.bandages = bandages;
    }

    public int clock() { return clock; }
    public int kits() { return kits; }
    public int bandages() { return bandages; }
    public int freeBeds() {
        int free = beds;
        for (Patient p : patients.values()) if (p.state == State.TREATMENT) free--;
        return free;
    }

    public Patient get(String id) { return patients.get(id); }
    public List<Patient> roster() { return List.copyOf(patients.values()); }

    public boolean down(String id) {
        Patient p = get(id);
        if (id.isBlank() || (p != null && p.state != State.ACTIVE)) return false;
        patients.put(id, new Patient(id, State.DOWN, clock + DOWN_TICKS, null, -1,
                p != null && p.fieldReviveUsed, 0));
        return true;
    }

    /** Import an already bandaged patient at scenario start, preserving their remaining time. */
    public void admitToRoster(String id, int remaining) {
        if (id.isBlank() || patients.containsKey(id) || remaining <= 0 || remaining > EVACUATION_TICKS)
            throw new IllegalArgumentException("Invalid prior treatment");
        patients.put(id, new Patient(id, State.STABLE, clock + remaining, null, -1, false, 0));
    }

    public boolean stabilize(String id, String helper, boolean medic) {
        Patient p = get(id);
        return p != null && p.state == State.DOWN && bandages > 0
                && begin(id, helper, medic ? 60 : 100, false);
    }

    public boolean revive(String id, String medic) {
        Patient p = get(id);
        return p != null && p.state == State.STABLE && !p.fieldReviveUsed && kits > 0
                && begin(id, medic, 160, true);
    }

    private boolean begin(String id, String helper, int duration, boolean revive) {
        if (helper.isBlank() || helper.equals(id) || tasks.containsKey(id)
                || tasks.values().stream().anyMatch(a -> helper.equals(a.helper))) return false;
        tasks.put(id, new Work(helper, clock + duration, revive));
        return true;
    }

    public boolean interrupt(String helper) {
        return tasks.values().removeIf(work -> work.helper.equals(helper));
    }

    public boolean carry(String id, int bearers) {
        Patient p = get(id);
        if (p == null || p.state != State.STABLE || bearers < 2) return false;
        tasks.remove(id);
        patients.put(id, p.move(State.CARRIED, null));
        return true;
    }

    public boolean board(String id, String wagon) {
        Patient p = get(id);
        if (p == null || !p.transportable() || wagon.isBlank()) return false;
        tasks.remove(id);
        patients.put(id, p.move(State.RIDING, wagon));
        return true;
    }

    /** Survivors at the wreck keep their original deadlines. */
    public void wreck(String wagon) {
        patients.replaceAll((id, p) -> p.state == State.RIDING && wagon.equals(p.wagon)
                ? p.move(State.STABLE, null) : p);
    }

    public boolean giveUp(String id) {
        Patient p = get(id);
        if (p == null || p.state == State.DEAD || p.state == State.ACTIVE || p.state == State.TREATMENT)
            return false;
        tasks.remove(id);
        patients.put(id, p.move(State.DEAD, null));
        return true;
    }

    /** The caller supplies only confirmed unloads, never predicted arrival times. */
    public void tick(Collection<String> arrivals) {
        clock++;
        var work = tasks.entrySet().iterator();
        while (work.hasNext()) {
            var entry = work.next();
            Work action = entry.getValue();
            if (action.due > clock) continue;
            work.remove();
            Patient p = get(entry.getKey());
            if (action.revive && p.state == State.STABLE && kits > 0) {
                kits--;
                patients.put(p.id, new Patient(p.id, State.ACTIVE, -1, null, -1, true, 40));
            } else if (!action.revive && p.state == State.DOWN && bandages > 0) {
                bandages--;
                patients.put(p.id, new Patient(p.id, State.STABLE, clock + EVACUATION_TICKS,
                        null, -1, p.fieldReviveUsed, 0));
            }
        }
        for (String id : arrivals) {
            Patient p = get(id);
            if (p != null && (p.state == State.RIDING || p.transportable())) {
                tasks.remove(id);
                patients.put(id, p.move(State.QUEUED, null));
            }
        }

        List<Patient> queue = new ArrayList<>();
        int available = beds;
        for (Patient p : patients.values()) {
            if (p.state == State.TREATMENT) {
                if (p.admittedAt + TREATMENT_TICKS <= clock) {
                    patients.put(p.id, new Patient(p.id, State.ACTIVE, -1, null, p.admittedAt, false, 100));
                } else available--;
            } else if (p.state == State.QUEUED) queue.add(p);
        }
        queue.sort(Comparator.comparingInt(Patient::deadline).thenComparing(Patient::id));
        for (Patient p : queue) {
            if (available == 0 || kits == 0) break;
            available--;
            kits--;
            patients.put(p.id, new Patient(p.id, State.TREATMENT, -1, null, clock, false, 0));
        }

        for (Patient p : patients.values()) {
            if (p.deadline >= 0 && p.deadline <= clock && p.state != State.DEAD) giveUp(p.id);
        }
    }
}
