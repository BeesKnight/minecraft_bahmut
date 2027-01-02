package ru.lastbahmut.platform;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import ru.lastbahmut.api.FieldExchange.Cell;
import ru.lastbahmut.api.TerrainWindow;
import ru.lastbahmut.api.WorkOffer;
import ru.lastbahmut.api.WorkOffer.Kind;
import ru.lastbahmut.api.WorkOffer.Materials;
import ru.lastbahmut.api.WorkOffer.Stage;
import ru.lastbahmut.core.Requests.Receipt;
import ru.lastbahmut.economy.Depot.Item;
import ru.lastbahmut.engineering.clearance.Clearance;
import ru.lastbahmut.engineering.roads.RoadNetwork;
import ru.lastbahmut.maps.Grid;

/** Member-local preview. Only TerrainWorks owns orders, material reservations and salvage. */
final class WorkOffers {
    private static final long TTL = 200;
    private static final Materials NONE = new Materials(0,0,0);
    private static final String PREFIX = "lastbahmut.01.";
    private static final List<Kind> KINDS = List.of(Kind.values());

    private record Plan(Kind kind, TerrainRequest request, List<Cell> points, String debrisId) {}
    private record Estimate(WorkOffer offer, Object details) {}

    private Plan plan;
    private Estimate estimate;
    private String campaign;

    static List<Kind> kinds(Match m, ServerPlayer p) {
        var member = m.s.team.get(Match.id(p));
        return m.active() && !m.s.paused && !m.s.stalled && m.campaign != null
                && !m.campaign.paused() && !m.campaign.finished() && "long".equals(m.s.profile)
                && member != null && !member.needsRestore && TerrainWorks.authorized(m,Match.id(p))
                && p.isAlive() && !p.isSpectator() && !p.isPassenger() && !p.hasDisconnected()
                && p.serverLevel().dimension().equals(MatchServer.FRONT) && !m.s.transport.aboard(p)
                ? KINDS : List.of();
    }

    private static TerrainWindow.Versions versions(Match m) {
        var terrain = m.s.works.terrain;
        return new TerrainWindow.Versions(m.campaign.navigation().revision(),
                terrain.roads.revision(),terrain.clearance.revision());
    }

    static WorkOffer current(Match m, ServerPlayer p) {
        if (kinds(m,p).isEmpty()) return null;
        var local = m.s.team.get(Match.id(p)).workOffers();
        if (local.estimate == null || !m.s.campaignId.equals(local.campaign)) return null;
        var offer = local.estimate.offer();
        if (offer.workId() != 0) return local.progress(m);
        if (!Review.valid(offer,offer.offerId(),m.time(),versions(m))) return null;
        return offer;
    }

    static Receipt execute(ServerLevel level, ServerPlayer p, Match m, String[] args) {
        if (p.serverLevel() != level || kinds(m,p).isEmpty()) return reply(p,"work.denied");
        if (args.length < 3 || !args[0].equals("works")) return reply(p,"work.invalid");
        var local = m.s.team.get(Match.id(p)).workOffers();
        try {
            if (args[1].equals("inspect")) return local.inspect(level,p,m,args);
            if (args.length != 3 || !(args[1].equals("accept") || args[1].equals("cancel-offer")))
                return reply(p,"work.invalid");
            long id = Long.parseLong(args[2]);
            var offer = current(m,p);
            if (!Review.valid(offer,id,m.time(),versions(m))) {
                if (local.estimate != null && local.estimate.offer().offerId() == id
                        && m.time() > local.estimate.offer().validUntilTick())
                    return reply(p,"lastbahmut.06.works.expired");
                return reply(p,"work.stale");
            }
            if (args[1].equals("cancel-offer")) return local.cancel(level,p,m,offer);
            return local.accept(level,p,m,offer);
        } catch (IllegalArgumentException invalid) {
            return reply(p,switch (String.valueOf(invalid.getMessage())) {
                case "terrain.hidden", "terrain.window" -> "lastbahmut.03.plan.works.changed";
                case "terrain.debris" -> "lastbahmut.03.plan.works.debrisHint";
                case "terrain.sector" -> "lastbahmut.06.works.sector";
                default -> "work.invalid";
            });
        }
    }

    private static Receipt reply(ServerPlayer p, String key, Object... args) {
        return TerrainWorks.localized(p,key,args);
    }

    private static TerrainWindow window(Match m, ServerPlayer p) {
        var window = SurveyFeed.last(p);
        if (window == null || !m.s.campaignId.equals(window.campaignId())
                || !versions(m).equals(window.versions()) || window.columns().isEmpty()
                || p.getBlockX() < window.x() || p.getBlockX() >= window.x()+window.width()
                || p.getBlockZ() < window.z() || p.getBlockZ() >= window.z()+window.length())
            throw new IllegalArgumentException("terrain.window");
        return window;
    }

    private Receipt inspect(ServerLevel level, ServerPlayer p, Match m, String[] args) {
        var window = window(m,p);
        var selected = selection(m,window,args);
        long id = Math.incrementExact(m.s.revision);
        var fresh = preview(level,m,window,selected,id,m.time()+TTL);
        campaign = m.s.campaignId;
        plan = selected;
        estimate = fresh;
        var offer = fresh.offer();
        if (!offer.reasonKey().isEmpty()) return reply(p,offer.reasonKey(),offer.reasonArgs().toArray());
        if (selected.request().road())
            return reply(p,"lastbahmut.06.works.road",id,offer.sections().size(),offer.cost(),offer.ticks());
        var yield = offer.expected();
        return reply(p,"lastbahmut.06.works.clearance",id,offer.objects(),yield.wood(),yield.stone(),
                yield.iron(),offer.ticks());
    }

    private static Plan selection(Match m, TerrainWindow window, String[] args) {
        var kind = Kind.valueOf(args[2].toUpperCase(Locale.ROOT));
        var input = new ArrayList<String>(List.of((switch (kind) {
            case ROAD -> "road quote";
            case REPAIR -> "road estimate-repair";
            case AREA -> "clearance quote box";
            case SECTOR -> "clearance quote sector";
            case DEBRIS -> "clearance quote object";
        }).split(" ")));
        input.addAll(Arrays.asList(args).subList(3,args.length));
        var request = TerrainRequest.parse(m.map,input.toArray(String[]::new));
        var points = new ArrayList<Cell>();
        String debris = "";
        if (request.road()) {
            for (var node : request.line()) points.add(Review.point(window,node.x(),node.z()));
        } else {
            var area = request.area();
            switch (kind) {
                case AREA -> {
                    points.add(Review.point(window,area.x(),area.z()));
                    points.add(Review.point(window,area.endX(),area.endZ()));
                }
                case SECTOR -> {
                    if (window.columns().stream().noneMatch(c -> Grid.sector(c.z(),m.map.length()) == area.z()))
                        throw new IllegalArgumentException("terrain.sector");
                    points.add(new Cell(0,0,area.z()));
                }
                case DEBRIS -> {
                    debris = area.id();
                    var column = window.columns().stream().filter(c -> c.debrisId().equals(area.id()))
                            .findFirst().orElseThrow(() -> new IllegalArgumentException("terrain.debris"));
                    points.add(cell(column));
                }
                default -> throw new IllegalArgumentException("terrain.kind");
            }
        }
        return new Plan(kind,request,List.copyOf(points),debris);
    }

    /** Pure checks, including the last valid tick. The member lookup binds the actor separately. */
    static final class Review {
        static boolean valid(WorkOffer offer, long id, long tick, TerrainWindow.Versions versions) {
            return offer != null && id > 0 && offer.offerId() == id && tick <= offer.validUntilTick()
                    && offer.versions().equals(versions);
        }

        static Cell point(TerrainWindow window, int x, int z) {
            return window.columns().stream().filter(c -> c.x()==x && c.z()==z)
                    .findFirst().map(c -> new Cell(c.x(),c.feet(),c.z()))
                    .orElseThrow(() -> new IllegalArgumentException("terrain.hidden"));
        }
    }

    private static Cell cell(TerrainWindow.Column c) {
        return new Cell(c.x(),c.feet(),c.z());
    }

    private static Estimate preview(ServerLevel level, Match m, TerrainWindow window, Plan plan,
                                    long id, long until) {
        var works = m.s.works;
        var terrain = works.terrain;
        int available = m.campaign.logistics().available(0).getOrDefault(Item.MATERIAL,0);
        int crew = works.crewSize();
        var sections = new ArrayList<WorkOffer.Section>();
        int cost = 0, objects = 0;
        long ticks;
        Materials expected = NONE;
        Cell blocked = null;
        String reason = "";
        Object details;
        if (plan.request().road()) {
            var quote = terrain.previewRoad(level,m,plan.request());
            details = quote;
            cost = quote.cost();
            ticks = quote.ticks();
            if (!quote.allowed()) {
                reason = "road."+quote.issue().name().toLowerCase(Locale.ROOT);
                var at = quote.blockedAt();
                if (at != null) blocked = Review.point(window,at.x(),at.z());
            }
            for (var section : quote.sections()) {
                for (var c : section.cells()) Review.point(window,c.x(),c.z());
                var center = section.center();
                sections.add(new WorkOffer.Section(Review.point(window,center.x(),center.z()),false,false,false));
            }
            for (var junction : quote.junctions())
                sections.add(new WorkOffer.Section(Review.point(window,junction.x(),junction.z()),false,true,false));
            if (reason.isEmpty() && cost > available) reason = "road.funds";
        } else {
            var quote = terrain.previewClearance(level,m,plan.request());
            details = quote;
            ticks = quote.ticks();
            var yield = quote.materials();
            expected = new Materials(yield.timber(),yield.stone(),yield.iron());
            if (quote.status() != Clearance.Status.READY)
                reason = "clearance."+quote.status().name().toLowerCase(Locale.ROOT);
            for (var entry : quote.entries()) {
                if (entry.order() != 0 || entry.status() == Clearance.Status.CHANGED) continue;
                objects++;
                var visible = window.columns().stream().filter(c -> c.debrisId().equals(entry.debris().id()))
                        .findFirst();
                // Sector orders report an aggregate only. Never return distant debris coordinates.
                if (visible.isEmpty()) {
                    if (plan.kind() != Kind.SECTOR) throw new IllegalArgumentException("terrain.hidden");
                    continue;
                }
                if (blocked == null && entry.status() != Clearance.Status.READY)
                    blocked = cell(visible.get());
            }
        }
        if (reason.isEmpty() && crew == 0) reason = "work.crew";
        var offer = new WorkOffer(id,0,until,window.versions(),reason.isEmpty() ? "" : PREFIX+reason,
                List.of(),blocked,plan.kind(),plan.points(),plan.debrisId(),Stage.QUOTE,sections,
                objects,cost,available,0,crew,ticks,0,expected,NONE,null,reason.isEmpty(),false);
        return new Estimate(offer,details);
    }

    /** Recheck the whole job, including blocked cells and salvage, just before reserving resources. */
    private Receipt accept(ServerLevel level, ServerPlayer p, Match m, WorkOffer offer) {
        if (offer.workId() != 0) return reply(p,"lastbahmut.03.plan.works.job",offer.workId());
        if (!offer.canAccept()) return offer.reasonKey().isEmpty() ? reply(p,"work.stale")
                : reply(p,offer.reasonKey(),offer.reasonArgs().toArray());
        var window = window(m,p);
        if (!visible(window,plan,m.map.length())) return reply(p,"lastbahmut.03.plan.works.changed");
        var fresh = preview(level,m,window,plan,offer.offerId(),offer.validUntilTick());
        if (!fresh.equals(estimate)) return reply(p,"work.stale");
        var terrain = m.s.works.terrain;
        boolean road = plan.request().road();
        var previous = jobs(terrain,road);
        var command = new ArrayList<String>();
        command.add(road ? "road" : "clearance");
        command.add(plan.request().repair() ? "repair" : "order");
        command.add(Long.toString(road ? offer.versions().roadRevision() : offer.versions().clearanceRevision()));
        command.add("3");
        if (road) for (var node : plan.request().line()) {
            command.add(Integer.toString(node.x()));
            command.add(Integer.toString(node.z()));
        } else {
            var area = plan.request().area();
            switch (plan.kind()) {
                case AREA -> command.addAll(List.of("box",""+area.x(),""+area.z(),""+area.endX(),""+area.endZ()));
                case DEBRIS -> command.addAll(List.of("object",area.id()));
                case SECTOR -> command.addAll(List.of("sector",""+area.z()));
                default -> throw new IllegalArgumentException("terrain.kind");
            }
        }
        var result = terrain.issue(level,p,m,command.toArray(String[]::new));
        var next = jobs(terrain,road);
        next.removeAll(previous);
        if (next.size() == 1) {
            var active = status(terrain,offer,versions(m),next.iterator().next(),Stage.QUEUED,0,true,m.time()+TTL);
            estimate = new Estimate(active,estimate.details());
        }
        return result;
    }

    private static boolean visible(TerrainWindow window, Plan plan, int length) {
        if (plan.kind() == Kind.DEBRIS)
            return window.columns().stream().anyMatch(c -> c.debrisId().equals(plan.debrisId()));
        if (plan.kind() == Kind.SECTOR)
            return window.columns().stream().anyMatch(c -> Grid.sector(c.z(),length)==plan.request().area().z());
        return plan.points().stream().allMatch(c -> c.equals(Review.point(window,c.x(),c.z())));
    }

    private static Set<Integer> jobs(TerrainWorks terrain, boolean road) {
        return road ? new java.util.HashSet<>(terrain.roads.active())
                : terrain.clearance.orders().stream().map(Clearance.Order::id).collect(Collectors.toSet());
    }

    private Receipt cancel(ServerLevel level, ServerPlayer p, Match m, WorkOffer offer) {
        if (!offer.canCancel() || offer.workId() <= 0) return reply(p,"work.inactive");
        var terrain = m.s.works.terrain;
        boolean road = plan.request().road();
        long revision = road ? offer.versions().roadRevision() : offer.versions().clearanceRevision();
        var result = terrain.issue(level,p,m,new String[]{road ? "road" : "clearance","cancel",
                Long.toString(revision),Long.toString(offer.workId())});
        if ((road ? terrain.roads.revision() : terrain.clearance.revision()) != revision) {
            var closed = status(terrain,offer,versions(m),offer.workId(),Stage.CANCELLED,offer.progress(),false,m.time()+TTL);
            estimate = new Estimate(closed,estimate.details());
        }
        return result;
    }

    private WorkOffer progress(Match m) {
        var offer = estimate.offer();
        var terrain = m.s.works.terrain;
        if (offer.stage() == Stage.CANCELLED || offer.stage() == Stage.FINISHED) {
            if (m.time() > offer.validUntilTick()) return null;
            // A cleared object may still be awaiting a treasury receipt.
            return status(terrain,offer,versions(m),offer.workId(),offer.stage(),offer.progress(),false,offer.validUntilTick());
        }
        int id = Math.toIntExact(offer.workId());
        int left;
        boolean active;
        Stage stage = Stage.WORKING;
        if (plan.request().road()) {
            active = terrain.roads.active().contains(id);
            left = terrain.roads.workLeft(id);
        } else {
            var order = terrain.clearance.orders().stream().filter(o -> o.id()==id).findFirst().orElse(null);
            active = order != null;
            left = active ? order.remaining() : 0;
            if (active) stage = switch (order.status()) {
                case FIRE -> Stage.DANGER;
                case BLOCKED, CHANGED -> Stage.BLOCKED;
                case WAITING, ACCEPTED, PENDING -> Stage.QUEUED;
                default -> Stage.WORKING;
            };
        }
        if (!active) stage = Stage.FINISHED;
        int progress = offer.ticks() > 0 ? (int)Math.clamp(100*(offer.ticks()-left)/offer.ticks(),0,100) : 0;
        boolean cancellable = active;
        if (!plan.request().road() && active && left==0) cancellable = false;
        if (active && plan.request().road() && progress==0) stage = Stage.QUEUED;
        var updated = status(terrain,offer,versions(m),id,stage,progress,cancellable,m.time()+TTL);
        estimate = new Estimate(updated,estimate.details());
        return updated;
    }

    private WorkOffer status(TerrainWorks terrain, WorkOffer old, TerrainWindow.Versions versions,
                             long id, Stage stage, int progress, boolean cancel, long until) {
        int work = Math.toIntExact(id);
        int reserved = 0;
        Materials credited = NONE;
        if (plan.request().road()) {
            reserved = terrain.roadReserved(work);
        } else {
            var paid = terrain.clearanceCredited(work);
            credited = new Materials(paid.timber(),paid.stone(),paid.iron());
        }
        return new WorkOffer(old.offerId(),id,until,versions,"",List.of(),old.blockedAt(),old.kind(),
                old.points(),old.debrisId(),stage,old.sections(),old.objects(),old.cost(),old.available(),
                reserved,old.crew(),old.ticks(),progress,old.expected(),credited,
                old.trip(),false,cancel);
    }
}
