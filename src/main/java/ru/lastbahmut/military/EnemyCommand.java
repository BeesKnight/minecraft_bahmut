package ru.lastbahmut.military;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import ru.lastbahmut.front.Front;
import ru.lastbahmut.maps.BattleMap;
import ru.lastbahmut.military.Army.Fighter;
import ru.lastbahmut.military.Army.Squad;

/** Ranks are appointments to existing fighters. A dead commander never creates a replacement body. */
public final class EnemyCommand {
    private long general, succeedsAt, crewDue;
    private int changes;
    private final List<Long> officers = new ArrayList<>(), crew = new ArrayList<>();

    public EnemyCommand(Army army) {
        for (Fighter f : army.fighters()) if (f.gunner()) crew.add(f.id);
        for (Squad s : army.squads()) if (!s.human && s.guard() && s.leader != 0 && !army.lead(s).gunner()) {
            if (general == 0) general = s.leader;
            else nominate(army.lead(s));
        }
        // A small starting garrison can have only one squad.
        for (Fighter f : army.fighters()) if (officers.size() < 2 && !f.human && !f.gunner()) {
            if (general == 0) general = f.id;
            else nominate(f);
        }
    }

    public boolean active() { return general != 0; }
    public boolean commands(long id) { return id > 0 && general == id; }
    public boolean officer(long id) { return officers.contains(id); }
    public List<Long> gunners() { return List.copyOf(crew); }
    public int temperament(long seed) { return Math.floorMod(seed + general,3)-1; }
    public String report(long time) {
        String state = active() ? "Генерал №" + general : succeedsAt == 0 ? "Последний приказ"
            : "Преемство через " + Math.ceilDiv(succeedsAt-time,20) + " с";
        return state + " • офицеров " + officers.size() + " • смен " + changes + " • расчёт " + crew.size() + "/2";
    }

    public void nominate(Fighter soldier) {
        if (soldier.human || soldier.gunner() || soldier.siege() || soldier.role.equals("spider")
                || soldier.role.equals("witch") || commands(soldier.id) || officer(soldier.id) || officers.size() >= 5) return;
        officers.add(soldier.id);
    }

    public void lost(long id, long time) {
        if (commands(id)) {
            general = 0;
            succeedsAt = time + 600;
        }
        officers.remove(Long.valueOf(id));
        if (crew.remove(Long.valueOf(id))) crewDue = time + 3600;
    }

    public void tick(Army army, BattleMap map, Front front, long time) {
        if (!active() && succeedsAt != 0 && time >= succeedsAt) {
            succeedsAt = 0;
            if (!officers.isEmpty()) {
                general = officers.removeFirst();
                changes++;
            }
        }
        if (!active() || time%100 != 0) return;
        var chief = army.fighter(general);
        Squad escort = army.squad(chief.squad);
        if (!escort.guard()) return; // A field officer takes command where he was posted.
        var rear = map.spawn(false);
        if (chief.health <= 8 && (escort.x != rear.x() || escort.z != rear.z())) {
            escort.issue("cover",rear.x(),rear.z(),chief);
        } else if (chief.health > 8 && front.lost(Front.MOB) > 0) {
            for (var p : front.magnets()) if (p.owner() == Front.MOB && !p.disabled()) {
                if (escort.x != p.x || escort.z != p.z-8) escort.issue("hold",p.x,p.z-8,chief);
                break;
            }
        }
    }

    public int replacements(long time) { return active() && time >= crewDue ? 2-crew.size() : 0; }

    /** The caller pays for this transfer before calling it, including replacements. */
    public void assign(Army army, BattleMap map, BattleMap.Point emplacement, int number) {
        if (number < 0 || number > 2-crew.size()) throw new IllegalArgumentException("Численность расчёта");
        var rear = map.spawn(false);
        for (int i=0;i<number;i++) {
            var team = army.form(Army.ENEMY,List.of("gunner"),rear.x(),rear.z());
            int tx = emplacement.x()+2;
            if (!crew.isEmpty() && army.squad(army.fighter(crew.getFirst()).squad).x == tx) tx++;
            team.issue("hold",tx,emplacement.z()+3,army.lead(team));
            crew.add(team.leader);
        }
    }

    public void validate(Army army,long time) {
        if (general < 0 || (active() && succeedsAt != 0) || changes < 0 || changes > army.losses(false)
                || succeedsAt < 0 || (succeedsAt != 0 && (succeedsAt <= time || succeedsAt > time+600))
                || crewDue < 0 || crewDue > time+3600 || officers.size() > 5 || crew.size() > 2
                || (!active() && succeedsAt == 0 && !officers.isEmpty()))
            throw new IllegalArgumentException("Повреждён штаб");
        Set<Long> known = new HashSet<>();
        if (active()) verify(army,known,general,false);
        for (long id : officers) verify(army,known,id,false);
        for (long id : crew) verify(army,known,id,true);
        for (Fighter f : army.fighters()) if (f.gunner() && !crew.contains(f.id))
            throw new IllegalArgumentException("Артиллерист без расчёта");
    }

    private static void verify(Army army,Set<Long> known,long id,boolean gunner) {
        var f = army.fighter(id);
        if (!known.add(id) || f == null || f.human || f.gunner() != gunner || (gunner && !army.squad(f.squad).guard()))
            throw new IllegalArgumentException("Утрачен боец штаба или расчёта");
    }
}
