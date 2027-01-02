package ru.lastbahmut.arrival.session;

import com.google.gson.Gson;
import org.junit.jupiter.api.Test;
import ru.lastbahmut.arrival.contract.Contract;
import ru.lastbahmut.arrival.contract.Contract.Action;
import ru.lastbahmut.arrival.contract.Contract.Request;
import ru.lastbahmut.arrival.contract.Contract.Result;
import ru.lastbahmut.arrival.session.Reinforcements.Group;
import ru.lastbahmut.arrival.session.Reinforcements.Terms;
import ru.lastbahmut.campaign.Campaign;
import ru.lastbahmut.maps.BattleMap;
import ru.lastbahmut.transport.PassengerTrip.Stop;
import ru.lastbahmut.transport.WagonRoute;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class ReinforcementsTest {
    private static final UUID FIRST = new UUID(0, 1), RECRUIT = new UUID(0, 2);

    private static Request request(Contract c, UUID player, Action action) {
        var view = c.view(player);
        return new Request(UUID.randomUUID(), view.operation(), view.version(), action, "medic", null);
    }

    private static Contract closed() {
        var c = new Contract(1, Contract.Rules.defaults());
        c.join(FIRST, "First");
        c.apply(FIRST, request(c, FIRST, Action.KIT), true);
        c.apply(FIRST, request(c, FIRST, Action.SIGN), true);
        c.ready(1, new Contract.Ready(true, true, true, true));
        for (int i = 0; i <= Contract.COUNTDOWN; i++) c.tick();
        assertTrue(c.departure().isPresent());
        return c;
    }

    @Test void reconnectPreservesExistingSignatureAndDoesNotRestartTheColumn() {
        var main = closed();
        var original = main.departure();
        var roll = new Reinforcements();
        var late = roll.late(RECRUIT, "Second", main);
        assertSame(late, roll.late(RECRUIT, "Second", main));
        assertEquals(Result.KIT_SELECTED, late.apply(RECRUIT, request(late, RECRUIT, Action.KIT), true).result());
        var sign = request(late, RECRUIT, Action.SIGN);
        assertEquals(Result.SIGNED, late.apply(RECRUIT, sign, true).result());
        var loaded = reload(roll);
        var recovered = loaded.existing(RECRUIT);
        assertTrue(recovered.view(RECRUIT).member(RECRUIT).orElseThrow().signed());
        assertTrue(recovered.apply(RECRUIT, sign, true).replay());
        assertFalse(recovered.apply(RECRUIT, sign, true).changed());
        for (int i = 0; i < 300; i++) assertTrue(recovered.tick().isEmpty());
        assertEquals(original, main.departure());
        assertFalse(main.seen(RECRUIT));
        loaded.complete(RECRUIT);
        var finished = reload(loaded);
        assertTrue(finished.deployed(RECRUIT));
        assertNull(finished.existing(RECRUIT));
        assertFalse(finished.deployed(FIRST));
    }

    private static Reinforcements reload(Reinforcements roll) {
        var gson = new Gson();
        return gson.fromJson(gson.toJson(roll), Reinforcements.class);
    }

    @Test void withdrawalAndReplayInvalidateOldPacketsEvenWhenPersonalVersionsMatch() {
        var roll = new Reinforcements();
        var main = closed();
        var first = roll.late(RECRUIT, "Second", main);
        var choose = request(first, RECRUIT, Action.KIT);
        assertTrue(roll.removeLate(RECRUIT));
        var second = roll.late(RECRUIT, "Second", main);
        assertEquals(Result.STALE, second.apply(RECRUIT, choose, true).result());
        roll.complete(RECRUIT);
        roll.reset();
        assertFalse(roll.deployed(RECRUIT));
        var fresh = roll.late(RECRUIT, "Second", main);
        assertNotEquals(first.view(RECRUIT).operation(), fresh.view(RECRUIT).operation());
        assertNotEquals(second.view(RECRUIT).operation(), fresh.view(RECRUIT).operation());
        assertEquals(Result.STALE, fresh.apply(FIRST, request(fresh, RECRUIT, Action.KIT), true).result());
        assertEquals(Result.NOT_MEMBER, fresh.apply(FIRST, request(fresh, FIRST, Action.KIT), true).result());
    }

    @Test void millDoesNotUseAnArmyOrASecondDeparture() {
        var mill = BattleMap.load("mill");
        var terms = new Terms(RECRUIT, 4, 1, 1, "medic", true);
        var options = Reinforcements.routes(terms, mill, null, null, null, at -> at);
        assertEquals(1, options.size());
        var offer = options.getFirst();
        assertEquals(mill.spawn(true), offer.landing());
        assertEquals(1, offer.option().available());
        assertEquals(offer, Reinforcements.select(options, offer.option().id()));
        assertNull(Reinforcements.select(options, ""));
        assertNull(Reinforcements.select(options, "forged"));
        var unsafe = Reinforcements.routes(terms, mill, null, null, null, at -> null);
        assertTrue(unsafe.getFirst().option().key().endsWith("unsafe"));
        assertNull(Reinforcements.select(unsafe, ""));
    }

    @Test void noFreeSeatOrNoReserveBlocksEntryButMissingEquipmentOnlyChangesTheQuote() {
        var map = BattleMap.load("long");
        var campaign = Campaign.start("long", 1, 2, 4107);
        int reserve = campaign.reserve();
        var free = new Terms(RECRUIT, 8, 1, reserve, "medic", true);
        var full = new Terms(RECRUIT, 8, 0, reserve, "medic", true);
        var empty = new Terms(RECRUIT, 8, 1, 0, "medic", true);
        var depleted = new Terms(RECRUIT, 8, 1, reserve, "medic", false);
        var original = Reinforcements.routes(free, map, campaign, null, null, at -> at);
        var id = original.getFirst().option().id();
        assertNotEquals("", id);
        for (var terms : List.of(full, empty, depleted,
                new Terms(FIRST, 8, 1, reserve, "medic", true),
                new Terms(RECRUIT, 8, 1, reserve, "knight", true))) {
            var updated = Reinforcements.routes(terms, map, campaign, null, null, at -> at);
            assertNull(Reinforcements.select(updated, id));
            if (terms == depleted) {
                assertTrue(updated.getFirst().option().key().endsWith("_reserve"));
                assertNotNull(updated.getFirst().landing());
            } else if (terms == empty || terms == full) {
                assertEquals(0, updated.getFirst().option().available());
                assertNull(updated.getFirst().landing());
            }
        }
        assertEquals(reserve, campaign.reserve(), "Browsing offers cannot charge a life");
        assertTrue(campaign.admitReinforcement());
        assertEquals(reserve-1, campaign.reserve());
    }

    @Test void groupOfferRequiresAFriendlySectorAndAnActualRoad() {
        var map = BattleMap.load("long");
        var c = Campaign.start("long", 1, 2, 4107);
        var terms = new Terms(RECRUIT, 8, 1, c.reserve(), "medic", true);
        var friend = new Group(FIRST, map.point("flag1"));
        assertEquals(1, Reinforcements.routes(terms, map, c, friend, null, at -> at).size());
        assertTrue(c.skipPreparation());
        c.tick(List.of(new Campaign.Player("a", 500, 101, true)), List.of());
        var road = new Road();
        var options = Reinforcements.routes(terms, map, c, friend, road, at -> at);
        var group = options.stream().filter(o -> o.option().key().endsWith("group")).findFirst().orElseThrow();
        assertEquals(friend.at(), group.landing());
        road.revision++;
        assertNull(Reinforcements.select(Reinforcements.routes(terms, map, c, friend, road, at -> at),
                group.option().id()));
        road.open = false;
        assertFalse(Reinforcements.routes(terms, map, c, friend, road, at -> at).stream()
                .anyMatch(o -> o.option().key().endsWith("group")));
        var infiltrator = new Group(FIRST, map.spawn(false));
        assertFalse(Reinforcements.routes(terms, map, c, infiltrator, null, at -> at).stream()
                .anyMatch(o -> o.option().key().endsWith("group")));
    }

    private static final class Road implements WagonRoute {
        long revision = 1;
        boolean open = true;
        public long revision() { return revision; }
        public List<Segment> fastest(Stop from, Stop to, long departure, Profile profile) {
            double length = Math.hypot(to.x() - from.x(), to.z() - from.z());
            return open ? List.of(new Segment(new Point(to.x(), 72, to.z()),
                    (int)Math.ceil(length / profile.speed()))) : List.of();
        }
        public double speed(Stop from, float heading, long tick, Profile profile) { return profile.speed(); }
    }
}
