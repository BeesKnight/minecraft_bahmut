package ru.lastbahmut.platform;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import ru.lastbahmut.api.Board;
import ru.lastbahmut.arrival.ArrivalFrame;
import ru.lastbahmut.arrival.ArrivalView;
import ru.lastbahmut.arrival.DepartureFlow;
import ru.lastbahmut.arrival.contract.Contract;
import ru.lastbahmut.arrival.scene.Convoy;
import ru.lastbahmut.arrival.scene.ConvoyRoute;
import ru.lastbahmut.campaign.Campaign;
import ru.lastbahmut.campaign.opening.Muster;
import ru.lastbahmut.core.ArrivalRoute;
import ru.lastbahmut.maps.SiteAccess;
import ru.lastbahmut.network.ArrivalLink;
import ru.lastbahmut.simulation.Navigation;

/** Server-thread bridge between the signed contract, the immutable approach and the campaign. */
final class ArrivalPort implements ArrivalCoordinator.Port, ArrivalScene.Soundscape {
    private final Match match;
    private final ServerLevel level;
    private ConvoyRoute route;
    private Contract.Departure prepared;
    private ArrivalPlan.Reservation candidate;

    ArrivalPort(Match match, ServerLevel level) {
        this.match = match;
        this.level = level;
    }

    @Override public ServerLevel level() { return level; }

    @Override public ConvoyRoute route() {
        if (route == null && match.map != null) {
            var nav = match.campaign == null ? new Navigation(match.map) : match.campaign.navigation();
            route = ArrivalPlan.approach(nav).orElse(null);
        }
        return route;
    }

    private static DepartureFlow.Preparation result(Contract.View party, Contract.Ready readiness) {
        return new DepartureFlow.Preparation(party.operation(), party.plan(), readiness);
    }

    @Override public DepartureFlow.Preparation prepare(Contract.View party) {
        var rules = party.rules();
        if (match.s.phase == Match.Phase.EMPTY && party.leader() != null) {
            var leader = level.getServer().getPlayerList().getPlayer(party.leader());
            if (leader != null && !leader.hasDisconnected()) {
                match.s.combat = rules.variant().equals("raid");
                match.build(rules.profile(), match.s.combat ? "normal" : rules.variant(),
                        rules.difficulty(), false, leader);
                match.s.revision++;
                match.checkpoint();
            }
        }
        if (match.s.phase != Match.Phase.LOBBY || match.builder != null || match.s.resetting
                || !match.s.profile.equals(rules.profile()) || match.map == null)
            return result(party, Contract.Ready.NONE);
        var road = route();
        if (road == null) return result(party, new Contract.Ready(true,false,false,false));
        boolean full = rules.profile().equals("long") && !(party.canSkip() && rules.fast());
        var departure = new Contract.Departure(party.operation(), party.plan(), party.leader(),
                rules, party.members(), full);
        if (!departure.equals(prepared)) {
            candidate = ArrivalPlan.quote(departure, road).orElse(null);
            prepared = departure;
        }
        int needed = party.members().size() + (candidate == null ? 0 : candidate.manifest().crew().size());
        boolean yard = candidate != null && yardReady(road, needed);
        boolean path = !full || candidate != null && gateCells(false).isPresent();
        return result(party, new Contract.Ready(true, yard, path, candidate != null));
    }

    private boolean yardReady(ConvoyRoute road, int needed) {
        // The scene rechecks every reserved position at the moment of handover.
        int places = 0;
        for (var point : road.yard()) {
            if (ArrivalScene.ready(level, point, 1)
                    && Double.isFinite(ArrivalScene.support(level, point, .015))
                    && level.noCollision(new net.minecraft.world.phys.AABB(
                            point.x()-.35, point.y()+.01, point.z()-.35,
                            point.x()+.35, point.y()+2, point.z()+.35))
                    && ++places == needed) return true;
        }
        return false;
    }

    @Override public Optional<Convoy.Manifest> reserve(Contract.Departure departure) {
        var state = match.s;
        if (state.departure != null) {
            if (!state.departure.equals(departure) || state.landing != null) return Optional.empty();
            return Optional.of(ArrivalPlan.manifest(match.campaign));
        }
        if (!departure.equals(prepared) || candidate == null || state.phase != Match.Phase.LOBBY
                || !state.team.isEmpty() || match.campaign != null
                || !departure.members().stream().allMatch(Contract.Member::signed))
            return Optional.empty();
        if (departure.fullIntro() && !gate(false)) return Optional.empty();
        state.departure = departure;
        state.combat = departure.rules().variant().equals("raid");
        state.difficulty = departure.rules().difficulty();
        state.variant = state.combat ? "normal" : departure.rules().variant();
        match.campaign = candidate.campaign();
        if (match.campaign != null) match.connectChronicle();
        match.connectRoutes();
        match.setDirty();
        return Optional.of(candidate.manifest());
    }

    /** The fortress has a raised grille in its template. Own only the temporary bars in its opening. */
    private Optional<List<BlockPos>> gateCells(boolean opening) {
        var entrance = SiteAccess.entrances(match.map, "fort").getFirst();
        var centre = new ConvoyRoute.Point(entrance.x()+.5, entrance.y(), entrance.z()+.5);
        if (!ArrivalScene.ready(level, centre, 5)) return Optional.empty();
        var expected = opening ? grille() : Blocks.AIR.defaultBlockState();
        var cells = new ArrayList<BlockPos>();
        for (int x = -4; x <= 4; x++) {
            for (int y = 0; y < 4; y++) {
                var cell = new BlockPos(entrance.x()+x, entrance.y()+y, entrance.z());
                if (level.getBlockState(cell) != expected) return Optional.empty();
                cells.add(cell);
            }
        }
        return Optional.of(cells);
    }

    private static net.minecraft.world.level.block.state.BlockState grille() {
        return Blocks.IRON_BARS.defaultBlockState().setValue(BlockStateProperties.WEST, true)
                .setValue(BlockStateProperties.EAST, true);
    }

    private boolean gate(boolean opening) {
        var checked = gateCells(opening);
        if (checked.isEmpty()) return false;
        var cells = checked.get();
        var expected = opening ? grille() : Blocks.AIR.defaultBlockState();
        var next = opening ? Blocks.AIR.defaultBlockState() : grille();
        for (var cell : cells) {
            if (!Battlefield.replace(level, cell, expected, next)) {
                for (var prior : cells) {
                    if (prior.equals(cell)) break;
                    Battlefield.replace(level, prior, next, expected);
                }
                return false;
            }
        }
        return true;
    }

    @Override public boolean openGate(long departure) {
        var state = match.s;
        if (state.departure == null || state.departure.id() != departure || !state.departure.fullIntro())
            return false;
        if (state.openedGate == departure) return true;
        if (state.openedGate != 0 || !gate(true)) return false;
        state.openedGate = departure;
        match.setDirty();
        return true;
    }

    @Override public boolean accept(Convoy.Delivery delivery) {
        var state = match.s;
        if (state.landing != null) return state.landing.equals(delivery);
        var departure = state.departure;
        if (state.phase != Match.Phase.LOBBY || !state.team.isEmpty()
                || !ArrivalPlan.matches(departure, match.campaign, route(), delivery)
                || departure.fullIntro() && state.openedGate != departure.id()) return false;
        if (match.campaign != null && !match.campaign.land(departure.id(), ArrivalPlan.positions(delivery))) return false;
        var rules = departure.rules();
        state.leader = (rules.commander() == null ? departure.leader() : rules.commander()).toString();
        state.deputy = rules.deputy() == null ? "" : rules.deputy().toString();
        for (var signed : departure.members()) {
            var member = new Match.Member(signed.name());
            member.kit = signed.kit();
            member.number = ++state.nextMember;
            member.ready = true;
            state.team.put(signed.id().toString(), member);
        }
        if (match.campaign == null) {
            match.start();
            if (match.campaign != null) {
                match.campaign.settings(rules.weather(),rules.quartermaster());
                match.campaign.friendlyFire(rules.fire().equals("friendly"));
            }
        } else {
            state.team.forEach((id, member) -> {
                Classes.recordIssue(member);
                match.campaign.setOfficer(id, member.kit.equals("officer"));
            });
            match.campaign.commanders(state.leader, state.deputy);
            state.phase = Match.Phase.ACTIVE;
            state.paused = false;
        }
        state.landing = delivery;
        state.revision++;
        match.setDirty();
        return true;
    }

    @Override public void stalled(long departure) {
        // The coordinator owns recovery and the wait counter. Do not mark the field match exhausted.
        match.setDirty();
    }

    @Override public void document(ServerPlayer reader, ArrivalView view, boolean open) {
        if (!reader.isFakePlayer()) ArrivalLink.document(reader, match.s.campaignId, view, open);
    }

    @Override public void frame(ServerPlayer passenger, ArrivalFrame frame) {
        if (!passenger.isFakePlayer()) ArrivalLink.frame(passenger, match.s.campaignId, frame);
    }

    @Override public void sound(ServerPlayer listener, ArrivalScene.Signal signal) {
        if (listener.isFakePlayer() || listener.hasDisconnected() || listener.serverLevel()!=level) return;
        var source = signal.source();
        var beat = ru.lastbahmut.audio.SceneSound.Beat.valueOf(signal.beat().name());
        ru.lastbahmut.network.AudioLink.scene(listener,
                new ru.lastbahmut.audio.SceneSound(beat,source.x(),source.y(),source.z(),signal.radius()));
    }

    @Override public void cue(ServerPlayer listener, ArrivalCoordinator.Cue cue, long operation, long version) {
        if (listener.hasDisconnected() || listener.isFakePlayer()) return;
        boolean bell = cue == ArrivalCoordinator.Cue.BELL;
        if (bell) {
            listener.playNotifySound(SoundEvents.BELL_BLOCK, SoundSource.BLOCKS,.65f,.85f);
        } else {
            listener.playNotifySound(SoundEvents.WOOD_HIT, SoundSource.BLOCKS,.68f,.65f);
            listener.playNotifySound(SoundEvents.WOODEN_BUTTON_CLICK_ON, SoundSource.BLOCKS,.28f,.8f);
        }
        listener.displayClientMessage(Component.translatable(bell
                ? "lastbahmut.02.departure.bell" : "lastbahmut.02.contract.signed"), true);
    }
}

/** Rules shared by the station preview and the final handover, independent of the game engine. */
final class ArrivalPlan {
    private ArrivalPlan() {}

    static Optional<ConvoyRoute> approach(Navigation nav) {
        var map = nav.map();
        if (map.id().equals("long")) return ArrivalRoute.winter(nav);
        // Short scenarios have no procession. Pick distinct walkable positions around the friendly spawn.
        var spawn = map.spawn(true);
        var yard = new ArrayList<ConvoyRoute.Point>();
        for (int radius = 0; radius <= 12 && yard.size() < 64; radius++) {
            for (int dx = -radius; dx <= radius; dx++) {
                for (int dz = -radius; dz <= radius; dz++) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) != radius) continue;
                    int x = spawn.x() + dx, z = spawn.z() + dz;
                    if (x < 1 || z < 1 || x >= map.width() - 1 || z >= map.length() - 1) continue;
                    int y = map.feet(x,z);
                    if (y > 0 && nav.fits(x+.5,y,z+.5,.35,2))
                        yard.add(new ConvoyRoute.Point(x+.5,y,z+.5));
                }
            }
        }
        return yard.isEmpty() ? Optional.empty() : Optional.of(new ConvoyRoute(List.of(), yard));
    }

    record Reservation(Campaign campaign, Convoy.Manifest manifest, int wagons) {}

    static Optional<Reservation> quote(Contract.Departure departure, ConvoyRoute route) {
        var members = departure.members();
        var ids = members.stream().map(Contract.Member::id).toList();
        var rules = departure.rules();
        if (departure.id() <= 0 || !rules.valid() || !ids.contains(departure.leader())
                || rules.commander() != null && !ids.contains(rules.commander())
                || rules.deputy() != null && !ids.contains(rules.deputy())
                || rules.deputy() != null && rules.commander() == null && rules.deputy().equals(departure.leader())
                || members.stream().anyMatch(member -> !Board.KITS.contains(member.kit())))
            return Optional.empty();
        try {
            Campaign campaign = rules.profile().equals("long")
                    ? Campaign.reserveWinter(departure.id(), ids.stream().map(UUID::toString).toList(),
                            rules.difficulty(), 4107, rules.preparation().equals("dynamic"))
                    : null;
            var manifest = manifest(campaign);
            var convoy = Convoy.start(departure.id(), ids, departure.fullIntro(), manifest);
            int wagons = convoy.wagons().size();
            if (route.capacity() < ids.size() + manifest.crew().size()
                    || departure.fullIntro() && !route.fits(wagons)) return Optional.empty();
            if (campaign != null) {
                if (!campaign.settings(rules.weather(),rules.quartermaster())) return Optional.empty();
                campaign.friendlyFire(rules.fire().equals("friendly"));
            }
            return Optional.of(new Reservation(campaign, manifest, wagons));
        } catch (IllegalArgumentException | IllegalStateException unavailable) {
            return Optional.empty();
        }
    }

    static Convoy.Manifest manifest(Campaign campaign) {
        if (campaign == null) return new Convoy.Manifest(List.of(), List.of());
        var muster = campaign.muster();
        return new Convoy.Manifest(muster.crew().stream()
                .map(crew -> new Convoy.Crew(crew.id(), Convoy.Role.valueOf(crew.role().name())))
                .toList(), muster.crates());
    }

    static boolean matches(Contract.Departure departure, Campaign campaign, ConvoyRoute route, Convoy.Delivery delivery) {
        if (departure == null || route == null || departure.id() != delivery.departure()
                || departure.rules().profile().equals("long") != (campaign != null)
                || !manifest(campaign).equals(delivery.manifest())) return false;
        var ids = departure.members().stream().map(Contract.Member::id).toList();
        if (ids.size() != delivery.players().size() || !delivery.players().keySet().containsAll(ids)
                || !route.yard().containsAll(delivery.players().values())
                || !route.yard().containsAll(delivery.crew().values())) return false;
        if (campaign == null) return delivery.crew().isEmpty();
        return campaign.muster().roster().equals(ids.stream().map(UUID::toString).toList())
                && campaign.canLand(departure.id(), positions(delivery));
    }

    static Map<Long,Muster.Position> positions(Convoy.Delivery delivery) {
        var result = new HashMap<Long,Muster.Position>();
        delivery.crew().forEach((id, p) -> result.put(id, new Muster.Position(p.x(),p.y(),p.z())));
        return result;
    }
}
