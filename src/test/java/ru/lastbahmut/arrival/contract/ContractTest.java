package ru.lastbahmut.arrival.contract;

import com.google.gson.Gson;
import org.junit.jupiter.api.Test;
import ru.lastbahmut.api.Board;
import ru.lastbahmut.arrival.contract.Contract.*;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static ru.lastbahmut.arrival.contract.Contract.Action.*;
import static ru.lastbahmut.arrival.contract.Contract.Result.*;

class ContractTest {
    private static final UUID HOST = new UUID(0, 1), GUEST = new UUID(0, 2), LATE = new UUID(0, 3);
    private static final Ready CLEAR = new Ready(true, true, true, true);
    private Contract book = new Contract(17, Rules.defaults());

    private Request request(UUID actor, Action action, String kit, Rules rules) {
        View view = book.view(actor);
        return new Request(UUID.randomUUID(), view.operation(), view.version(), action, kit, rules);
    }

    private Result use(UUID actor, Action action, String kit) {
        return book.apply(actor, request(actor, action, kit, null), true).result();
    }

    private Result select(UUID actor, Rules rules) {
        return book.apply(actor, request(actor, CONFIGURE, null, rules), true).result();
    }

    private void enlist(UUID actor, String kit) {
        assertEquals(JOINED, book.join(actor, "Soldier" + actor.getLeastSignificantBits()));
        assertEquals(KIT_SELECTED, use(actor, KIT, kit));
        assertEquals(SIGNED, use(actor, SIGN, kit));
    }

    private void reload() {
        var json = new Gson();
        View before = book.view(HOST);
        book = json.fromJson(json.toJson(book), Contract.class);
        assertEquals(before, book.view(HOST));
    }

    private void bell() {
        assertTrue(book.ready(book.view(HOST).plan(), CLEAR));
        assertTrue(book.tick().isEmpty());
        assertEquals(200, book.view(HOST).remaining());
    }

    private void waitTicks(int ticks) {
        for (int i = 0; i < ticks; i++) assertTrue(book.tick().isEmpty());
    }

    private Departure depart() {
        bell();
        waitTicks(199);
        return book.tick().orElseThrow();
    }

    @Test void simultaneousSignaturesRemainValidAndAnOfficerCannotTakeCommand() {
        book.join(HOST, "SameName");
        book.join(GUEST, "SameName");
        assertEquals(NEED_KIT, use(HOST, SIGN, ""));
        assertEquals(KIT_SELECTED, use(HOST, KIT, "medic"));
        Request pending = request(HOST, SIGN, "medic", null);
        assertEquals(KIT_SELECTED, use(GUEST, KIT, "officer"));
        assertEquals(SIGNED, use(GUEST, SIGN, "officer"));
        assertEquals(LEADER_ONLY, select(GUEST, Rules.defaults()));
        assertEquals(SIGNED, book.apply(HOST, pending, true).result());
        bell();
        assertEquals(LEADER_ONLY, use(GUEST, CANCEL, null));
        assertEquals(UNCHANGED, use(GUEST, KIT, "officer"));
        assertEquals(200, book.view(GUEST).remaining());
        assertEquals(KIT_SELECTED, use(GUEST, KIT, "engineer"));
        assertEquals(0, book.view(HOST).remaining());
        assertTrue(book.view(HOST).member(HOST).orElseThrow().signed());
        assertFalse(book.view(HOST).member(GUEST).orElseThrow().signed());
        waitTicks(210);
    }

    @Test void retryAndConflictingRequestAfterRestartCannotProduceSecondSeal() {
        book.join(HOST, "Lead");
        use(HOST, KIT, "knight");
        Request sign = request(HOST, SIGN, "knight", null);
        assertTrue(book.apply(HOST, sign, true).changed());
        reload();
        Receipt retry = book.apply(HOST, sign, false);
        assertEquals(SIGNED, retry.result());
        assertTrue(retry.replay());
        assertFalse(retry.changed());
        Request forgery = new Request(sign.id(), 17, book.view(HOST).version(), REVOKE, "knight", null);
        assertEquals(CHANGED, book.apply(HOST, forgery, true).result());
        assertEquals(REVOKED, use(HOST, REVOKE, "knight"));
        assertEquals(retry, book.apply(HOST, sign, true));
        assertFalse(book.view(HOST).member(HOST).orElseThrow().signed());
        assertEquals(STALE, book.apply(GUEST, sign, true).result());
    }

    @Test void staleCopyCannotSurviveChangingBackToSameKitOrRejoining() {
        book.join(HOST, "Lead");
        use(HOST, KIT, "knight");
        Request old = request(HOST, SIGN, "knight", null);
        use(HOST, KIT, "sniper");
        use(HOST, KIT, "knight");
        assertEquals(STALE, book.apply(HOST, old, true).result());
        assertEquals(STALE, use(HOST, SIGN, "sniper"));
        Request beforeExit = request(HOST, SIGN, "knight", null);
        book.leave(HOST);
        book.join(HOST, "Lead");
        use(HOST, KIT, "knight");
        assertEquals(STALE, book.apply(HOST, beforeExit, true).result());
        Request far = request(HOST, SIGN, "knight", null);
        assertEquals(TOO_FAR, book.apply(HOST, far, false).result());
        assertEquals(new Receipt(TOO_FAR, true), book.apply(HOST, far, true));
        assertEquals(INVALID, use(HOST, KIT, "lead"));
        assertEquals(INVALID, book.apply(HOST, new Request(null, 17, 0, SIGN, "knight", null), true).result());
        assertEquals(NOT_MEMBER, use(GUEST, SIGN, "knight"));
    }

    @Test void signedPlanDoesNotAcceptReadinessFromAnotherGeneration() {
        enlist(HOST, "viking");
        enlist(GUEST, "knight");
        bell();
        long first = book.view(HOST).plan();
        Rules mill = new Rules("mill", "raid", 1, "classic", "auto", "dynamic", "safe", HOST, GUEST, false);
        assertEquals(CONFIGURED, select(HOST, mill));
        assertFalse(book.lockProfile(first));
        assertFalse(book.ready(first, CLEAR));
        View view = book.view(HOST);
        assertEquals(0, view.remaining());
        assertEquals(first + 1, view.plan());
        assertFalse(view.ready().all());
        assertTrue(view.members().stream().noneMatch(Member::signed));
        assertTrue(book.lockProfile(view.plan()));
        assertTrue(book.lockProfile(view.plan()));
        reload();
        assertTrue(book.locked());
        assertEquals(MAP_LOCKED, select(HOST, Rules.defaults()));
        assertThrows(IllegalArgumentException.class, () -> book.next(18, Rules.defaults()));
        assertEquals(SIGNED, use(HOST, SIGN, "viking"));
        assertEquals(SIGNED, use(GUEST, SIGN, "knight"));
        waitTicks(220);
        assertFalse(depart().fullIntro());
    }

    @Test void oneTickBeforeLockTheLeaderCanCancelWithoutInstantRearming() {
        enlist(HOST, "scout");
        enlist(GUEST, "sapper");
        bell();
        waitTicks(199);
        reload();
        assertEquals(1, book.view(HOST).remaining());
        assertEquals(CANCELLED, use(HOST, CANCEL, null));
        waitTicks(300);
        assertEquals(0, book.view(HOST).remaining());
        assertTrue(book.view(HOST).member(GUEST).orElseThrow().signed());
        assertEquals(SIGNED, use(HOST, SIGN, "scout"));
        assertTrue(depart().fullIntro());
        reload();
        assertFalse(book.leave(HOST));
        assertEquals(DEPARTED, book.join(LATE, "Late"));
        assertEquals(DEPARTED, use(HOST, REVOKE, "scout"));
        assertEquals(17, book.departure().orElseThrow().id());
        waitTicks(500);
    }

    @Test void noDepartureWithEmptyRosterOrUnsafeSlotAndNoStaleCancellation() {
        book.ready(1, CLEAR);
        waitTicks(230);
        enlist(HOST, "archer");
        for (Ready missing : List.of(new Ready(false, true, true, true), new Ready(true, false, true, true),
                new Ready(true, true, false, true), new Ready(true, true, true, false))) {
            bell();
            Request previous = request(HOST, CANCEL, null, null);
            waitTicks(199);
            book.ready(1, missing);
            waitTicks(250);
            bell();
            assertEquals(STALE, book.apply(HOST, previous, true).result());
            book.ready(1, missing);
        }
        assertEquals(NO_COUNTDOWN, use(HOST, CANCEL, null));
        assertEquals(CONFIGURED, select(HOST, Rules.defaults()));
        assertEquals(UNCHANGED, select(HOST, Rules.defaults()));
        assertTrue(book.view(HOST).member(HOST).orElseThrow().signed());
    }

    @Test void theRemainingSignatoryCanDepartIfTheHostLeavesBeforeChoosingAMap() {
        book.join(HOST, "Host");
        enlist(GUEST, "engineer");
        assertFalse(book.locked());
        assertTrue(book.leave(HOST));
        assertEquals(GUEST, book.view(GUEST).leader());
        assertTrue(book.locked());
        assertEquals(List.of(GUEST), depart().members().stream().map(Member::id).toList());
    }

    @Test void leavingPromotesDeputyAndOldTermsCannotBeSigned() {
        enlist(HOST, "scout");
        enlist(GUEST, "medic");
        enlist(LATE, "officer");
        assertEquals(INVALID, select(HOST, Rules.defaults().command(null, HOST)));
        assertEquals(INVALID, select(HOST, Rules.defaults().command(null, UUID.randomUUID())));
        assertEquals(CONFIGURED, select(HOST, Rules.defaults().command(HOST, LATE)));
        for (Member m : book.view(HOST).members()) assertEquals(SIGNED, use(m.id(), SIGN, m.kit()));
        bell();
        assertTrue(book.leave(HOST));
        View v = book.view(LATE);
        assertEquals(LATE, v.leader());
        assertNull(v.rules().commander());
        assertNull(v.rules().deputy());
        assertTrue(v.members().stream().noneMatch(Member::signed));
        assertEquals(0, v.remaining());
        assertEquals(LEADER_ONLY, select(GUEST, Rules.defaults()));
    }

    @Test void everyGroupSizeHasDeterministicSeatingAndOneBellAcrossSave() {
        for (int count : List.of(1, 2, 6, 12)) {
            book = new Contract(100 + count, Rules.defaults());
            var seats = new ArrayList<UUID>();
            for (int i = 0; i < count; i++) {
                UUID id = new UUID(0, count - i);
                seats.add(id);
                enlist(id, Board.KITS.get(i % Board.KITS.size()));
            }
            if (count == 12) assertEquals(FULL, book.join(new UUID(0, 13), "Late"));
            bell();
            waitTicks(137);
            reload();
            waitTicks(62);
            var departure = book.tick().orElseThrow();
            assertEquals(seats.getFirst(), departure.leader());
            assertEquals(book.view(HOST).plan(), departure.plan());
            assertEquals(seats, departure.members().stream().map(Member::id).toList());
            reload();
            assertEquals(departure, book.departure().orElseThrow());
            waitTicks(250);
        }
    }

    @Test void winterSceneRequiresActualCompletionAndNewRecruitForcesFullIntro() {
        Rules fast = new Rules("long", "normal", 1, "dynamic", "auto", "dynamic", "safe", null, null, true);
        enlist(HOST, "medic");
        enlist(GUEST, "scout");
        assertEquals(INTRO_REQUIRED, select(HOST, fast));
        assertFalse(book.markSeen(HOST));
        assertTrue(depart().fullIntro());
        assertTrue(book.markSeen(HOST));
        assertFalse(book.markSeen(HOST));
        assertFalse(book.markSeen(LATE));
        reload();
        book = book.next(18, Rules.defaults());
        assertTrue(book.seen(HOST));
        assertFalse(book.seen(GUEST));
        enlist(HOST, "medic");
        assertEquals(CONFIGURED, select(HOST, fast));
        assertEquals(SIGNED, use(HOST, SIGN, "medic"));
        assertFalse(depart().fullIntro());
        book = book.next(19, fast);
        enlist(HOST, "medic");
        bell();
        waitTicks(199);
        enlist(GUEST, "scout");
        View updated = book.view(HOST);
        assertFalse(updated.rules().fast());
        assertFalse(updated.canSkip());
        assertEquals(0, updated.remaining());
        assertFalse(updated.member(HOST).orElseThrow().signed());
        assertEquals(SIGNED, use(HOST, SIGN, "medic"));
        assertTrue(depart().fullIntro());
    }

    @Test void reinforcementsCannotStartTheMatchOrIssueOrders() {
        enlist(HOST, "viking");
        depart();
        book = book.reinforcement(19);
        enlist(LATE, "knight");
        reload();
        assertNull(book.view(LATE).leader());
        assertEquals(FULL, book.join(HOST, "Host"));
        assertEquals(LEADER_ONLY, select(LATE, Rules.defaults()));
        assertEquals(LEADER_ONLY, use(LATE, CANCEL, null));
        waitTicks(500);
        assertTrue(book.departure().isEmpty());
    }

    @Test void deskTermsAreClosedSetsAndRevisionsInvalidateEveryCopy() {
        enlist(HOST, "engineer");
        enlist(GUEST, "officer");
        assertTrue(book.lockProfile(1));
        for (Rules bad : List.of(
                new Rules("long", "raid", 1, "dynamic", "auto", "snow", "safe", null, null, false),
                new Rules("long", "normal", 4, "dynamic", "auto", "snow", "safe", null, null, false),
                new Rules("long", "normal", 1, "unknown", "auto", "snow", "safe", null, null, false),
                new Rules("long", "normal", 1, "dynamic", "unknown", "snow", "safe", null, null, false),
                new Rules("long", "normal", 1, "dynamic", "auto", null, "safe", null, null, false),
                new Rules("long", "normal", 1, "dynamic", "auto", "snow", "unknown", null, null, false)))
            assertEquals(INVALID, select(HOST, bad));
        assertEquals(1, book.view(HOST).plan());
        for (Rules next : List.of(
                new Rules("long", "normal", 0, "dynamic", "auto", "dynamic", "safe", null, null, false),
                new Rules("long", "normal", 0, "classic", "auto", "dynamic", "safe", null, null, false),
                new Rules("long", "normal", 0, "classic", "manual", "dynamic", "safe", null, null, false),
                new Rules("long", "normal", 0, "classic", "manual", "blizzard", "safe", null, null, false),
                new Rules("long", "normal", 0, "classic", "manual", "blizzard", "friendly", null, null, false))) {
            bell();
            Request previous = request(GUEST, SIGN, "officer", null);
            assertEquals(CONFIGURED, select(HOST, next));
            assertEquals(STALE, book.apply(GUEST, previous, true).result());
            assertEquals(0, book.view(GUEST).remaining());
            assertTrue(book.view(GUEST).members().stream().noneMatch(Member::signed));
            assertEquals(SIGNED, use(GUEST, SIGN, "officer"));
            assertEquals(SIGNED, use(HOST, SIGN, "engineer"));
        }
        assertEquals(6, book.view(HOST).plan());
    }

    @Test void aRosterChangeStartsAnotherWholeCountdownAndAnOldOperationCannotSign() {
        enlist(HOST, "viking");
        bell();
        waitTicks(199);
        book.join(GUEST, "Guest");
        waitTicks(220);
        assertEquals(0, book.view(HOST).remaining());
        book.leave(GUEST);
        bell();
        waitTicks(199);
        assertEquals(REVOKED, use(HOST, REVOKE, "viking"));
        Request stale = request(HOST, SIGN, "viking", null);
        assertEquals(SIGNED, use(HOST, SIGN, "viking"));
        depart();
        book = book.next(18, Rules.defaults());
        book.join(HOST, "Host");
        assertEquals(KIT_SELECTED, use(HOST, KIT, "viking"));
        Request otherOperation = new Request(stale.id(), stale.operation(), book.view(HOST).version(),
                SIGN, "viking", null);
        assertEquals(STALE, book.apply(HOST, otherOperation, true).result());
        assertFalse(book.view(HOST).member(HOST).orElseThrow().signed());
    }

    @Test void onlyWinterRunsAFortressScene() {
        for (String profile : List.of("mill", "normal", "blitz")) {
            book = new Contract(1, new Rules(profile, "normal", 1, "dynamic", "manual",
                    "clear", "safe", null, null, false));
            enlist(HOST, "sapper");
            assertFalse(depart().fullIntro());
            assertFalse(book.markSeen(HOST));
        }
    }

    @Test void losingTheLeaderOnTheLastTickRequiresFreshSeatsAndUpdatedPapers() {
        enlist(HOST, "sniper");
        enlist(GUEST, "engineer");
        enlist(LATE, "medic");
        bell();
        waitTicks(199);
        Request oldCommand = request(GUEST, CONFIGURE, "", Rules.defaults().command(LATE, null));
        Request oldCopy = request(LATE, REVOKE, "medic", null);
        assertTrue(book.leave(HOST));
        reload();
        var view = book.view(GUEST);
        assertEquals(GUEST, view.leader());
        assertTrue(view.members().stream().allMatch(Member::signed));
        assertFalse(view.ready().seats());
        assertEquals(0, view.remaining());
        assertEquals(STALE, book.apply(GUEST, oldCommand, true).result());
        assertEquals(STALE, book.apply(LATE, oldCopy, true).result());
        waitTicks(250);
        assertEquals(0, book.view(GUEST).remaining());
        assertEquals(JOINED, book.join(HOST, "Returned"));
        assertEquals(GUEST, book.view(HOST).leader());
        assertEquals(LEADER_ONLY, select(HOST, Rules.defaults()));
        assertFalse(book.view(HOST).member(HOST).orElseThrow().signed());
        assertTrue(book.leave(HOST));
        Departure departure = depart();
        assertEquals(GUEST, departure.leader());
        assertEquals(List.of(GUEST, LATE), departure.members().stream().map(Member::id).toList());
    }

    @Test void aFormerLeadersReceiptCannotConfirmTheNewEnlistment() {
        book.join(HOST, "First");
        use(HOST, KIT, "medic");
        Request first = request(HOST, SIGN, "medic", null);
        assertEquals(SIGNED, book.apply(HOST, first, true).result());
        assertTrue(book.leave(HOST));
        reload();
        assertEquals(JOINED, book.join(HOST, "Again"));
        use(HOST, KIT, "medic");
        assertEquals(STALE, book.apply(HOST, first, true).result());
        assertFalse(book.view(HOST).member(HOST).orElseThrow().signed());
        assertEquals(SIGNED, use(HOST, SIGN, "medic"));
    }

    @Test void reconnectingBeforeTheGracePeriodClosesKeepsTheSignedSeatByUuid() {
        enlist(HOST, "medic");
        enlist(GUEST, "engineer");
        bell();
        waitTicks(51);
        reload();
        assertEquals(UNCHANGED, book.join(GUEST, "NewCallsign"));
        View view = book.view(GUEST);
        assertEquals(2, view.members().size());
        assertEquals(149, view.remaining());
        assertEquals(new Member(GUEST, "NewCallsign", "engineer", true), view.members().getLast());
        waitTicks(148);
        assertEquals(view.members(), book.tick().orElseThrow().members());
    }

    @Test void anotherPlayersTrafficCannotExpireARefusalOrASeal() {
        enlist(HOST, "engineer");
        book.join(GUEST, "Guest");
        use(GUEST, KIT, "sniper");
        Request far = request(GUEST, SIGN, "sniper", null);
        assertEquals(TOO_FAR, book.apply(GUEST, far, false).result());
        for (int i = 0; i < 260; i++) assertEquals(UNCHANGED, use(HOST, KIT, "engineer"));
        reload();
        assertEquals(new Receipt(TOO_FAR, true), book.apply(GUEST, far, true));
        assertFalse(book.view(GUEST).member(GUEST).orElseThrow().signed());
        Request signed = request(GUEST, SIGN, "sniper", null);
        assertTrue(book.apply(GUEST, signed, true).changed());
        for (int i = 0; i < 260; i++) assertEquals(UNCHANGED, use(HOST, KIT, "engineer"));
        reload();
        assertEquals(new Receipt(SIGNED, true), book.apply(GUEST, signed, true));
    }

    @Test void anOldSignatureInARestoredCountdownCannotAuthorizeDeparture() {
        enlist(HOST, "engineer");
        enlist(GUEST, "scout");
        bell();
        waitTicks(199);
        var json = new Gson();
        var saved = json.toJsonTree(book).getAsJsonObject();
        saved.getAsJsonObject("roster").getAsJsonObject(GUEST.toString()).addProperty("signedPlan", 0);
        book = json.fromJson(saved, Contract.class);
        assertTrue(book.tick().isEmpty());
        assertEquals(0, book.view(HOST).remaining());
        assertTrue(book.view(HOST).member(HOST).orElseThrow().signed());
        assertEquals(SIGNED, use(GUEST, SIGN, "scout"));
        assertTrue(depart().fullIntro());
    }

    @Test void loadingTwoDifferentCopiesOfTheFrozenRosterFailsBeforeIssuingAnything() {
        enlist(HOST, "engineer");
        depart();
        var json = new Gson();
        var saved = json.toJsonTree(book).getAsJsonObject();
        saved.getAsJsonObject("departure").getAsJsonArray("members").get(0)
                .getAsJsonObject().addProperty("kit", "officer");
        book = json.fromJson(saved, Contract.class);
        assertThrows(IllegalStateException.class, book::departure);
        assertThrows(IllegalStateException.class, () -> book.reinforcement(42));
        assertThrows(IllegalStateException.class, () -> book.markSeen(HOST));
    }
}
