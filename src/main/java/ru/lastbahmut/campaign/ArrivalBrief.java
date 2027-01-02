package ru.lastbahmut.campaign;

import java.util.List;
import ru.lastbahmut.solo.WinterGoals;

/** Only the arrival's own wing, its vacant tasks and the approaches known to the team. */
public record ArrivalBrief(int wing, WinterGoals.Route target, List<Integer> vacancies,
                           List<WinterGoals.Route> routes) {
    public ArrivalBrief {
        vacancies = List.copyOf(vacancies);
        routes = List.copyOf(routes);
    }
}
