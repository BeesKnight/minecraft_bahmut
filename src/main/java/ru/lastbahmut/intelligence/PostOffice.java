package ru.lastbahmut.intelligence;

import ru.lastbahmut.intelligence.Dispatch.Spot;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** All coordinates, positions in flight and assignments are save data. No chunk or player handles. */
public final class PostOffice {
    public static final int BASE = 1, LIMIT = 5, RADIUS = 16;

    /** Ground coordinates in blocks. Flying height is a visual offset above this ground track. */
    public record Point(double x, double y, double z) {
        public Point {
            if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z))
                throw new IllegalArgumentException("Неверные координаты голубятни.");
        }
        public double distance(Point b) {
            double dx = b.x - x, dy = b.y - y, dz = b.z - z;
            return Math.sqrt(dx * dx + dy * dy + dz * dz);
        }
        Point towards(Point b, double fraction) {
            return new Point(x + (b.x - x) * fraction, y + (b.y - y) * fraction, z + (b.z - z) * fraction);
        }
    }

    public record Loft(int id, Point at, boolean active) {
        public boolean near(Point p) { return at.distance(p) <= RADIUS; }
        /** The road and player spawn stay clear. The command radius remains centred on HQ. */
        public Point stand() { return id == BASE ? new Point(at.x - 5,at.y,at.z) : at; }
    }

    public enum Stage { OUT, PERCHED, WAIT, RECALL, HOME, RELAY, TRAIN }

    public record Bird(long id, Point at, float yaw, double height, Stage stage, int destination,
                       boolean letter, String owner) {}

    record Receipt(int destination, String author, List<Spot> copies, boolean approved) {}

    private static final class Trip {
        long id, last;
        String owner;
        Point origin, at, waypoint;
        float yaw;
        double lift;
        int source, destination;
        Stage stage;
        List<Spot> copies;

        Trip(long id, String owner, Point origin, List<Spot> copies, long now, Stage stage) {
            this.id = id;
            this.owner = owner;
            this.origin = this.at = origin;
            this.copies = copies;
            this.stage = stage;
            last = now;
        }

        boolean move(Point end, long now, boolean storm) {
            double speed = storm ? .4 : .6;
            double distance = at.distance(end);
            double step = speed * (now - last);
            last = now;
            if (distance > 1e-6)
                yaw = (float) Math.toDegrees(Math.atan2(at.x - end.x, end.z - at.z));
            if (distance <= step + 1e-8) {
                at = end;
                lift = 0;
                return true;
            }
            at = at.towards(end,step / distance);
            // Maintain clearance over roofs, but never teleport vertically on a change of destination.
            double desired = Math.min(24,(distance - step) * .68);
            if (waypoint != null) desired = Math.min(4,(distance - step) * .2);
            double rate = waypoint == null ? .68 : .20;
            lift = Math.clamp(desired,lift - step * rate,lift + step * rate);
            return false;
        }
    }

    private final List<Loft> posts = new ArrayList<>();
    private final Map<String,Integer> attached = new HashMap<>();
    private final Set<Integer> damaged=new HashSet<>();
    public boolean damaged(int id) {return damaged.contains(id);}
    private final Map<Integer,Long> overrun = new HashMap<>();
    private final List<Trip> routes = new ArrayList<>();
    private long serial = 1;

    public void start(Point at) {
        if (posts.isEmpty()) posts.add(new Loft(BASE,at,true));
    }

    public List<Loft> lofts() { return List.copyOf(posts); }

    public Loft get(int id) {
        if (id < 1 || id > posts.size()) throw new IllegalArgumentException("Штаб с таким номером не найден.");
        return posts.get(id - 1);
    }

    public void checkSite(Point at) {
        if (posts.isEmpty()) throw new IllegalArgumentException("Сначала нужен основной штаб.");
        if (posts.size() >= LIMIT) throw new IllegalArgumentException("Уже развёрнуты все пять штабов.");
        for (var post : posts) if (post.at.distance(at) <= RADIUS * 2)
            throw new IllegalArgumentException("Отойдите от штаба №" + post.id + " дальше 32 блоков.");
    }

    public Loft build(Point at) {
        checkSite(at);
        Loft created = new Loft(posts.size() + 1,at,true);
        posts.add(created);
        return created;
    }

    public void active(int id, boolean enabled) {
        Loft old = get(id);
        if (old.active == enabled) throw new IllegalArgumentException(enabled ?
                "Голубятня уже работает." : "Голубятня уже закрыта.");
        posts.set(id - 1,new Loft(id,old.at,enabled));
        overrun.remove(id);
        damaged.remove(id);
    }

    /** A passing patrol cannot knock out a post. The attackers must hold it for ten seconds. */
    public List<Integer> attack(Set<Integer> exposed, long now) {
        List<Integer> lost = new ArrayList<>();
        for (Loft site : posts) {
            if (!site.active || !exposed.contains(site.id)) {
                overrun.remove(site.id);
                continue;
            }
            long since = overrun.computeIfAbsent(site.id,key -> now);
            if (now - since >= 200) {
                active(site.id,false);
                damaged.add(site.id);
                lost.add(site.id);
            }
        }
        return lost;
    }

    public boolean underAttack(int id) { return overrun.containsKey(id); }

    /** A direct hit is resolved against saved installations, including unloaded sectors. */
    public int damage(double x, double z) {
        for (var site : posts) {
            double dx = x - site.at.x, dz = z - site.at.z, standX = x - site.stand().x;
            if (site.active && Math.min(dx*dx,standX*standX) + dz*dz <= 16) {
                active(site.id,false);
                damaged.add(site.id);
                return site.id;
            }
        }
        return 0;
    }

    public Loft local(Point p, boolean includeClosed) {
        for (Loft post : posts) if ((includeClosed || post.active) && post.near(p)) return post;
        return null;
    }

    public int address(String player) { return attached.getOrDefault(player,BASE); }

    public void bind(String player, Point at) {
        Loft post = local(at,false);
        if (post == null) throw new IllegalArgumentException("Подойдите к действующему штабу на 16 блоков.");
        attached.put(player,post.id);
    }

    /** The same routing rule as the bird's first leg. The address can change while in flight. */
    public int destination(Point from,java.util.Collection<Point> people) {
        Set<Integer> staffed=new HashSet<>();
        for(var person:people) {
            var post=local(person,false);
            if(post!=null)staffed.add(post.id);
        }
        var target=nearest(from,staffed);
        return target==null?0:target.id;
    }

    private Loft nearest(Point from, Set<Integer> staffed) {
        Loft best = null;
        double distance = Double.POSITIVE_INFINITY;
        // Creation order breaks distance ties. A staffed address always beats an empty one.
        for (Loft post : posts) {
            if (!post.active || !staffed.isEmpty() && !staffed.contains(post.id)) continue;
            double d = post.at.distance(from);
            if (d < distance) {
                distance = d;
                best = post;
            }
        }
        return best;
    }

    public int away(String player) {
        int n = 0;
        for (Trip t : routes) if (t.source == 0 && t.owner.equals(player)) n++;
        return n;
    }

    int reserved() {
        int n = 0;
        for (Trip t : routes) if (t.source == 0) n += t.copies.size();
        return n;
    }

    int relaying(int source) {
        int n = 0;
        for (Trip t : routes) if (t.source == source) n++;
        return n;
    }

    boolean pending(int destination, Spot mark) {
        for (Trip t : routes) if (t.source != 0 && t.destination == destination)
            for (Spot prior : t.copies) if (Dispatch.same(prior,mark) && prior.seen() >= mark.seen()) return true;
        return false;
    }

    void release(String player, Point at, List<Spot> copies, long now) {
        routes.add(new Trip(serial++,player,at,copies,now,Stage.OUT));
    }

    public void train(String player, Point at, Point turnaround, long now) {
        if (local(at,false) == null) throw new IllegalArgumentException("Подойдите к действующей голубятне.");
        if (away(player) >= 4) throw new IllegalArgumentException("Все четыре голубя в пути.");
        var t = new Trip(serial++,player,at,List.of(),now,Stage.TRAIN);
        t.waypoint = turnaround;
        routes.add(t);
    }

    void relay(int source, int destination, List<Spot> copies, long now) {
        var t = new Trip(serial++,"",get(source).at,copies,now,Stage.RELAY);
        t.source = source;
        t.destination = destination;
        routes.add(t);
    }

    public List<Bird> birds() {
        List<Bird> result = new ArrayList<>(routes.size());
        for (Trip t : routes) result.add(new Bird(t.id,t.at,t.yaw,t.lift,t.stage,
                t.destination,!t.copies.isEmpty(),t.owner));
        return result;
    }

    String status(long id) {
        for (Trip t : routes) if (t.source == 0) for (Spot copy : t.copies) if (copy.id() == id) {
            return switch (t.stage) {
                case PERCHED -> "Ждёт у №" + t.destination;
                case WAIT -> "Ждёт связи";
                case RECALL -> "Возврат письма";
                default -> t.destination == 0 ? "Вылет" : "Летит к №" + t.destination;
            };
        }
        return null;
    }

    List<Receipt> advance(long now, Map<String,Point> players, boolean storm) {
        if (routes.isEmpty()) return List.of();
        Set<Integer> staffed = new HashSet<>();
        for (Point position : players.values()) {
            Loft p = local(position,false);
            if (p != null) staffed.add(p.id);
        }
        List<Receipt> receipts = new ArrayList<>();
        for (var it = routes.iterator(); it.hasNext();) {
            Trip t = it.next();
            if (now <= t.last) continue;
            Point sender = players.get(t.owner);
            if (t.stage == Stage.TRAIN) {
                if (t.move(t.waypoint,now,storm)) t.stage = Stage.HOME;
            } else if (t.stage == Stage.HOME) {
                if (t.move(sender == null ? t.origin : sender,now,storm)) it.remove();
            } else if (t.source != 0) {
                // Approved copies are addressed. Never reroute them to an unrelated map.
                Loft address = get(t.destination);
                if (t.move(address.at,now,storm)) {
                    if (address.active) {
                        receipts.add(new Receipt(address.id,"",t.copies,true));
                        it.remove();
                    } else t.stage = Stage.PERCHED;
                }
            } else {
                Loft target = t.destination == 0 ? null : get(t.destination);
                if (target == null || !target.active || !staffed.contains(target.id))
                    target = nearest(t.at,staffed);
                if (target == null) {
                    t.destination = 0;
                    if (sender == null) {
                        t.stage = Stage.WAIT;
                        t.last = now;
                    } else {
                        t.stage = Stage.RECALL;
                        if (t.move(sender,now,storm)) {
                            receipts.add(new Receipt(0,t.owner,t.copies,false));
                            it.remove();
                        }
                    }
                    continue;
                }
                t.destination = target.id;
                t.stage = Stage.OUT;
                if (!t.move(target.at,now,storm)) continue;
                if (!staffed.contains(target.id)) {
                    t.stage = Stage.PERCHED;
                    continue;
                }
                receipts.add(new Receipt(target.id,t.owner,t.copies,false));
                t.stage = Stage.HOME;
                t.copies = List.of();
                t.destination = 0;
            }
        }
        return receipts;
    }
}
