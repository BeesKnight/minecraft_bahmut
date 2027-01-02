package ru.lastbahmut.platform;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.IntPredicate;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import ru.lastbahmut.core.Requests.Receipt;
import ru.lastbahmut.economy.Depot.Item;
import ru.lastbahmut.engineering.clearance.Clearance;
import ru.lastbahmut.engineering.clearance.Clearance.Status;
import ru.lastbahmut.engineering.roads.RoadNetwork;
import ru.lastbahmut.maps.BattleMap;
import ru.lastbahmut.maps.TerrainText;
import ru.lastbahmut.maps.debris.Debris;

/** Owned by FieldWorks. Match serializes the ledger, shipments and treasury in the same image. */
final class TerrainWorks {
    record Task(int id,int priority,int x,int y,int z,boolean digging) {}
    private record Assignment(String owner,int priority) {}
    private final Map<Integer,Assignment> assignments = new LinkedHashMap<>();
    final RoadNetwork roads = new RoadNetwork();
    final Clearance clearance = new Clearance();
    private transient String bound;
    private transient long lastRoad = -1, lastDebris = -1;
    private transient List<Task> available = List.of();
    private final transient Map<Integer,Task> workers = new HashMap<>();
    private final transient Map<Integer,RoadNetwork.Issue> issues = new HashMap<>();

    static boolean authorized(Match m,String actor) {
        var member = m.s.team.get(actor);
        return member != null && member.down == 0 && member.respawn == 0
                && (actor.equals(m.s.leader) || actor.equals(m.s.deputy) || member.role().equals("engineer"));
    }

    boolean reserved(int x,int z) {
        return roads.reserved(x,z) || roads.paved(x,z) || roads.blocked(x,z);
    }

    int roadReserved(int id) {
        return roads.remaining(id).stream().mapToInt(RoadNetwork.Section::cost).sum();
    }

    Debris.Yield clearanceCredited(int id) {
        return clearance.credited(id);
    }

    void restore(Match m) {
        roads.validate(m.map);
        if (!assignments.keySet().equals(roads.active()) || assignments.values().stream().anyMatch(a ->
                a.owner()==null || a.owner().isBlank() || a.priority()<1 || a.priority()>5))
            throw new IllegalStateException("terrain.assignments");
        clearance.restore(m.s.campaignId,m.map);
        bound = m.s.campaignId;
        workers.clear();
        issues.clear();
        available = List.of();
        lastRoad = lastDebris = -1;
        publish(m);
    }

    private void publish(Match m) {
        var nav = m.campaign.navigation();
        if (lastDebris != clearance.revision()) {
            nav.changes("debris",clearance.changes());
            lastDebris = clearance.revision();
        }
        if (lastRoad != roads.revision()) {
            nav.changes("roads",roads.changes());
            lastRoad = roads.revision();
        }
    }

    static boolean damage(ServerLevel level,Match m,int x,double y,int z,int radius) {
        var terrain = m.s.works.terrain;
        if (terrain.roads.damage(x,y,z,radius,new RoadSurface(level,m)) == 0) return false;
        terrain.publish(m);
        m.s.revision++;
        return true;
    }

    private Status work(int id,BattleMap.Point point) {
        var task = workers.get(-id);
        return task != null && point != null && task.x()==point.x() && task.y()==point.y() && task.z()==point.z()
                ? Status.READY : Status.WAITING;
    }

    void tick(ServerLevel level,Match m) {
        if (!m.s.campaignId.equals(bound)) restore(m);
        // Consume a builder's previous shift only at the very same approach, after fresh access checks.
        var site = new ClearanceSite(level,m,this::work);
        clearance.tick(site);
        workers.clear();
        publish(m);
        var tasks = new ArrayList<Task>();
        for (var clear : clearance.tasks(site))
            tasks.add(new Task(-clear.id(),clear.priority(),clear.x(),clear.y(),clear.z(),true));
        assignments.forEach((id,a) -> {
            if (!authorized(m,a.owner())) return;
            var center = roads.current(id).center();
            tasks.add(new Task(id,a.priority(),center.x(),m.map.feet(center.x(),center.z()),center.z(),false));
        });
        tasks.sort(Comparator.comparingInt(Task::priority).thenComparingInt(t -> Math.abs(t.id())));
        available = List.copyOf(tasks);
    }

    List<Task> tasks() { return available; }
    void stop() { workers.clear(); }
    RoadNetwork.Issue issue(int id) { return issues.getOrDefault(id,RoadNetwork.Issue.NONE); }

    void advance(ServerLevel level,Match m,Task task,int workerIndex) {
        if (workerIndex < 0 || workerIndex >= m.s.works.crewSize() || !available.contains(task)) return;
        int id = task.id();
        if (id < 0) {
            workers.put(id,task);
            return;
        }
        var a = assignments.get(id);
        if (a == null || !authorized(m,a.owner())) return;
        var surface = new RoadSurface(level,m);
        var before = roads.current(id);
        issues.put(id,roads.advance(id,1,surface,surface));
        if (roads.current(id) != before) {
            m.s.works.completeSection(id);
            if (roads.current(id) == null) {
                assignments.remove(id);
                issues.remove(id);
            }
        }
        publish(m);
    }

    /** Preserve the formatted reply for console callers and the keys for network delivery and replay. */
    static Receipt localized(ServerPlayer player, String key, Object... values) {
        return new Reply(player.clientInformation().language()).text(key,values);
    }

    private record Reply(String language) {
        private static String key(String name) {
            return name.startsWith("lastbahmut.") ? name : "lastbahmut.01."+name;
        }

        Receipt text(String name,Object... values) {
            var id = key(name);
            return new Receipt(ru.lastbahmut.core.Requests.Status.REPLY,
                    TerrainText.format(language,id,values),id,"",
                    java.util.Arrays.stream(values).map(String::valueOf).toList());
        }

        private Receipt withReason(String name, Receipt reason, Object... values) {
            var id = key(name);
            var arguments = new Object[values.length+1];
            arguments[0] = reason.reply();
            System.arraycopy(values,0,arguments,1,values.length);
            return new Receipt(ru.lastbahmut.core.Requests.Status.REPLY,
                    TerrainText.format(language,id,arguments),id,reason.key(),
                    java.util.Arrays.stream(values).map(String::valueOf).toList());
        }

        Receipt reason(Enum<?> status) {
            String name = status instanceof Status ? "clearance." : "road.";
            return text(name+status.name().toLowerCase(Locale.ROOT));
        }

        Receipt road(RoadNetwork.Quote q) {
            if (q.allowed()) return text("road.quote",q.revision(),q.sections().size(),q.cost(),q.ticks());
            var at = q.blockedAt();
            return at == null ? reason(q.issue()) : withReason("road.at",reason(q.issue()),at.x(),at.z());
        }
    }

    String execute(ServerLevel level,ServerPlayer p,Match m,String[] args) {
        return issue(level,p,m,args).reply();
    }

    Receipt issue(ServerLevel level,ServerPlayer p,Match m,String[] args) {
        var reply = new Reply(p.clientInformation().language());
        String actor = Match.id(p);
        if (!authorized(m,actor) || p.isPassenger() || m.s.transport.aboard(p)) return reply.text("work.denied");
        if (!m.s.campaignId.equals(bound)) restore(m);
        if (args.length == 2 && args[1].equals("status"))
            return new Receipt(ru.lastbahmut.core.Requests.Status.REPLY,status(args[0].equals("road"),reply));
        TerrainRequest r;
        try {
            r = TerrainRequest.parse(m.map,args);
        } catch (IllegalArgumentException ex) {
            return reply.text("work.invalid");
        }
        if (!r.preview() && r.cancel()==0 && m.s.works.crewSize()==0) return reply.text("work.crew");
        return r.road() ? road(level,m,actor,r,reply) : clear(level,m,actor,r,reply);
    }

    /** Server-side preview for Views. Call with the same rights checks as execute(). */
    RoadNetwork.Quote previewRoad(ServerLevel level,Match m,TerrainRequest request) {
        var surface = new RoadSurface(level,m);
        return request.repair() ? roads.quoteRepair(request.line(),surface) : roads.quote(request.line(),surface);
    }

    Clearance.Preview previewClearance(ServerLevel level,Match m,TerrainRequest request) {
        return clearance.preview(request.area(),new ClearanceSite(level,m,this::work));
    }

    private Receipt road(ServerLevel level,Match m,String actor,TerrainRequest r,Reply reply) {
        if (r.preview()) return reply.road(previewRoad(level,m,r));
        var surface = new RoadSurface(level,m);
        if (r.revision()!=roads.revision()) return reply.text("work.stale");
        if (r.cancel()>0) {
            int id = r.cancel();
            if (!assignments.containsKey(id)) return reply.text("work.inactive");
            if (roads.cancel(id,surface)<0) return reply.reason(RoadNetwork.Issue.CHANGED);
            m.s.works.cancelRoad(m,id);
            assignments.remove(id);
            issues.remove(id);
            publish(m);
            return reply.text("work.cancelled",id);
        }
        IntPredicate reserve = cost -> m.campaign.logistics().reserve(0,Map.of(Item.MATERIAL,cost));
        var order = r.repair() ? roads.repair(r.revision(),r.line(),surface,reserve)
                : roads.order(r.revision(),r.line(),surface,reserve);
        if (order.id()==0) return reply.road(order.quote());
        assignments.put(order.id(),new Assignment(actor,r.priority()));
        m.s.works.supplyRoad(m,order.id(),r.priority(),actor,order.quote().sections());
        return reply.text("work.accepted",order.id());
    }

    private Receipt clear(ServerLevel level,Match m,String actor,TerrainRequest r,Reply reply) {
        if (r.preview()) {
            var q = previewClearance(level,m,r);
            if (q.status()!=Status.READY) return reply.reason(q.status());
            var yield = q.materials();
            return reply.text("clearance.quote",q.revision(),q.entries().stream()
                    .filter(e -> e.order()==0 && e.status()!=Status.CHANGED).count(),yield.timber(),yield.iron(),
                    yield.stone(),q.cover(),q.blocked(),q.ticks());
        }
        // Requests.issue already guards the wire UUID. A local revision can commit at most one mutation.
        String token = Long.toString(r.revision());
        var result = r.cancel()>0 ? clearance.cancel(actor,true,r.revision(),token,r.cancel())
                : clearance.order(actor,true,r.revision(),token,r.area(),r.priority(),new ClearanceSite(level,m,this::work));
        return switch (result.status()) {
            case ACCEPTED -> reply.text("work.accepted",result.order());
            case CANCELLED -> reply.text("work.cancelled",result.order());
            case EXISTING, REPEATED -> reply.withReason("lastbahmut.06.works.assigned",
                    reply.reason(result.status()),result.order());
            default -> reply.reason(result.status());
        };
    }

    private String status(boolean road,Reply reply) {
        long rev = road ? roads.revision() : clearance.revision();
        var rows = new ArrayList<String>();
        rows.add(reply.text("work.plan",rev).reply());
        if (road) {
            assignments.forEach((id,a) -> rows.add(reply.text("work.progress",id,a.priority(),
                    roads.workLeft(id),reply.reason(issues.getOrDefault(id,RoadNetwork.Issue.NONE)).reply()).reply()));
        } else {
            for (var job : clearance.orders())
                rows.add(reply.text("work.progress",job.id(),job.priority(),job.remaining(),reply.reason(job.status()).reply()).reply());
        }
        return String.join(" · ",rows.subList(0,Math.min(rows.size(),7)));
    }
}
