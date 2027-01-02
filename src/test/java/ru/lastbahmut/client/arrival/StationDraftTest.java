package ru.lastbahmut.client.arrival;

import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;
import ru.lastbahmut.api.Board;
import ru.lastbahmut.arrival.ArrivalView;
import ru.lastbahmut.arrival.ArrivalView.Option;
import ru.lastbahmut.arrival.ArrivalView.Page;
import ru.lastbahmut.arrival.contract.Contract;
import ru.lastbahmut.arrival.contract.Contract.*;
import ru.lastbahmut.client.arrival.StationDraft.Field;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class StationDraftTest {
    private static final UUID FIRST = UUID.randomUUID(), SECOND = UUID.randomUUID();

    private static ArrivalView sheet(Contract register, Request ack, String key) {
        return new ArrivalView(Page.CONTRACT, register.view(FIRST), "", key, ack == null ? null : ack.id(),
                FIRST, register.locked(), false, List.of());
    }

    private static Contract register() {
        var c = new Contract(1, Rules.defaults());
        c.join(FIRST, "Alice");
        c.join(SECOND, "Bob");
        return c;
    }

    private static void equip(Contract c) {
        assertEquals(Result.KIT_SELECTED, c.apply(FIRST, new Request(UUID.randomUUID(), 1,
                c.view(FIRST).version(), Action.KIT, "medic", null), true).result());
    }

    @Test void noStampBeforeSignedReceiptAndNoDuplicateAnimation() {
        Contract c = register();
        var d = new StationDraft(sheet(c, null, ""));
        assertNull(d.submit(Action.SIGN, 0));
        equip(c);
        assertTrue(d.refresh(sheet(c, null, ""), 5));
        var request = d.submit(Action.SIGN, 10);
        assertEquals("medic", request.kit());
        assertNull(d.submit(Action.SIGN, 11));
        assertEquals(request, d.submit(Action.SIGN, 3510));
        assertEquals(-1, d.signedAt);
        var receipt = c.apply(FIRST, request, true);
        var signed = sheet(c, request, receipt.result().key());
        assertTrue(d.refresh(signed, 3550));
        assertEquals(3550, d.signedAt);
        assertTrue(d.refresh(signed, 3590));
        assertEquals(3550, d.signedAt);
        assertTrue(d.self().signed());
        var revoke = d.submit(Action.REVOKE, 3600);
        assertEquals(Result.REVOKED, c.apply(FIRST, revoke, true).result());
        d.refresh(sheet(c, revoke, Result.REVOKED.key()), 3650);
        d.refresh(signed, 3710);
        assertFalse(d.self().signed());
    }

    @Test void staleVersionAndRefusalsCannotSealAContract() {
        var c = register();
        equip(c);
        var d = new StationDraft(sheet(c, null, ""));
        var sign = d.submit(Action.SIGN, 0);
        var receipt = c.apply(FIRST, sign, false);
        assertEquals(Result.TOO_FAR, receipt.result());
        d.refresh(sheet(c, sign, receipt.result().key()), 50);
        assertFalse(d.self().signed());
        assertEquals(-1, d.signedAt);
        assertEquals(Result.TOO_FAR.key(), d.notice);
        assertNull(d.pending);
    }

    @Test void deskCyclesOnlyLegalTermsAndRespectsMapLocks() {
        var c = register();
        var d = new StationDraft(sheet(c, null, ""));
        assertFalse(d.editable(Field.TRAVEL));
        assertFalse(d.editable(Field.VARIANT));
        for (int i = 0; i < 12; i++) {
            for (var field : Field.values()) {
                d.cycle(field);
                var rules = d.draft;
                assertTrue(rules.valid());
                assertNotEquals(rules.commander() == null ? FIRST : rules.commander(), rules.deputy());
            }
        }
        d.cycle(Field.PROFILE);
        assertNotEquals(c.view(FIRST).rules(), d.draft);
        c.lockProfile(c.view(FIRST).plan());
        d.refresh(sheet(c, null, ""), 10);
        assertFalse(d.editable(Field.PROFILE));
        assertEquals(c.view(FIRST).rules(), d.draft);
    }

    @Test void changedReinforcementOfferRequiresNewConsentAndClockAloneDoesNot() {
        var c = register();
        equip(c);
        var d = new StationDraft(late(c, "post", 100, 1));
        assertFalse(d.canSign());
        d.chooseRoute();
        assertTrue(d.canSign());
        d.refresh(late(c, "post", 80, 1), 20);
        assertTrue(d.canSign());
        d.refresh(late(c, "alternate", 60, 1), 40);
        assertFalse(d.canSign());
        assertNull(d.submit(Action.SIGN, 50));
        d.chooseRoute();
        d.refresh(late(c, "alternate", 30, 0), 55);
        assertFalse(d.canSign());
        d.refresh(late(c, "open", 30, 1), 60);
        d.chooseRoute();
        assertEquals("open", d.submit(Action.SIGN, 70).kit());
    }

    @Test void theNoticeYieldsToTheNextStepAndTheBellUsesTheServerCountdown() {
        var c = register();
        var book = new StationDraft(sheet(c, null, ""));
        assertEquals("kit", book.guide());
        equip(c);
        c.lockProfile(c.view(FIRST).plan());
        book.refresh(sheet(c, null, ""), 100);
        assertEquals("contract", book.guide());
        assertEquals("map", book.readiness());
        var sign = book.submit(Action.SIGN, 120);
        var receipt = c.apply(FIRST, sign, true);
        book.refresh(sheet(c, sign, receipt.result().key()), 160);
        assertEquals("board", book.guide());
        assertEquals(1, book.signed());
        assertEquals(Result.SIGNED.key(), book.feedback(165));
        assertEquals("", book.feedback(4_000));
        c.leave(SECOND);
        c.ready(c.view(FIRST).plan(), new Ready(true, true, false, false));
        book.refresh(sheet(c, null, ""), 4_010);
        assertEquals("road", book.readiness());
        c.ready(c.view(FIRST).plan(), new Ready(true, true, true, true));
        c.tick();
        book.refresh(sheet(c, null, ""), 4_100);
        assertEquals("front", book.readiness());
        assertEquals("ready", book.guide());
        assertEquals(Contract.COUNTDOWN, book.view().remaining());
        c.join(SECOND, "Bob");
        book.refresh(sheet(c, null, ""), 4_110);
        assertEquals("board", book.guide());
        assertTrue(book.self().signed());
    }

    @Test void refreshedOrdersInvalidateAnOutstandingRequestAndOldAcknowledgements() {
        var c = register();
        equip(c);
        var book = new StationDraft(sheet(c, null, ""));
        var sign = book.submit(Action.SIGN, 5);
        assertEquals(Result.SIGNED, c.apply(FIRST, sign, true).result());
        var delayed = sheet(c, sign, Result.SIGNED.key());
        var newRules = Rules.defaults().command(SECOND, FIRST);
        var change = new Request(UUID.randomUUID(), 1, c.view(FIRST).version(), Action.CONFIGURE, "", newRules);
        assertEquals(Result.CONFIGURED, c.apply(FIRST, change, true).result());
        book.refresh(sheet(c, null, ""), 30);
        book.refresh(delayed, 50);
        assertFalse(book.self().signed());
        assertFalse(book.retry(6000));
        assertEquals(Result.STALE.key(), book.feedback(50));
        assertEquals(-1, book.signedAt);
    }

    @Test void backwardNavigationWrapsAndNeverGrantsAuthorityToAReinforcement() {
        var c = register();
        equip(c);
        var book = new StationDraft(sheet(c, null, ""));
        book.cycle(Field.PROFILE, -1);
        assertEquals("mill", book.draft.profile());
        book.cycle(Field.VARIANT, -1);
        assertEquals("raid", book.draft.variant());
        book.cycle(Field.PROFILE, 1);
        assertEquals(Rules.defaults(), book.draft);
        var late = new StationDraft(new ArrivalView(Page.CONTRACT, c.view(FIRST), "", "", null,
                FIRST, true, true, List.of(new Option("fort", "fort", 1, 0, false),
                new Option("unsafe", "unsafe", 0, 0, true), new Option("post", "post", 1, 0, false))));
        assertFalse(late.lead());
        assertFalse(late.editable(Field.DIFFICULTY));
        assertEquals("late", late.guide());
        late.chooseRoute(-1);
        assertEquals("post", late.route);
        late.chooseRoute(-1);
        assertEquals("fort", late.route);
        late.submit(Action.SIGN, 50);
        late.chooseRoute(-1);
        assertEquals("fort", late.route);
    }

    @Test void smallScreensKeepTheButtonsBelowOrBesideBothTutorialNotifications() {
        for (int w : List.of(320, 427, 640, 960)) for (int h : List.of(240, 300, 540))
            for (int toast : List.of(0, 32, 64)) {
                var sheet = DocumentLayout.fit(w, h, toast);
                assertTrue(sheet.x() >= 0 && sheet.y() >= 0);
                assertTrue(sheet.left(DocumentLayout.W) <= w && sheet.top(DocumentLayout.H) <= h);
                assertTrue(sheet.y() >= toast || sheet.left(DocumentLayout.W) <= w - 160);
                assertTrue(sheet.left(351) - sheet.left(193) >= 128);
                assertTrue(sheet.top(222) - sheet.top(201) >= 14);
            }
    }

    private static ArrivalView late(Contract c, String offer, int ticks, int free) {
        return new ArrivalView(Page.CONTRACT, c.view(FIRST), "", "", null, FIRST, true, true,
                List.of(new Option(offer, "lastbahmut.02.session.post", free, ticks, false)));
    }

    @Test void bothReadersCanResolveEveryRoleDecisionAndDeskValue() throws Exception {
        for (String file : List.of("en_us", "ru_ru")) {
            var dict = JsonParser.parseString(Files.readString(Path.of("src/locale/02", file + ".json"))).getAsJsonObject();
            for (var result : Result.values()) assertTrue(dict.has(result.key()), result.key());
            for (var kit : Board.KITS) for (String suffix : List.of("", ".job", ".items"))
                assertTrue(dict.has("lastbahmut.02.kit." + kit + suffix), kit);
            for (var field : Field.values())
                assertTrue(dict.has("lastbahmut.02.paper." + field.name().toLowerCase(Locale.ROOT)), field.name());
            for (var values : List.of(Rules.PROFILES, Rules.FIRE, Rules.WEATHER, Rules.PREPARATION, Rules.QUARTERMASTER))
                for (String id : values) assertTrue(dict.has("lastbahmut.02.paper.value." + id), id);
            for (String id : Rules.VARIANTS) assertTrue(dict.has("lastbahmut.02.paper.variant." + id), id);
            for (String step : List.of("kit", "contract", "board", "ready", "late", "late.wait"))
                assertTrue(dict.has("lastbahmut.02.station.guide." + step), step);
            assertTrue(dict.keySet().stream().allMatch(k -> k.startsWith("lastbahmut.02.")));
        }
    }
}
