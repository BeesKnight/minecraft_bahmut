package ru.lastbahmut.client.hud;

import java.util.List;
import ru.lastbahmut.api.Board.Mark;
import ru.lastbahmut.api.Board.Arrow;

/** Select only visible, recipient-specific facts. No global command or squad is changed here. */
public final class FieldGoal {
    private FieldGoal() {}

    public static Mark choose(List<Mark> marks, boolean casualty, Mark personal, String ally, boolean assigned,
                              boolean regroup, List<Arrow> squads, long selected) {
        if (casualty) return marks.stream().filter(m -> m.kind().equals("return")).findFirst().orElse(null);
        if (personal != null) return personal;
        Mark priority = null, mission = null, duty = null;
        for (var mark : marks) {
            switch (mark.kind()) {
                case "friend" -> { if (!ally.isEmpty() && ally.equals(mark.label())) return mark; }
                case "priority" -> priority = mark;
                case "mission" -> mission = mark;
                case "duty" -> duty = mark;
            }
        }
        if (regroup) {
            for (var squad : squads) if (squad.id() == selected)
                return new Mark(squad.x(), squad.z(), Long.toString(selected), Mark.ALLY, "regroup");
        }
        if (priority != null) return priority; // Even a friendly position may have a deliberate defence order.
        if (mission != null && (!assigned || mission.labelKey().equals("lastbahmut.04.solo.push")
                || mission.labelKey().startsWith("lastbahmut.04.solo.winter."))) {
            for (var mark : marks) if (mark.friendlyFlag() && mark.x() == mission.x() && mark.z() == mission.z())
                return duty!=null && (duty.x()!=mark.x() || duty.z()!=mark.z()) ? duty : null;
        }
        return mission!=null?mission:duty;
    }
}
