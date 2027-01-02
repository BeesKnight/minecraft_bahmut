package ru.lastbahmut.military;

/** Persistent history keyed by the army ID. Current health and equipment belong to the live fighter. */
public final class ServiceRecord {
    public enum State { SERVING, WOUNDED, RESERVE, DEAD, STAFF, RELEASED }
    public record View(long id, String name, int variant, String role, String duty, boolean sergeant,
                       long squad, long service, int wounds, int tours, State state) {}

    private static final String[] NAMES = {
        "Иван", "Андрей", "Павел", "Егор", "Семён", "Лев", "Михаил", "Степан", "Данила", "Пётр"
    };
    private static final String[] SURNAMES = {
        "Соколов", "Лукич", "Громов", "Зорин", "Ветров", "Орлов", "Белов", "Мельник", "Кравцов", "Савин"
    };

    final long id;
    final boolean human;
    final String role, duty;
    State state;
    private long squad, service;
    private boolean sergeant;
    private int wounds, tours;
    boolean hasServed() { return tours > 0; }

    ServiceRecord(long id, boolean human, String role, String duty) {
        this.id = id;
        this.human = human;
        this.role = role;
        this.duty = duty;
        state = State.STAFF;
    }

    void enlist(Army.Fighter fighter) {
        if (fighter.id != id || fighter.human != human || !role.equals(fighter.role)
                || !java.util.Objects.equals(duty, fighter.duty)
                || (tours > 0 && state != State.RESERVE))
            throw new IllegalStateException("Должность уже занята");
        squad = fighter.squad;
        tours++;
        state = State.SERVING;
    }

    void leave(Army.Fighter fighter, boolean leader, boolean casualty) {
        service = fighter.service;
        sergeant = leader;
        if (casualty) wounds++;
        state = casualty ? State.WOUNDED : State.RESERVE;
    }

    View view(Army.Fighter fighter, boolean leader) {
        String name = NAMES[(int)(id % NAMES.length)] + " "
                + SURNAMES[(int)(id / NAMES.length % SURNAMES.length)];
        return new View(id, name, Math.floorMod(Long.hashCode(id), 6), role, duty,
                fighter == null ? sergeant : leader, squad, fighter == null ? service : fighter.service,
                wounds, tours, state);
    }

    void validate(Army.Fighter fighter, long next) {
        if (state == null || role == null || role.isBlank() || service < 0 || tours < 0 || wounds < 0
                || (state == State.SERVING) != (fighter != null)
                || state != State.DEAD && (tours == 0) != (state == State.STAFF || state == State.RELEASED)
                || (tours > 0 && (squad < 1 || squad >= next))
                || (fighter != null && (fighter.squad != squad || fighter.human != human
                    || !role.equals(fighter.role) || !java.util.Objects.equals(fighter.duty, duty))))
            throw new IllegalArgumentException("Повреждена история службы №" + id);
    }
}
