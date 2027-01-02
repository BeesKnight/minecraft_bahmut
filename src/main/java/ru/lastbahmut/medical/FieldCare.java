package ru.lastbahmut.medical;

import java.util.Set;
import java.util.function.Supplier;

/**
 * One casualty owns all work on it. The caller advances only while the match runs and supplies
 * reach and inventory checks for the assigned helper. Only a completion event consumes an item.
 */
public final class FieldCare {
    public enum Phase { BLEEDING, STABLE, IN_BED, RECOVERED, LOST }
    public enum Event { NONE, INTERRUPTED, BANDAGED, REVIVED, DISCHARGED, DIED }
    public record Step(int remaining, Event event) {}

    private Phase phase = Phase.BLEEDING;
    private String helper;
    private int work;
    private String lead;
    private String partner;
    private String bed;

    public Phase phase() { return phase; }
    public String helper() { return helper; }
    public String lead() { return lead; }
    public String partner() { return partner; }
    public String bed() { return bed; }
    public int work() { return work; }
    public boolean occupied(String id) { return id.equals(helper) || id.equals(lead) || id.equals(partner); }

    public boolean begin(String player, boolean medic, boolean previouslyRevived) {
        if (player.isBlank() || helper != null || lead != null) return false;
        if (phase == Phase.BLEEDING) work = medic ? 60 : 100;
        else if (phase == Phase.STABLE && medic && !previouslyRevived) work = 160;
        else return false;
        helper = player;
        return true;
    }

    public boolean carry(String player) {
        if (player.isBlank() || phase != Phase.STABLE || helper != null || occupied(player)) return false;
        if (lead == null) lead = player;
        else if (partner == null) partner = player;
        else return false;
        return true;
    }

    public void release(String player) {
        if (player.equals(helper)) {
            helper = null;
            work = 0;
        }
        if (player.equals(lead)) {
            lead = null;
            partner = null;
        } else if (player.equals(partner)) partner = null;
    }

    /** Check before allocating beds, so a failed field lift does not waste the last evacuation tick. */
    public boolean interruptRevive(int remaining, boolean ready) {
        if (phase != Phase.STABLE || helper == null || ready && (remaining > 1 || work == 1)) return false;
        release(helper);
        return true;
    }

    public boolean canAdmit() {
        return phase == Phase.STABLE && helper == null;
    }

    /** A trained soldier has already spent the dressing after uninterrupted contact. */
    public int stabilizeByMedic() {
        if(phase!=Phase.BLEEDING || helper!=null)throw new IllegalStateException("Нет свободного раненого");
        phase=Phase.STABLE;
        return MedicalStation.EVACUATION_TICKS;
    }

    /** Only the winning admission can debit the ward. A failed payment leaves both the
     * stretcher and the shared set of player/NPC beds untouched. */
    public Rescue.Supply admit(String place, Set<String> occupied, Supplier<Rescue.Supply> payment) {
        if (!canAdmit() || place.isBlank() || occupied.contains(place)) return Rescue.Supply.MISSING;
        var paid = payment.get();
        if (paid == null || paid == Rescue.Supply.MISSING) return Rescue.Supply.MISSING;
        occupied.add(place);
        phase = Phase.IN_BED;
        bed = place;
        clear();
        return paid;
    }

    private void clear() {
        helper = null;
        lead = null;
        partner = null;
        work = 0;
    }

    public Step tick(int remaining, boolean helperReady) {
        if (remaining <= 0 || phase == Phase.RECOVERED || phase == Phase.LOST)
            throw new IllegalStateException("Inactive casualty");
        Event result = Event.NONE;
        if (helper != null) {
            if (!helperReady) {
                clear();
                result = Event.INTERRUPTED;
            } else if (--work == 0) {
                clear();
                if (phase == Phase.BLEEDING) {
                    phase = Phase.STABLE;
                    return new Step(MedicalStation.EVACUATION_TICKS, Event.BANDAGED);
                }
                phase = Phase.RECOVERED;
                return new Step(0, Event.REVIVED);
            }
        }
        if (remaining > 1) return new Step(remaining - 1, result);
        clear();
        if (phase == Phase.IN_BED) {
            phase = Phase.RECOVERED;
            bed = null;
            return new Step(0, Event.DISCHARGED);
        }
        phase = Phase.LOST;
        return new Step(0, Event.DIED);
    }
}
