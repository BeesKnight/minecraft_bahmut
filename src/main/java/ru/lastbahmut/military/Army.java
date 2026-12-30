package ru.lastbahmut.military;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import ru.lastbahmut.strategy.Retreat;

/** Owner of troop identity, squad membership and sergeant succession for both sides. */
public final class Army {
    public static final String GUARD = "@guard", ENEMY = "@enemy";
    public static final Set<String> ORDERS = Set.of("hold", "follow", "assault", "retreat", "patrol", "cover");
    private static final Set<String> ROLES = Set.of("infantry", "archer", "heavy", "vindicator",
        "pillager", "sapper", "spider", "witch", "ravager", "gunner");

    public static final class Fighter {
        public final long id, squad;
        public final boolean human;
        public final String role;
        public double x, z, health = 20;
        public int arrows = 24;
        public int remedies;
        public long nextStrike;
        public transient long healedAt;
        public transient double targetX, targetZ;
        public double shelterX, shelterZ;
        public long shelterUntil;
        public transient boolean local;

        private Fighter(long id, Squad unit, String role, double x, double z) {
            this.id = id;
            this.squad = unit.id;
            this.human = unit.human;
            this.role = role;
            if (role.equals("witch")) remedies = 5;
            this.x = targetX = x;
            this.z = targetZ = z;
        }

        public boolean archer() { return role.equals("archer") || role.equals("pillager"); }
        public boolean heavy() { return role.equals("heavy") || role.equals("ravager"); }
        public boolean gunner() { return role.equals("gunner"); }
        public boolean sapper() { return role.equals("sapper"); }
        public boolean siege() { return sapper() || role.equals("ravager"); }
        public double strength() {
            double weight = switch (role) {
                case "heavy" -> 1.5;
                case "ravager" -> 2.5;
                case "vindicator" -> 1.2;
                case "archer", "pillager" -> arrows == 0 ? .7 : 1;
                default -> 1;
            };
            return health / 20 * weight;
        }
        public double distance2(double tx, double tz) {
            double dx = tx-x, dz = tz-z;
            return dx*dx + dz*dz;
        }
    }

    public static final class Squad {
        public final long id;
        public final String owner;
        public final boolean human;
        public final List<Long> members = new ArrayList<>();
        public long leader, replaceAt, resumeAt;
        public Approach approach;
        public String action = "hold";
        public double x, z, originX, originZ;
        public int initial;
        public boolean patrolBack;
        public Retreat morale = new Retreat();
        public boolean pinned() { return action.equals("hold") || action.equals("cover"); }
        public boolean assault() { return action.equals("assault"); }
        public boolean retreating() { return action.equals("retreat"); }
        public boolean guard() { return owner.equals(GUARD) || owner.equals(ENEMY) && pinned(); }

        private Squad(long id, String owner, int count, double x, double z) {
            this.id = id;
            this.owner = owner;
            human = !owner.equals(ENEMY);
            initial = count;
            this.x = originX = x;
            this.z = originZ = z;
        }

        public void issue(String order, double tx, double tz, Fighter at) {
            if (!ORDERS.contains(order)) throw new IllegalArgumentException("Неизвестный приказ");
            approach=null;
            action = order;
            x = tx;
            z = tz;
            originX = at.x;
            originZ = at.z;
            patrolBack = false;
            initial = members.size();
            morale = new Retreat();
        }
    }

    private final Map<Long,Fighter> fighters = new LinkedHashMap<>();
    private final Map<Long,Squad> squads = new LinkedHashMap<>();
    private long next = 1;
    private int humans, humanLosses, enemyLosses;
    private transient Consumer<Fighter> onLoss;
    public void onLoss(Consumer<Fighter> handler) { onLoss = handler; }
    public boolean wasIssued(long id) { return id > 0 && id < next && fighter(id) == null && squad(id) == null; }
    /** A validated hospital entry owns the ID until its single discharge. */
    public void recover(long id) {
        if (!wasIssued(id) || humanLosses == 0) throw new IllegalStateException("Нет раненого " + id);
        humanLosses--;
    }
    public Collection<Fighter> fighters() { return fighters.values(); }
    public Collection<Squad> squads() { return squads.values(); }
    public Squad squad(long id) { return squads.get(id); }
    public Fighter fighter(long id) { return fighters.get(id); }
    public int count(boolean human) { return human ? humans : fighters.size()-humans; }
    public int losses(boolean human) { return human ? humanLosses : enemyLosses; }

    public Squad form(String owner, int count, double x, double z, boolean equipped) {
        if (count < 1 || count > 16) throw new IllegalArgumentException("Состав отряда");
        List<String> roles = new ArrayList<>(count);
        for (int i=0;i<count;i++)
            roles.add(!equipped ? "infantry" : i % 4 == 0 ? "heavy" : i % 4 == 3 ? "archer" : "infantry");
        return form(owner,roles,x,z);
    }

    public Squad form(String owner, List<String> roles, double x, double z) {
        int count = roles.size();
        if (count < 1 || count > 16 || owner == null || owner.isBlank() || !ROLES.containsAll(roles))
            throw new IllegalArgumentException("Состав отряда");
        Squad s = new Squad(next++, owner, count, x, z);
        squads.put(s.id, s);
        for (int i = 0; i < count; i++) {
            String role = roles.get(i);
            Fighter soldier = new Fighter(next++, s, role, x + (i % 5 - 2), z + i / 5 * (s.human ? 1 : -1));
            if (s.human) humans++;
            s.members.add(soldier.id);
            fighters.put(soldier.id, soldier);
        }
        s.leader = s.members.getFirst();
        return s;
    }

    public Fighter lead(Squad squad) {
        return fighters.get(squad.leader == 0 ? squad.members.getFirst() : squad.leader);
    }

    public void kill(long id, long time, Consumer<String> message) {
        Fighter f = fighters.remove(id);
        if (f == null) return;
        if (f.human) { humans--; humanLosses++; } else enemyLosses++;
        Squad s = squads.get(f.squad);
        s.members.remove(id);
        if (s.members.isEmpty()) {
            squads.remove(s.id);
            if (s.human) message.accept("Отряд №" + s.id + " потерян");
        } else if (s.leader == id) {
            s.leader = 0;
            s.replaceAt = time + 100;
        }
        if (onLoss != null) onLoss.accept(f);
    }

    public void successors(long time, Consumer<String> message) {
        for (Squad s : squads.values()) if (s.leader == 0 && s.replaceAt <= time) {
            s.leader = s.members.getFirst();
            if (s.human) message.accept("Новый сержант отряда №" + s.id + " продолжает приказ");
        }
    }

    public int dismiss(Squad s) {
        if (squads.remove(s.id) == null) return 0;
        for (long id : s.members) fighters.remove(id);
        if (s.human) humans -= s.members.size();
        return s.members.size();
    }

    public void validate(int width, int length) {
        int members = 0, friendly = 0;
        Set<Long> known = new java.util.HashSet<>();
        if (next < 1 || humanLosses < 0 || enemyLosses < 0) throw new IllegalArgumentException("Реестр армии");
        for (Squad s : squads.values()) {
            if (s.id < 1 || s.id >= next || s != squads.get(s.id) || !known.add(s.id)
                    || s.members.isEmpty() || s.initial < s.members.size() || s.initial > 16
                    || s.owner.isBlank() || s.owner.length() > 128 || s.human == s.owner.equals(ENEMY)
                    || !ORDERS.contains(s.action) || (s.leader != 0 && !s.members.contains(s.leader))
                    || (s.leader == 0 && s.replaceAt <= 0) || s.morale == null || s.resumeAt < 0
                    || !(s.x >= 0 && s.x < width && s.z >= 0 && s.z < length)
                    || !(s.originX >= 0 && s.originX < width && s.originZ >= 0 && s.originZ < length))
                throw new IllegalArgumentException("Повреждён отряд " + s.id);
            for (long id : s.members) {
                Fighter f = fighter(id);
                if (f == null || f.id != id || id < 1 || id >= next || !known.add(id)
                        || f.human != s.human || f.squad != s.id || !ROLES.contains(f.role)
                        || f.nextStrike < 0 || (f.nextStrike > 0 && !f.siege())
                        || f.remedies < 0 || f.remedies > (f.role.equals("witch") ? 5 : 0)
                        || f.arrows < 0 || f.arrows > 24 || !(f.health > 0 && f.health <= 20)
                        || !(f.x >= 0 && f.x < width && f.z >= 0 && f.z < length))
                    throw new IllegalArgumentException("Повреждён боец " + id);
                f.targetX = f.x;
                f.targetZ = f.z;
                members++;
                if (f.human) friendly++;
            }
        }
        if (members != fighters.size() || friendly != humans) throw new IllegalArgumentException("Расхождение численности");
    }
}
