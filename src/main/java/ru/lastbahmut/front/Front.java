package ru.lastbahmut.front;

import ru.lastbahmut.maps.Grid;
import ru.lastbahmut.maps.MagnetRoom;
import java.util.ArrayList;
import java.util.List;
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
        private transient boolean disputed;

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
            return supplied && !contested() && (captured == 0 || time - captured >= 600);
        }

        private void count(double px, double pz, boolean friendly, boolean assault) {
            double dx = px - x, dz = pz - z;
            if (disabled || !magnet && dx * dx + dz * dz > 144) return;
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
                && (challenger == NEUTRAL || challenger != owner);
        }
    }

    private final List<Point> flags = new ArrayList<>(), magnets = new ArrayList<>();
    private boolean bridgeOpen = true, decisive;
    private int crossing;
    private int winner, humanGains, mobGains;
    public int gains(boolean human) { return human?humanGains:mobGains; }
    private final boolean humanPriority;

    private transient ru.lastbahmut.maps.BattleMap map;
    /** Local projections supply real height and line of sight. Virtual troops use the navigation floor. */
    @FunctionalInterface
    public interface Access {
        boolean inside(Point point, double x, double z, String player, long fighter);
    }
    private transient Access access;
    public void access(Access check) { access=check; }

    public static boolean room(double feetY, boolean clear) {
        return clear && feetY>=63.5 && feetY<65.5;
    }

    public Front(boolean humanPriority, ru.lastbahmut.maps.BattleMap map) {
        this(humanPriority,map.point("bridge").z(),Grid.depth(map.length()));
        this.map=map;
    }

    public int slot(int x,int z) {
        return map==null ? Grid.slot(x,z,500,600) : Grid.slot(x,z,map);
    }

    public Front(boolean humanPriority, int bridgeZ) {
        this(humanPriority,bridgeZ,200);
    }

    private Front(boolean humanPriority, int bridgeZ,int depth) {
        this.humanPriority = humanPriority;
        this.crossing = (bridgeZ + depth/2) / depth;
    }

    public void addFlag(int x, int z, int owner) {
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

    public void present(double x,double z,boolean human,boolean assault,String player,long fighter) {
        if(!Double.isFinite(x) || !Double.isFinite(z))return;
        for (Point p : flags) p.count(x, z, human, assault);
        for(Point p:magnets)if(!p.disabled && inRoom(p,x,z,player,fighter))p.count(x,z,human,assault);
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

    private boolean linked(int i,int j) {
        if(j<0 || j>=flags.size() || Math.abs(i-j)==1 && i/3!=j/3)return false;
        return bridgeOpen || i/3==j/3 || Math.max(i,j)/3!=crossing || i%3==0;
    }

    public boolean connects(int index) {
        if(index<3)return true;
        for(int j:new int[]{index-3,index-1,index+1,index+3})
            if(linked(index,j) && flag(j).owner==HUMAN && flag(j).supplied)return true;
        return false;
    }

    /** Flood from each rear entry. Losing a road never changes the flag or deletes stock. */
    public void supply() {
        for (Point p : flags) p.supplied = false;
        for (int side : new int[]{HUMAN, MOB}) {
            int[] queue = new int[flags.size()];
            int first = 0, last = 0;
            int base = side == HUMAN ? 0 : flags.size() - 3;
            for (int i = base; i < base + 3; i++) {
                if (flags.get(i).owner == side) {
                    flags.get(i).supplied = true;
                    queue[last++] = i;
                }
            }
            while (first < last) {
                int i = queue[first++];
                for (int j : new int[]{i-3, i-1, i+1, i+3}) {
                    if (!linked(i,j))continue;
                    Point to = flags.get(j);
                    if (to.owner != side || to.supplied) continue;
                    to.supplied = true;
                    queue[last++] = j;
                }
            }
        }
    }

    public void validate(Front geometry, long now) {
        this.map=geometry.map;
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
        supply();
    }
}
