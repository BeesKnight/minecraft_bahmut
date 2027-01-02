package ru.lastbahmut.platform;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import ru.lastbahmut.LastBahmut;
import ru.lastbahmut.arrival.DepartureFlow;
import ru.lastbahmut.arrival.contract.Contract;
import ru.lastbahmut.arrival.scene.Convoy;
import ru.lastbahmut.campaign.Campaign;
import ru.lastbahmut.campaign.opening.Muster;
import ru.lastbahmut.maps.BattleMap;
import ru.lastbahmut.maps.SiteAccess;
import ru.lastbahmut.platform.map.ChunkFixture;
import ru.lastbahmut.platform.map.MapBuilder;

/** Drive a signed convoy on the real road and through the gate without network clients. */
@GameTestHolder(LastBahmut.ID)
@PrefixGameTestTemplate(false)
public final class ArrivalFlowGameTest {
    private static final long OPERATION = 37;
    private static final UUID LEADER = new UUID(0,1);
    private static final UUID DEPUTY = new UUID(0,2);
    private static final Set<UUID> PRESENT = Set.of(LEADER, DEPUTY);
    private final GameTestHelper test;
    private final ServerLevel level;
    private final Match match = new Match();
    private DepartureFlow flow;
    private ArrivalPort port;
    private ArrivalScene scene;
    private BlockPos gate;

    private ArrivalFlowGameTest(GameTestHelper test) {
        this.test = test;
        level = test.getLevel();
    }

    private void prepare() {
        var rules = Contract.Rules.defaults().command(LEADER, DEPUTY);
        flow = new DepartureFlow(OPERATION, rules);
        var station = flow.station();
        for (var id : List.of(LEADER, DEPUTY)) {
            String kit = id.equals(LEADER) ? "engineer" : "medic";
            station.join(id, id.equals(LEADER) ? "Leader" : "Medic");
            for (var action : List.of(Contract.Action.KIT, Contract.Action.SIGN)) {
                var request = new Contract.Request(UUID.randomUUID(), OPERATION, station.view(id).version(),
                        action, kit, null);
                test.assertTrue(station.apply(id, request, true).changed(), "Station request failed " + action);
            }
        }
        station.lockProfile(station.view(LEADER).plan());
        match.s.arrival = new ArrivalCoordinator(OPERATION, rules);
        match.s.profile = "long";
        match.map = BattleMap.load(match.s.profile);
        match.s.mapVersion = match.map.version();
        match.s.buildVersion = MapBuilder.version(match.map);
        match.s.phase = Match.Phase.LOBBY;
        match.s.terrain.bind(level);
        port = new ArrivalPort(match, level);
        match.s.arrival.bind(match, port);
        var entrance = SiteAccess.entrances(match.map, "fort").getFirst();
        gate = new BlockPos(entrance.x(), entrance.y(), entrance.z());
        var route = port.route();
        var tail = route.point(0);
        var head = route.point(route.length());
        for (int x = (gate.getX()-12)>>4; x <= (gate.getX()+12)>>4; x++) {
            for (int z = ((int)head.z()-8)>>4; z <= ((int)tail.z()+8)>>4; z++)
                ChunkFixture.paint(level, match.map, x, z);
        }
        test.assertTrue(level.getBlockState(gate).isAir(), "Blocked initial arch");
        test.assertTrue(flow.tick(port) == DepartureFlow.Event.BELL, "No countdown: " + station.view(LEADER).ready());
        for (int tick = 1; tick < Contract.COUNTDOWN; tick++)
            test.assertTrue(flow.tick(port) == DepartureFlow.Event.NONE, "Premature departure");
        test.assertTrue(flow.tick(port) == DepartureFlow.Event.DEPARTURE, "Departure failed");
        test.assertTrue(match.campaign.muster().state() == Muster.State.RESERVED && match.s.team.isEmpty(),
                "Reserved crew already in play");
        test.assertTrue(level.getBlockState(gate).is(Blocks.IRON_BARS), "Gate never closed");
        test.assertTrue(!port.openGate(OPERATION+1), "Foreign departure opened the gate");
        test.assertTrue(port.reserve(match.s.departure).orElseThrow().equals(flow.convoy().save().manifest()),
                "Repeated reservation changed the manifest");
        scene = new ArrivalScene(flow.convoy(), port);
    }

    private void reload() {
        flow.checkpoint();
        var saved = flow.convoy().save();
        scene.clear();
        // The GameTest server has no network clients. Drive the public departure state separately.
        var departure = Match.JSON.toJson(flow);
        match.restore(match.bytes());
        match.s.terrain.bind(level);
        match.s.terrain.reconcile(level);
        port = new ArrivalPort(match, level);
        match.s.arrival.bind(match, port);
        flow = Match.JSON.fromJson(departure, DepartureFlow.class);
        test.assertTrue(saved.equals(flow.convoy().save()), "Seats, passengers or progress lost on reload");
        scene = new ArrivalScene(flow.convoy(), port);
    }

    private void drive() {
        int initial = match.campaign.reserve();
        reload();
        int gateTick = -1;
        for (int step = 1; step <= Convoy.LENGTH; step++) {
            var convoy = flow.convoy();
            convoy.advance(PRESENT, scene);
            test.assertTrue(convoy.tick() == step, "Blocked on the winter approach at " + step);
            if (gateTick < 0 && match.s.openedGate == OPERATION) {
                gateTick = step;
                test.assertTrue(level.getBlockState(gate).isAir(), "Grille still blocks the carriage");
                test.assertTrue(port.openGate(OPERATION), "Gate operation not idempotent");
                reload();
            } else if (step == 600) {
                reload();
                test.assertTrue(level.getBlockState(gate).is(Blocks.IRON_BARS), "Lost closed grille on reload");
            }
            if (step < Convoy.LENGTH)
                test.assertTrue(match.campaign.reserve() == initial && !match.active() && match.time() == 0,
                        "Field progressed before dismount");
        }
        test.assertTrue(gateTick > Convoy.ORDER && gateTick <= Convoy.GATE, "Gate timing");
        var delivery = flow.convoy().delivery();
        test.assertTrue(delivery != null && delivery.equals(match.s.landing), "Missing delivery receipt");
        test.assertTrue(match.active() && match.campaign.muster().state() == Muster.State.LANDED
                && match.s.team.size() == PRESENT.size() && match.s.leader.equals(LEADER.toString())
                && match.s.deputy.equals(DEPUTY.toString()), "Roster or command assignment lost");
        test.assertTrue(match.s.team.get(LEADER.toString()).kit.equals("engineer")
                && match.s.team.get(DEPUTY.toString()).kit.equals("medic"), "Wrong signed kits");
        test.assertTrue(delivery.players().values().stream().allMatch(scene::safe)
                && delivery.crew().values().stream().allMatch(scene::safe), "Unsafe landing position");
        int paid = match.campaign.reserve();
        test.assertTrue(paid < initial && port.accept(delivery), "Missing payment or rejected repeat");
        reload();
        test.assertTrue(port.accept(delivery) && match.campaign.reserve() == paid,
                "Double charge after restoring the receipt");
        var wrong = new Convoy.Delivery(OPERATION+1, delivery.manifest(), delivery.players(), delivery.crew());
        test.assertTrue(!port.accept(wrong) && match.campaign.reserve() == paid, "Foreign cargo credited");
        var position = delivery.players().get(LEADER);
        match.campaign.tick(List.of(new Campaign.Player(LEADER.toString(), position.x(), position.z(), true)), List.of());
        test.assertTrue(match.time() == 1 && match.campaign.openingBattle() != null, "First battle did not start");
        System.out.println("LB-ARRIVAL-FLOW PASS winter approach, gate=" + gateTick + ", crew="
                + delivery.crew().size() + ", crates=" + delivery.manifest().crates().size()
                + ", dismount=1500, reserve=" + initial + "->" + paid + ", first battle");
    }

    @GameTest(template = "stand", batch = "arrival-flow", timeoutTicks = 24000)
    public static void winterArrival(GameTestHelper test) {
        var run = new ArrivalFlowGameTest(test);
        try {
            run.prepare();
            run.drive();
        } finally {
            if (run.scene != null) run.scene.clear();
            if (run.port != null && run.match.s.departure != null && run.match.s.openedGate == 0)
                run.port.openGate(OPERATION);
            Battlefield.detach(run.level);
        }
        test.succeed();
    }
}
