package ru.lastbahmut.platform;

import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import ru.lastbahmut.arrival.ArrivalFrame;
import ru.lastbahmut.arrival.ArrivalView;
import ru.lastbahmut.arrival.ArrivalView.Page;
import ru.lastbahmut.arrival.DepartureFlow;
import ru.lastbahmut.arrival.contract.Contract;
import ru.lastbahmut.arrival.contract.Contract.Action;
import ru.lastbahmut.arrival.contract.Contract.Request;
import ru.lastbahmut.arrival.contract.Contract.Result;
import ru.lastbahmut.arrival.station.StationPlan;
import ru.lastbahmut.arrival.scene.Convoy;
import ru.lastbahmut.arrival.scene.ConvoyRoute;
import ru.lastbahmut.core.Requests;
import ru.lastbahmut.network.ArrivalLink;
import ru.lastbahmut.network.Link;

import java.util.*;

/**
 * One per explicitly enabled world. Only call on the logical server thread.
 * Store this object in Match.State. Re-bind the transient endpoints after loading.
 */
final class ArrivalCoordinator {
    enum Cue { BELL, STAMP }

    interface Port extends DepartureFlow.Front, ArrivalScene.Front {
        void document(ServerPlayer reader, ArrivalView view, boolean open);
        void frame(ServerPlayer passenger, ArrivalFrame frame);
        void cue(ServerPlayer listener, Cue cue, long operation, long version);
    }

    private static final String INVALID = "lastbahmut.02.departure.invalid";
    private final DepartureFlow flow;
    private final ArrivalSession session = new ArrivalSession();
    private Requests lateRequests = new Requests();

    private transient Match match;
    private transient Port port;
    private transient ArrivalScene scene;
    private transient ArrivalDrills drills;
    private transient Map<UUID, Document> readers;
    private transient int rejoinTicks;
    private transient boolean seating;
    private transient boolean stopping;
    private transient boolean journalledCommand;
    private transient Preparation preparation;
    private transient ConvoyRoute checkedRoute;
    private transient int checkedWagons;
    private transient boolean routeFits;
    private transient int yardCapacity;

    private record Document(Page page, String kit, ArrivalView sent) {}

    ArrivalCoordinator(long operation, Contract.Rules rules) {
        flow = new DepartureFlow(operation, rules);
    }

    void bind(Match match, Port port) {
        this.match = Objects.requireNonNull(match);
        this.port = Objects.requireNonNull(port);
        stopping = false;
        preparation = new Preparation();
        checkedRoute = null;
        rejoinTicks = 0;
        readers = new HashMap<>();
        drills = new ArrivalDrills();
        if (flow.convoy() != null && !flow.landed()) scene = new ArrivalScene(flow.convoy(), port, this::saveScene);
    }

    /** The provider owns map and terrain readiness. Check the actual geometry of its
     * immutable route too. A replacement route gets its own check even for the same plan. */
    private final class Preparation implements DepartureFlow.Front {
        @Override public DepartureFlow.Preparation prepare(Contract.View party) {
            var result = port.prepare(party);
            var ready = result.ready();
            if (!ready.all() || result.operation() != party.operation() || result.plan() != party.plan())
                return result;
            var route = port.route();
            int seats = party.members().size();
            int wagons = Math.ceilDiv(seats, 4);
            boolean full = party.rules().profile().equals("long") && !(party.canSkip() && party.rules().fast());
            if (checkedRoute != route || checkedWagons != wagons) {
                checkedRoute = route;
                checkedWagons = wagons;
                yardCapacity = route == null ? 0 : route.capacity();
                routeFits = route != null && route.fits(wagons);
            }
            return new DepartureFlow.Preparation(result.operation(), result.plan(),
                    new Contract.Ready(true, yardCapacity >= seats, !full || routeFits, true));
        }

        @Override public Optional<Convoy.Manifest> reserve(Contract.Departure departure) {
            return port.reserve(departure);
        }
    }

    private void saveScene() {
        flow.checkpoint();
        match.checkpoint();
    }

    ArrivalDrills drills() { return drills; }
    void restart(Match fresh, Port endpoint) {
        var party=flow.station().view(null);
        next(Math.incrementExact(party.operation()),party.rules(),fresh,endpoint);
    }

    boolean travelling() { return flow.left() && !flow.landed(); }

    boolean protectedPlayer(ServerPlayer p) {
        if (!flow.left() || session.deployed(p.getUUID())
                || flow.landed() && match.s.phase == Match.Phase.FINISHED) return false;
        return flow.convoy() != null ? flow.convoy().contains(p.getUUID())
                : flow.station().view(null).member(p.getUUID()).isPresent();
    }

    boolean blockSeatChange(ServerPlayer p) {
        return !seating && !stopping && !p.hasDisconnected() && protectedPlayer(p);
    }

    private void saveAction(UUID id) {
        // Legacy commands already run inside MatchServer's outer request journal.
        if (journalledCommand) match.setDirty();
        else match.commit(id);
    }

    private ServerPlayer online(UUID id) {
        var p = port.level().getServer().getPlayerList().getPlayer(id);
        return p == null || p.hasDisconnected() ? null : p;
    }

    private Set<UUID> connected() {
        var ids = new HashSet<UUID>();
        for (var member : flow.station().view(null).members()) {
            var p = online(member.id());
            if (p != null && Participants.enrolled(p) && (flow.left()
                    || p.serverLevel().dimension().equals(ArrivalStation.STATION))) ids.add(member.id());
        }
        return ids;
    }

    private Contract register(UUID id) {
        return flow.left() ? session.existing(id) : flow.station();
    }

    private static void notice(ServerPlayer p, String key) {
        if (!key.isEmpty()) p.displayClientMessage(Component.translatable(key), true);
    }

    /** A player can have a station player.dat from before the last free place was filled.
     * Never strand that player on a closed platform without the papers needed to leave. */
    private void refuseStation(ServerPlayer p, String key) {
        if (Participants.enrolled(p)) {
            drills.cancel(p);
            Participants.leave(p);
            if (!Participants.enrolled(p) && !p.isFakePlayer()) ArrivalLink.close(p, match.s.campaignId);
        }
        notice(p, key);
    }

    /** true consumes the login, including a refusal. Do not run automatic vanilla lobby cleanup afterwards. */
    boolean connect(ServerPlayer p) {
        if (session.optedOut(p)) return true;
        UUID id = p.getUUID();
        if (protectedPlayer(p)) {
            Participants.preserve(p);
            Participants.clearLoadout(p);
            Participants.scene(p, true);
            if (flow.landed()) {
                if (deploy(p)) match.checkpoint();
            } else port.frame(p, flow.frame(id, false, connected()));
            return true;
        }
        if (flow.landed() && match.active()) {
            if (match.s.team.containsKey(Match.id(p)) || match.s.departed.containsKey(Match.id(p))) {
                if (match.s.departed.containsKey(Match.id(p)) && match.s.team.size() >= Contract.CAPACITY)
                    refuseStation(p, Result.FULL.key());
                else if (!session.restore(port.level(), p, match)) notice(p, INVALID);
                return true;
            }
        }
        var station = flow.station();
        var view = station.view(id);
        String name = p.getGameProfile().getName();
        int slot = view.members().size();
        if (flow.left()) {
            int occupied = flow.landed() ? match.s.team.size() : slot;
            if (occupied >= Contract.CAPACITY && match.s.phase != Match.Phase.FINISHED) {
                session.removeLate(id);
                refuseStation(p, Result.FULL.key());
                return true;
            }
            var lobby = port.level().getServer().getLevel(ArrivalStation.STATION);
            if (lobby != null) slot = lobby.players().size();
            station = session.late(id, name, station);
        } else {
            var result = station.join(id, name);
            if (result != Result.JOINED && result != Result.UNCHANGED) {
                refuseStation(p, result.key());
                return true;
            }
            slot = station.view(id).members().stream().map(Contract.Member::id).toList().indexOf(id);
        }
        if (!session.station(p, slot)) {
            unregister(id);
            refuseStation(p, "lastbahmut.02.departure.offline");
            return true;
        }
        var member = station.view(id).member(id).orElseThrow();
        if (!member.kit().isEmpty()) ArrivalKits.fit(p, member.kit());
        if (!p.isFakePlayer()) ArrivalLink.station(p, match.s.campaignId);
        match.setDirty();
        return true;
    }

    private void unregister(UUID id) {
        readers.remove(id);
        if (flow.left()) session.removeLate(id);
        else flow.station().leave(id);
        match.setDirty();
    }

    void disconnect(ServerPlayer p) {
        if (stopping) return;
        var replacement = online(p.getUUID());
        if (replacement != null && replacement != p) return;
        if (protectedPlayer(p)) {
            seating = true;
            try { if (scene != null) scene.disconnect(p); }
            finally { seating = false; }
            // MatchServer skips field logout in transit, even if the seat was already in FRONT.
            // Save this exact tick so a restart with an empty column cannot rewind the ride.
            match.checkpoint();
        } else if (p.serverLevel().dimension().equals(ArrivalStation.STATION)) {
            drills.cancel(p);
            ArrivalKits.clear(p);
            unregister(p.getUUID());
            match.checkpoint();
        }
        readers.remove(p.getUUID());
    }

    private void home(ServerPlayer p) {
        drills.cancel(p);
        if (session.home(p)) {
            if (!p.isFakePlayer()) ArrivalLink.close(p, match.s.campaignId);
            unregister(p.getUUID());
            if (!journalledCommand) match.checkpoint();
        } else notice(p, INVALID);
    }

    /** Native block use. The station guard handles all other vanilla interactions. */
    boolean interact(ServerPlayer p, BlockPos pos) {
        if (!p.serverLevel().dimension().equals(ArrivalStation.STATION)) return false;
        if (protectedPlayer(p) || p.isSpectator() || !p.isAlive()) return true;
        var hit = ArrivalStation.interact(p, pos);
        if (hit.isEmpty()) return false;
        var point = hit.get();
        var id = p.getUUID();
        if (point.kind() == StationPlan.Kind.HOME) {
            if (Participants.enrolled(p)) home(p);
            return true;
        }
        var contract = register(id);
        if (contract == null) return true;
        var view = contract.view(id);
        var member = view.member(id);
        if (member.isEmpty()) return true;
        switch (point.kind()) {
            case DRILL -> drills.start(p, point.id(), member.get().kit());
            case KIT -> {
                var request = new Request(UUID.randomUUID(), view.operation(), view.version(), Action.KIT, point.id(), null);
                String key = apply(p, contract, request);
                show(p, Page.KIT, point.id(), key, request.id(), true);
            }
            case CONTRACT -> show(p, Page.CONTRACT, "", "", null, true);
            case TABLE -> show(p, Page.DESK, "", "", null, true);
            case BOARD -> show(p, Page.BOARD, "", "", null, true);
        }
        return true;
    }

    private void show(ServerPlayer p, Page page, String kit, String key, UUID request, boolean open) {
        var id = p.getUUID();
        var contract = register(id);
        if (contract == null) return;
        Contract.View sheet = contract.view(id);
        if (flow.left()) {
            // Include the unit the recruit is joining, without giving them a vote on the frozen roll.
            var members = new ArrayList<>(sheet.members());
            if (flow.landed()) {
                match.s.team.forEach((uuid, soldier) -> {
                    if (!uuid.equals(id.toString()))
                        members.add(new Contract.Member(UUID.fromString(uuid), soldier.name, soldier.role(), true));
                });
            } else members.addAll(flow.station().view(id).members());
            sheet = new Contract.View(sheet.operation(), sheet.version(), sheet.plan(), sheet.rules(),
                    flow.station().view(id).leader(), members.subList(0, Math.min(members.size(), Contract.CAPACITY)),
                    sheet.ready(), 0, false, false);
        }
        var view = new ArrivalView(page, sheet, kit, key, request, id, contract.locked(), flow.left(),
                flow.landed() && page == Page.CONTRACT ? session.options(port.level(), p, match) : List.of());
        var previous = readers.put(id, new Document(page, kit, view));
        if (open || request != null || previous == null || !view.equals(previous.sent())) port.document(p, view, open);
    }

    /** Caller validates the campaign envelope, size and input rate before decoding the request. */
    void input(ServerPlayer p, Request request) {
        if (request == null || request.id() == null || request.action() == null) {
            notice(p, INVALID);
            return;
        }
        var id = p.getUUID();
        if (request.action() == Action.RECOVER) {
            if (protectedPlayer(p)) {
                long before = flow.recoveryVersion();
                var result = flow.recover(id, request, connected());
                notice(p, result.key());
                if (flow.recoveryVersion() != before) saveAction(request.id());
            }
            return;
        }
        if (protectedPlayer(p)) return;
        if (!p.serverLevel().dimension().equals(ArrivalStation.STATION)) {
            // A successful late sign removes the register and changes dimension before its
            // acknowledgement arrives. A retry is still answered from the original journal.
            if (session.deployed(id) && p.serverLevel() == port.level() && lateRequests.seen(id, request.id())) {
                var previous = lateRequests.issue(id, request.id(), request.version(), -1, request.toString(),
                        () -> Requests.Receipt.translated(INVALID, ""));
                notice(p, lateKey(previous));
            }
            return;
        }
        var contract = register(id);
        if (contract == null) return;
        String key = apply(p, contract, request);
        var doc = readers.get(id);
        if (doc != null) show(p, doc.page(), doc.kit(), key, request.id(), false);
        else notice(p, key);
    }

    private String apply(ServerPlayer p, Contract contract, Request req) {
        var id = p.getUUID();
        boolean reachable = p.isAlive() && !p.isSpectator() && Participants.enrolled(p)
                && ArrivalContractCommands.reachable(p, req);
        if (req.action() == Action.KIT && !ArrivalKits.ready(p)) reachable = false;
        if (flow.left() && req.action() == Action.SIGN) return reinforce(p, contract, req, reachable);
        var receipt = contract.apply(id, req, reachable);
        match.setDirty();
        if (!receipt.changed()) return receipt.result().key();
        var view = contract.view(id);
        switch (receipt.result()) {
            case KIT_SELECTED -> {
                drills.cancel(p);
                ArrivalKits.fit(p, req.kit());
            }
            case SIGNED, CONFIGURED -> {
                if (id.equals(view.leader())) contract.lockProfile(view.plan());
                if (receipt.result() == Result.SIGNED) port.cue(p, Cue.STAMP, view.operation(), view.version());
            }
            default -> {}
        }
        saveAction(req.id());
        return receipt.result().key();
    }

    private String reinforce(ServerPlayer p, Contract contract, Request req, boolean reachable) {
        if (req.kit() == null || req.kit().length() > 96 || req.rules() != null) return INVALID;
        var id = p.getUUID();
        var view = contract.view(id);
        boolean replay = lateRequests.seen(id, req.id());
        var reply = lateRequests.issue(id, req.id(), req.version(), view.version(), req.toString(), () -> {
            String key;
            if (req.operation() != view.operation()) key = Result.STALE.key();
            else if (!reachable) key = Result.TOO_FAR.key();
            else if (!flow.landed()) key = "lastbahmut.02.departure.wait";
            else {
                key = session.check(port.level(), p, match, req.kit());
                if (key.isEmpty()) {
                    String kit = view.member(id).orElseThrow().kit();
                    var sign = new Request(req.id(), req.operation(), req.version(), Action.SIGN, kit, null);
                    var signed = contract.apply(id, sign, true);
                    key = signed.result().key();
                    if (signed.changed()) {
                        drills.cancel(p);
                        String refusal = session.admit(port.level(), p, match, req.kit());
                        if (refusal.isEmpty()) {
                            readers.remove(id);
                        } else {
                            contract.apply(id, new Request(UUID.randomUUID(), req.operation(), contract.view(id).version(),
                                    Action.REVOKE, kit, null), true);
                            key = refusal;
                        }
                    }
                }
            }
            return Requests.Receipt.translated(key, "");
        });
        if (!replay && reply.status() == Requests.Status.REPLY && Result.SIGNED.key().equals(reply.key())
                && session.deployed(id) && p.serverLevel() == port.level()) {
            match.s.revision++;
            saveAction(req.id());
            port.cue(p, Cue.STAMP, view.operation(), contract.view(id).version());
            if (!p.isFakePlayer()) {
                ArrivalLink.landed(p, match.s.campaignId);
                Link.send(p, Views.forPlayer(p, match), false);
                if (match.campaign != null) ArrivalSession.brief(p, match.campaign);
            }
        } else if (!replay) match.setDirty();
        return lateKey(reply);
    }

    private static String lateKey(Requests.Receipt reply) {
        return switch (reply.status()) {
            case CHANGED -> Result.CHANGED.key();
            case STALE -> Result.STALE.key();
            case REPLY -> reply.key();
        };
    }

    /**
     * Run inside the existing campaign, revision and request journal. Consume lobby commands
     * even if malformed. Let field orders, including the classic first strike, keep their owners.
     */
    boolean command(ServerPlayer p, String line, UUID requestId) {
        journalledCommand = true;
        try { return legacy(p, line.trim(), requestId); }
        finally { journalledCommand = false; }
    }

    private boolean legacy(ServerPlayer p, String line, UUID requestId) {
        if (protectedPlayer(p)) return true;
        boolean atStation = p.serverLevel().dimension().equals(ArrivalStation.STATION);
        String action = line.trim().split("\\s+", 2)[0];
        if (line.equals("leave")) {
            if (atStation) home(p);
            else if (Participants.enrolled(p)) {
                Orders.issue(port.level(), p, match, "leave");
                if (session.home(p) && !p.isFakePlayer()) ArrivalLink.close(p, match.s.campaignId);
            }
            return true;
        }
        if (line.equals("join")) {
            if (!atStation && !Participants.enrolled(p)) {
                session.resumeAuto(p);
                connect(p);
            }
            return true;
        }
        if (action.equals("replay")) {
            // Neither the old mill reset nor Orders.start may skip a new set of contracts.
            // The chosen variant remains editable at the next leader's desk.
            if (flow.landed() && match.s.phase == Match.Phase.FINISHED && p.serverLevel() == port.level()
                    && match.s.team.containsKey(Match.id(p)) && match.lead(p) && Participants.enrolled(p)
                    && (match.campaign != null && line.equals("replay campaign")
                    || match.mill != null && line.startsWith("replay ")
                    && Contract.Rules.VARIANTS.contains(line.substring("replay ".length())))) {
                match.replay(port.level());
            } else notice(p, INVALID);
            return true;
        }
        if (flow.landed() && !atStation && match.s.team.containsKey(Match.id(p))
                && !Set.of("create", "join", "leave").contains(action)) return false;
        if (!ArrivalContractCommands.handles(line)) return atStation && !Set.of("save", "status", "help").contains(action);
        var contract = register(p.getUUID());
        if (contract != null && atStation) {
            var req = ArrivalContractCommands.parse(line, requestId, contract.view(p.getUUID()), p.getUUID());
            if (req.isPresent()) input(p, req.get());
            else notice(p, INVALID);
        } else notice(p, INVALID);
        return true;
    }

    private boolean deploy(ServerPlayer p) {
        var id = p.getUUID();
        var point = flow.convoy().delivery().players().get(id);
        if (session.deploy(port.level(), p, match, point)) {
            match.setDirty();
            port.frame(p, flow.frame(id, false, Set.of()));
            return true;
        }
        var end = flow.frame(id, false, Set.of());
        port.frame(p, new ArrivalFrame(end.departure(), end.tick(), end.winter(), true, false,
                true, end.version(), false));
        return false;
    }

    private boolean pendingLandings() {
        boolean pending = false;
        for (var id : flow.convoy().seats().keySet()) {
            if (session.deployed(id)) continue;
            var p = online(id);
            if (p == null) continue;
            pending = true;
            if (port.level().getServer().getTickCount() % 20 == 0 && deploy(p)) match.checkpoint();
        }
        return pending;
    }

    private void refresh() {
        for (var entry : List.copyOf(readers.entrySet())) {
            var p = online(entry.getKey());
            var doc = entry.getValue();
            if (p == null || !p.serverLevel().dimension().equals(ArrivalStation.STATION)) {
                readers.remove(entry.getKey());
                continue;
            }
            var kind = switch (doc.page()) {
                case DESK -> StationPlan.Kind.TABLE;
                case BOARD -> StationPlan.Kind.BOARD;
                case CONTRACT -> StationPlan.Kind.CONTRACT;
                case KIT -> StationPlan.Kind.KIT;
            };
            if (!ArrivalStation.near(p, kind, doc.kit())) readers.remove(entry.getKey());
            else show(p, doc.page(), doc.kit(), "", null, false);
        }
    }

    /** Called even in EMPTY and BUILDING. A true result prohibits the entire field simulation this tick. */
    boolean tick() {
        var server = port.level().getServer();
        var station = server.getLevel(ArrivalStation.STATION);
        if (station != null && !station.players().isEmpty()) {
            ArrivalStation.tick(station, travelling() || flow.station().view(null).remaining() > 0);
            YardAudio.station(station, travelling());
            for (var p : List.copyOf(station.players())) {
                if (p.hasDisconnected() || protectedPlayer(p) || !Participants.enrolled(p)) continue;
                drills.tick(p);
                if (server.getTickCount() % 10 == 0) {
                    var register = register(p.getUUID());
                    if (register != null) ArrivalGuidance.tick(p, register.view(p.getUUID()), flow.left(), flow.landed());
                }
            }
            if (server.getTickCount() % 5 == 0) {
                ArrivalStationProps.departures(station, flow.station().view(null), flow.station().locked());
                refresh();
            }
        }
        if (flow.landed()) return match.active() && pendingLandings();
        var party = flow.station().view(null);
        var ids = connected();
        if (!flow.left() && ids.size() < party.members().size()) {
            // Resume a saved bell only with its actual signatories. A normal logout removes its
            // player immediately. After a restart allow a group to reconnect before releasing slots.
            if (server.getPlayerList().getPlayers().isEmpty() || ++rejoinTicks < Contract.COUNTDOWN) return true;
            for (var member : party.members()) if (!ids.contains(member.id())) unregister(member.id());
            match.checkpoint();
        }
        rejoinTicks = 0;
        if (ids.isEmpty()) {
            if (scene != null) {
                seating = true;
                try { scene.clear(); }
                finally { seating = false; }
            }
            return true;
        }
        var event = flow.tick(preparation);
        if (event == DepartureFlow.Event.BELL) {
            match.checkpoint();
            for (var id : ids) port.cue(online(id), Cue.BELL, party.operation(), server.getTickCount());
        }
        if (event == DepartureFlow.Event.BLOCKED || event == DepartureFlow.Event.DEPARTURE) {
            for (var id : ids) {
                var p = online(id);
                readers.remove(id);
                drills.cancel(p);
                ArrivalKits.clear(p);
                Participants.scene(p, true);
            }
            if (event == DepartureFlow.Event.DEPARTURE) scene = new ArrivalScene(flow.convoy(), port, this::saveScene);
            else port.stalled(party.operation());
        }
        if (scene != null) {
            int before = flow.convoy().tick();
            seating = true;
            try { scene.tick(); }
            finally { seating = false; }
            flow.checkpoint();
            if (before != flow.convoy().tick() && flow.convoy().tick() % 100 == 0
                    && flow.convoy().tick() != Convoy.ORDER && !flow.landed()) match.checkpoint();
        }
        if (flow.left()) {
            for (var id : ids) {
                var p = online(id);
                if (p == null) continue;
                if (flow.landed()) deploy(p);
                else port.frame(p, flow.frame(id, p.isPassenger(), ids));
            }
            if (flow.landed()) scene = null;
        }
        match.setDirty();
        if (event == DepartureFlow.Event.BLOCKED || event == DepartureFlow.Event.DEPARTURE || flow.landed())
            match.checkpoint();
        return true;
    }

    /** Hand this coordinator to the fresh Match.State after the previous campaign has been closed. */
    void next(long operation, Contract.Rules rules, Match fresh, Port endpoint) {
        var players = port.level().getServer().getPlayerList().getPlayers().stream()
                .filter(p -> !p.hasDisconnected() && Participants.enrolled(p) && !session.optedOut(p))
                .sorted(Comparator.comparing(p -> !session.deployed(p.getUUID()))).toList();
        for (var p : players) drills.cancel(p);
        flow.next(operation, rules);
        session.reset();
        lateRequests = new Requests();
        bind(fresh, endpoint);
        players.forEach(this::connect);
        match.setDirty();
    }

    void stop() {
        stopping = true;
        if (scene != null) scene.clear();
        var level = port.level().getServer().getLevel(ArrivalStation.STATION);
        if (level != null) for (var p : level.players()) drills.cancel(p);
        readers.clear();
    }
}
