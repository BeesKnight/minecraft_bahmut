package ru.lastbahmut.arrival.session;

import ru.lastbahmut.arrival.ArrivalView.Option;
import ru.lastbahmut.arrival.contract.Contract;
import ru.lastbahmut.campaign.Campaign;
import ru.lastbahmut.maps.BattleMap;
import ru.lastbahmut.maps.BattleMap.Point;
import ru.lastbahmut.maps.Grid;
import ru.lastbahmut.transport.PassengerRoad;
import ru.lastbahmut.transport.PassengerTrip.Stop;
import ru.lastbahmut.transport.WagonRoute;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.UnaryOperator;

/** Personal papers, separate from the closed convoy roll. Offers are recomputed, never saved. */
public final class Reinforcements {
    private final Map<UUID, Contract> papers = new HashMap<>();
    private final Set<UUID> deployed = new HashSet<>();
    private long serial = Long.MAX_VALUE;

    public Contract late(UUID id, String name, Contract main) {
        return papers.computeIfAbsent(id, actor -> {
            if (serial == main.view(actor).operation()) serial--;
            Contract contract = main.reinforcement(serial--);
            if (contract.join(actor, name) != Contract.Result.JOINED)
                throw new IllegalArgumentException("Invalid recruit");
            return contract;
        });
    }

    public Contract existing(UUID id) { return papers.get(id); }
    public boolean removeLate(UUID id) { return papers.remove(id) != null; }
    public boolean deployed(UUID id) { return deployed.contains(id); }

    /** The caller must commit this mark together with the actual inventory and roster change. */
    public void complete(UUID id) {
        deployed.add(id);
        removeLate(id);
    }

    public void reset() {
        papers.clear();
        deployed.clear();
        // Keep the high-water mark to reject packets from an earlier operation.
    }

    public record Group(UUID member, Point at) {}
    public record Offer(Option option, Point landing) {}
    private static final String PREFIX = "lastbahmut.02.session.";

    public static List<Offer> blocked(String reason) {
        return List.of(new Offer(new Option("", PREFIX + reason, 0, 0, true), null));
    }

    /** Capacity, kit availability and physical changes invalidate the quote. The campaign clock
     * is intentionally absent. The operation and actor are taken from the server's own register. */
    public record Terms(UUID actor, long operation, int free, int reserve, String kit, boolean stocked) {
        private Offer offer(String type, Point at, UUID target, PassengerRoad.Route route) {
            String road = route == null ? "" : route.path() + "|" + route.revision()
                    + "|" + route.ford() + "|" + (route.delay() > 0);
            var terms = this + "|" + type + "|" + at + "|" + target + "|" + road;
            var id = UUID.nameUUIDFromBytes(terms.getBytes(StandardCharsets.UTF_8)).toString();
            // Deployment at a supplied point is immediate. No passenger trip has been ordered.
            return new Offer(new Option(id, PREFIX + type + (stocked ? "" : "_reserve"), Math.min(free, reserve), 0,
                    route != null && (route.ford() || route.delay() > 0)), at);
        }
    }

    /** Only use campaign-approved posts. Group assembly is restricted to a friendly, supplied
     * sector and the same traversable road graph, even if a friendly scout is farther ahead. */
    public static List<Offer> routes(Terms terms, BattleMap map, Campaign campaign, Group group,
                                     WagonRoute terrain, UnaryOperator<Point> footing) {
        if (terms.free <= 0) return blocked("full");
        if (terms.reserve <= 0) return blocked("empty");
        var offers = new ArrayList<Offer>();
        Point base = campaign == null ? map.spawn(true) : campaign.reinforcementPoint();
        Point fort = footing.apply(base);
        if (fort != null && (campaign == null || safe(campaign, fort)))
            offers.add(terms.offer("fort", fort, null, null));
        if (campaign != null && campaign.preparationLeft() == 0 && safe(campaign, base)) {
            var flags = campaign.objectives();
            var roads = new PassengerRoad(map, base.x()+.5, base.z()+.5, campaign.bridgeOpen(), false,
                    i -> {
                        var flag = flags.get(i);
                        return campaign.friendlyAt(flag.x(), flag.z()) && campaign.roadSafe(flag.x(), flag.z());
                    }, i -> false, campaign.ticks(), PassengerRoad.avoid(campaign.units()), terrain);
            int lane = group == null ? 1 : Grid.lane(group.at.x(), map.width());
            Point post = campaign.reinforcementPost(Grid.laneX(lane, map.width()), map.length()-1,
                    lane, p -> safe(campaign, p) && roads.route(new Stop(p.x()+.5, p.z()+.5)) != null);
            if (!post.equals(base)) add(offers, terms, campaign, roads, "post", footing.apply(post), null);
            if (group != null && safe(campaign, group.at) && group.at.distance(base) > 24) {
                Point spot = footing.apply(group.at);
                if (spot != null && spot.distance(group.at) <= 12)
                    add(offers, terms, campaign, roads, "group", spot, group.member);
            }
            if (roads.calculating() && offers.isEmpty()) return blocked("calculating");
        }
        return offers.isEmpty() ? blocked("unsafe") : List.copyOf(offers);
    }

    private static void add(List<Offer> offers, Terms terms, Campaign campaign, PassengerRoad roads,
                            String type, Point at, UUID target) {
        if (at == null || !safe(campaign, at) || offers.stream().anyMatch(o -> o.landing.equals(at))) return;
        var route = roads.route(new Stop(at.x()+.5, at.z()+.5));
        if (route != null) offers.add(terms.offer(type, at, target, route));
    }

    private static boolean safe(Campaign campaign, Point point) {
        return campaign.friendlyAt(point.x(), point.z()) && campaign.roadSafe(point.x(), point.z());
    }

    /** Never trust a position or a price decoded from client data. */
    public static Offer select(List<Offer> fresh, String id) {
        return fresh.stream().filter(o -> o.landing != null && o.option.id().equals(id))
                .findFirst().orElse(null);
    }
}
