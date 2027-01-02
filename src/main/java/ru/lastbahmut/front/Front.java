package ru.lastbahmut.front;

import ru.lastbahmut.maps.Grid;
import ru.lastbahmut.maps.MagnetRoom;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.IntStream;
import java.util.function.Consumer;

/** Capture progress uses campaign ticks exclusively. Index order matches BattleMap.flags(). */
public final class Front {
    public static final int HUMAN = 1, MOB = -1, NEUTRAL = 0;
    public static final int FLAG = 1200, MAGNET = 600;
    public static final int PLANT = 100;
    private static final int GRACE = 100;

    public static final class Point {
        public final String id;
        public final int x, z;
        public final boolean magnet;
        private int owner, challenger, progress, plant, away;
        private long started, captured;
        private boolean disabled, supplied;
        private transient int human, mob, attackHuman, attackMob;
        private boolean disputed;

        public Point(String id, int x, int z, boolean magnet, int owner) {
            this.id = id;
            this.x = x;
            this.z = z;
            this.magnet = magnet;
            this.owner = owner;
            this.supplied = owner != NEUTRAL;
        }

        public int owner() { return owner; }
        public long capturedAt() { return captured; }
        public boolean disabled() { return disabled; }
        public boolean supplied() { return supplied; }
        public int progress() { return progress; }
        public int planting() { return plant; }
        public int challenger() { return challenger; }
        public boolean disputed() { return disputed; }
        public int required() { return magnet ? MAGNET : FLAG; }
        public boolean contested() { return challenger != NEUTRAL && (magnet || plant == PLANT); }
        public boolean ready(long time) {
            return supplied && !disputed && !contested() && (captured == 0 || time - captured >= 600);
        }

        private void count(boolean friendly, boolean assault) {
            if (disabled) return;
            if (friendly) {
                human++;
                if (!magnet || assault) attackHuman++;
            } else {
                mob++;
                if (!magnet || assault) attackMob++;
            }
        }

        private void reset() {
            challenger = progress = plant = away = 0;
            started = 0;
        }

        private String magnetName() {
            return MagnetRoom.of(id).title+(owner==HUMAN?" · наша крепость":" · крепость противника");
        }

        private void advance(long now, Consumer<String> message) {
            disputed=human>0 && mob>0;
            if (disabled) return;
            boolean humanCan = owner != HUMAN && attackHuman > 0;
            boolean mobCan = owner != MOB && attackMob > 0;
            if (challenger == NEUTRAL) {
                if (humanCan && mob == 0) challenger = HUMAN;
                else if (mobCan && human == 0) challenger = MOB;
                else return;
                started = now;
                if (magnet) message.accept("Тревога у магнетита · " + magnetName() + " (" + x + ", " + z + ")");
            }
            if (!(challenger == HUMAN ? humanCan : mobCan)) {
                if (!magnet && plant < PLANT) reset();
                else if (++away >= GRACE) {
                    progress = Math.max(0, progress - 2);
                    if (progress == 0) reset();
                }
                return;
            }
            away = 0;
            if (human > 0 && mob > 0) return;
            if (!magnet && plant < PLANT) {
                if (++plant == PLANT) message.accept("Бой за знамя " + id);
                return;
            }
            if (++progress != required()) return;
            if (magnet) {
                disabled = true;
                supplied = false;
                message.accept("Отключён магнетит · " + magnetName());
            } else {
                owner = challenger;
                captured = now;
                message.accept((owner == HUMAN ? "Союзники взяли " : "Противник занял ") + id);
                reset();
            }
        }

        private boolean valid(Point geometry, long now) {
            return geometry.id.equals(id) && magnet == geometry.magnet && x == geometry.x && z == geometry.z
                && owner >= -1 && owner <= 1 && challenger >= -1 && challenger <= 1
                && (!magnet || owner == geometry.owner) && (!disabled || magnet)
                && progress >= 0 && progress <= required() && disabled == (progress == required())
                && plant >= 0 && plant <= PLANT && away >= 0 && away <= GRACE + MAGNET
                && started >= 0 && started <= now && captured >= 0 && captured <= now
                && (challenger != NEUTRAL || (progress == 0 && plant == 0 && started == 0))
                && (challenger == NEUTRAL || challenger != owner)
                && (!disputed || now > 0 && !disabled);
        }
    }

    private final List<Point> flags = new ArrayList<>(), magnets = new ArrayList<>();
    private boolean bridgeOpen = true, decisive;
    private final int crossing;
    private final Set<Integer> blocked = new LinkedHashSet<>();
    private transient SupplyGraph graph;
    private int winner, humanGains, mobGains;
    public int gains(boolean human) { return human?humanGains:mobGains; }
    private final boolean humanPriority;

    private transient ru.lastbahmut.maps.BattleMap map;
    /** Local projections supply real height and line of sight. Virtual troops use the navigation floor. */
    @FunctionalInterface
    public interface Access {
        boolean inside(Point point, double x, double z, String player, long fighter);
    }
    private transient Access access, flagAccess;
    public void access(Access check) { access=check; }
    public void flagAccess(Access check) { flagAccess=check; }

    public static boolean room(double feetY, boolean clear) {
        return clear && feetY>=63.5 && feetY<65.5;
    }

    public Front(boolean humanPriority, ru.lastbahmut.maps.BattleMap map) {
        this(humanPriority,map.point("bridge").z());
        this.map=map;
    }

    public int slot(int x,int z) {
        return map==null ? Grid.slot(x,z,500,600) : Grid.slot(x,z,map);
    }

    public Front(boolean humanPriority, int bridgeZ) {
        this.humanPriority = humanPriority;
        this.crossing = bridgeZ;
    }

    public void addFlag(int x, int z, int owner) {
        graph = null;
        flags.add(new Point("flag" + flags.size(), x, z, false, owner));
    }

    public void addMagnet(boolean human, int index, int x, int z) {
        magnets.add(new Point((human ? "human" : "mob") + index, x, z, true, human ? HUMAN : MOB));
    }

    public boolean decisiveTick() {
        return decisive;
    }

    public boolean bridgeOpen() { return bridgeOpen; }
    public void bridge(boolean open) {
        if (open == bridgeOpen) return;
        bridgeOpen = open;
        supply();
    }
    public int winner() { return winner; }
    public List<Point> flags() { return List.copyOf(flags); }
    public List<Point> magnets() { return List.copyOf(magnets); }
    public Point flag(int index) { return flags.get(index); }
    public int lost(int side) {
        int count = 0;
        for (Point point : magnets) if (point.owner == side && point.disabled) count++;
        return count;
    }

    public void present(double x, double z, boolean human, boolean assault) {
        present(x,z,human,assault,null,0);
    }

    /** Reuse the authoritative floor and sight check for the attacker's objective and HUD. */
    public boolean inRoom(Point point,double x,double z,String player,long fighter) {
        return point.magnet && MagnetRoom.of(point.id).contains(x-point.x,z-point.z)
                && (access==null || access.inside(point,x,z,player,fighter));
    }

    /** Use the same physical test for occupation, contesting and individual capture credit. */
    public boolean inFlag(Point point,double x,double z,String player,long fighter) {
        if (point.magnet || !Double.isFinite(x) || !Double.isFinite(z)) return false;
        double dx = x - point.x, dz = z - point.z;
        return dx*dx + dz*dz <= 144 && (flagAccess == null || flagAccess.inside(point,x,z,player,fighter));
    }

    public void present(double x,double z,boolean human,boolean assault,String player,long fighter) {
        if(winner != NEUTRAL || !Double.isFinite(x) || !Double.isFinite(z))return;
        for (Point p : flags) if (inFlag(p,x,z,player,fighter)) p.count(human, assault);
        for(Point p:magnets)if(!p.disabled && inRoom(p,x,z,player,fighter))p.count(human,assault);
    }

    public void advance(long now, Consumer<String> message) {
        decisive=false;
        if (winner != NEUTRAL) return;
        boolean changed = false;
        for (Point point : flags) {
            int before = point.owner;
            point.advance(now, message);
            if (point.owner != before) {
                if(point.owner==HUMAN)humanGains++; else mobGains++;
                changed=true;
            }
            clear(point);
        }
        if (changed) supply();
        long humanStart = Long.MAX_VALUE, mobStart = Long.MAX_VALUE;
        for (Point p : magnets) {
            boolean before = p.disabled;
            int previous=p.progress;
            p.advance(now, message);
            if(previous<MAGNET-20 && p.progress==MAGNET-20) decisive=true;
            if (!before && p.disabled) {
                if (p.owner == MOB) humanStart = Math.min(humanStart, p.started);
                else mobStart = Math.min(mobStart, p.started);
            }
            clear(p);
        }
        boolean humanWon = lost(MOB) == 3, mobWon = lost(HUMAN) == 3;
        if (humanWon && mobWon)
            winner = humanStart == mobStart ? (humanPriority ? HUMAN : MOB) : (humanStart < mobStart ? HUMAN : MOB);
        else if (humanWon || mobWon) winner = humanWon ? HUMAN : MOB;
        if (winner != NEUTRAL) message.accept(winner == HUMAN ? "Победа! Цитадель взята." : "Поражение. Крепость потеряна.");
    }

    private static void clear(Point p) { p.human = p.mob = p.attackHuman = p.attackMob = 0; }

    public record Link(int first, int second, boolean bridge, boolean open) {}
    private record Edge(int target, boolean bridge) {}
    private record SupplyGraph(List<List<Edge>> adjacent, List<Integer> human, List<Integer> mob) {}

    /** Sector order follows the line between the army depots. The bypass is the road crossing off the bridge. */
    private SupplyGraph graph() {
        if (graph != null) return graph;
        int n = flags.size();
        var adjacent = new ArrayList<List<Edge>>(n);
        for (int i = 0; i < n; i++) adjacent.add(new ArrayList<>());
        if (n == 0) return graph = new SupplyGraph(adjacent,List.of(),List.of());
        if (n % 3 != 0) throw new IllegalStateException("Incomplete sector");
        var home = map == null ? null : map.spawn(true);
        var rear = map == null ? null : map.spawn(false);
        double dx = map == null ? 0 : rear.x()-home.x();
        double dz = map == null ? 1 : rear.z()-home.z();
        var along = Comparator.<Integer>comparingDouble(i -> flag(i).x*dx+flag(i).z*dz);
        var across = Comparator.<Integer>comparingDouble(i -> flag(i).x*dz-flag(i).z*dx);
        var ordered = IntStream.range(0,n).boxed().sorted(along).toList();
        var rows = new ArrayList<List<Integer>>();
        for (int i = 0; i < n; i += 3) {
            var row = ordered.subList(i,i+3).stream().sorted(across).toList();
            connect(adjacent,row.get(0),row.get(1),false);
            connect(adjacent,row.get(1),row.get(2),false);
            rows.add(row);
        }
        var bridge = map == null ? null : map.point("bridge");
        var bypass = map == null ? null : map.point("westA");
        double border = map == null ? crossing : bridge.x()*dx+bridge.z()*dz;
        double ford = map == null ? 0 : bypass.x()*dz-bypass.z()*dx;
        for (int i = 1; i < rows.size(); i++) {
            var previous = rows.get(i-1);
            var row = rows.get(i);
            int openLane = 0;
            double nearest = Double.POSITIVE_INFINITY;
            for (int lane = 0; lane < row.size(); lane++) {
                var p = flag(row.get(lane));
                double distance = Math.abs(p.x*dz-p.z*dx-ford);
                if (distance < nearest) {
                    nearest = distance;
                    openLane = lane;
                }
            }
            for (int lane = 0; lane < row.size(); lane++) {
                int from = previous.get(lane), to = row.get(lane);
                var a = flag(from);
                var b = flag(to);
                boolean crosses = a.x*dx+a.z*dz < border && b.x*dx+b.z*dz >= border;
                connect(adjacent,from,to,crosses && lane != openLane);
            }
        }
        return graph = new SupplyGraph(adjacent,rows.getFirst(),rows.getLast());
    }

    private static void connect(List<List<Edge>> adjacent, int a, int b, boolean bridge) {
        adjacent.get(a).add(new Edge(b,bridge));
        adjacent.get(b).add(new Edge(a,bridge));
    }

    private int key(int a,int b) {
        return Math.min(a,b)*flags.size()+Math.max(a,b);
    }

    private boolean linked(int from,Edge edge) {
        return (!edge.bridge || bridgeOpen) && !blocked.contains(key(from,edge.target));
    }

    public List<Link> links() {
        var result = new ArrayList<Link>();
        for (int i = 0; i < flags.size(); i++) {
            for (var edge : graph().adjacent.get(i))
                if (i < edge.target) result.add(new Link(i,edge.target,edge.bridge,linked(i,edge)));
        }
        return List.copyOf(result);
    }

    /** A confirmed change of passability does not alter ownership or move any goods. */
    public boolean supplyLink(int first, int second, boolean open) {
        if (first < 0 || first >= flags.size() || graph().adjacent.get(first).stream()
                .noneMatch(e -> e.target == second)) return false;
        int id = key(first,second);
        boolean changed = open ? blocked.remove(id) : blocked.add(id);
        if (changed) supply();
        return changed;
    }

    public boolean connects(int index) {
        if (graph().human.contains(index)) return true;
        for (var edge : graph().adjacent.get(index))
            if (linked(index,edge) && flag(edge.target).owner==HUMAN && flag(edge.target).supplied) return true;
        return false;
    }

    /** Flood from each rear entry. Losing a road never changes the flag or deletes stock. */
    public void supply() {
        for (Point p : flags) p.supplied = false;
        var network = graph();
        for (int side : new int[]{HUMAN, MOB}) {
            int[] queue = new int[flags.size()];
            int first = 0, last = 0;
            for (int i : side == HUMAN ? network.human : network.mob) {
                if (flags.get(i).owner == side) {
                    flags.get(i).supplied = true;
                    queue[last++] = i;
                }
            }
            while (first < last) {
                int i = queue[first++];
                for (var edge : network.adjacent.get(i)) {
                    if (!linked(i,edge)) continue;
                    Point to = flags.get(edge.target);
                    if (to.owner != side || to.supplied) continue;
                    to.supplied = true;
                    queue[last++] = edge.target;
                }
            }
        }
    }

    public void validate(Front geometry, long now) {
        this.map=geometry.map;
        this.graph=null;
        if (humanPriority != geometry.humanPriority || crossing != geometry.crossing
                || flags.size() != geometry.flags.size() || magnets.size() != 6
                || winner < -1 || winner > 1)
            throw new IllegalArgumentException("Карта кампании не совпадает с сохранением");
        for (int i = 0; i < flags.size(); i++)
            if (!flags.get(i).valid(geometry.flags.get(i), now)) throw new IllegalArgumentException("Повреждён флаг " + i);
        for (int i = 0; i < 6; i++)
            if (!magnets.get(i).valid(geometry.magnets.get(i), now)) throw new IllegalArgumentException("Повреждён магнетит " + i);
        if ((winner == HUMAN && lost(MOB) < 3) || (winner == MOB && lost(HUMAN) < 3)
            || (winner == NEUTRAL && (lost(MOB) == 3 || lost(HUMAN) == 3)))
            throw new IllegalArgumentException("Неверный исход");
        if (blocked == null || blocked.stream().anyMatch(id -> id == null || links().stream()
                .noneMatch(link -> id == key(link.first,link.second))))
            throw new IllegalArgumentException("Неверная связь снабжения");
        supply();
    }
}
