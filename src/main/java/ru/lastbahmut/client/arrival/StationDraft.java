package ru.lastbahmut.client.arrival;

import ru.lastbahmut.arrival.ArrivalView;
import ru.lastbahmut.arrival.contract.Contract.*;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Unsigned desk edits and one outstanding request. No local roster, clock or signed state. */
final class StationDraft {
    enum Field { PROFILE, VARIANT, DIFFICULTY, PREPARATION, QUARTERMASTER, WEATHER, FIRE, COMMANDER, DEPUTY, TRAVEL }

    ArrivalView sheet;
    Rules draft;
    Request pending;
    String route;
    long signedAt = -1;
    long sent;
    String notice;
    private long noticeUntil;

    StationDraft(ArrivalView initial) {
        this(initial, 0);
    }

    StationDraft(ArrivalView initial, long now) {
        sheet = initial;
        draft = view().rules();
        feedback(sheet.noticeKey(), now);
    }

    View view() { return sheet.contract(); }
    boolean lead() { return !sheet.late() && sheet.self().equals(view().leader()); }
    Member self() { return view().member(sheet.self()).orElseThrow(); }
    int signed() { return (int)view().members().stream().filter(Member::signed).count(); }

    String readiness() {
        if (sheet.late()) return "reserve";
        if (!sheet.locked()) return "choose";
        Ready r = view().ready();
        if (!r.map()) return "map";
        if (!r.yard()) return "yard";
        if (!r.route()) return "road";
        return r.seats() ? "front" : "seats";
    }

    /** One next action, even while the world is being prepared or a different recruit signs. */
    String guide() {
        if (view().remaining() > 0) return "ready";
        if (self().kit().isEmpty()) return "kit";
        if (sheet.late()) return "late";
        return self().signed() ? "board" : "contract";
    }

    private void feedback(String key, long now) {
        notice = key;
        noticeUntil = now + 3200;
    }

    String feedback(long now) { return now < noticeUntil ? notice : ""; }

    boolean refresh(ArrivalView next, long now) {
        if (next.page() != sheet.page() || !next.self().equals(sheet.self())
                || next.contract().operation() != view().operation() || next.contract().departed()
                || next.contract().member(sheet.self()).isEmpty()) return false;
        if (next.contract().version() < view().version()) return true;
        boolean revised = view().plan() != next.contract().plan();
        if (revised || !next.self().equals(next.contract().leader())
                || !sheet.locked() && next.locked() || draft.fast() && !next.contract().canSkip()
                || draft.commander() != null && next.contract().member(draft.commander()).isEmpty()
                || draft.deputy() != null && next.contract().member(draft.deputy()).isEmpty()) {
            draft = next.contract().rules();
        }
        boolean wasSigned = self().signed();
        sheet = next;
        if (pending != null && pending.id().equals(next.requestId())) {
            if (pending.action() == Action.SIGN && self().signed() && Result.SIGNED.key().equals(sheet.noticeKey()))
                signedAt = now;
            pending = null;
            feedback(sheet.noticeKey(), now);
        } else if (revised) {
            // A response for the superseded sheet can no longer authorize this plan.
            pending = null;
            feedback(Result.STALE.key(), now);
        } else if (wasSigned && !self().signed()) {
            feedback(Result.REVOKED.key(), now);
        } else if (next.requestId() == null && !next.noticeKey().isBlank()) {
            feedback(next.noticeKey(), now);
        }
        if (!self().signed()) signedAt = -1;
        if (route != null && selected().isEmpty()) {
            route = null;
            feedback("lastbahmut.02.session.changed", now);
        }
        return true;
    }

    Optional<ArrivalView.Option> selected() {
        return sheet.options().stream().filter(o -> o.id().equals(route) && o.available() > 0).findFirst();
    }

    void chooseRoute() { chooseRoute(1); }

    void chooseRoute(int step) {
        if (pending != null) return;
        var ids = sheet.options().stream().filter(o -> o.available() > 0).map(ArrivalView.Option::id).toList();
        if (!ids.isEmpty()) {
            route = route == null ? (step < 0 ? ids.getLast() : ids.getFirst()) : next(ids, route, step);
            notice = "";
        }
    }

    boolean canSign() {
        return !self().kit().isEmpty() && (!sheet.late() || selected().isPresent());
    }

    boolean retry(long now) { return pending != null && now - sent >= 3500; }

    Request submit(Action action, long now) {
        if (pending != null) {
            if (!retry(now)) return null;
            sent = now;
            return pending;
        }
        if (action == Action.SIGN && !canSign()) return null;
        sent = now;
        String kit = switch (action) {
            case SIGN -> sheet.late() ? route : self().kit();
            case REVOKE -> self().kit();
            default -> "";
        };
        pending = new Request(UUID.randomUUID(), view().operation(), view().version(),
                action, kit, action == Action.CONFIGURE ? draft : null);
        return pending;
    }

    private static <T> T next(List<T> values, T current, int step) {
        return values.get(Math.floorMod(values.indexOf(current) + step, values.size()));
    }

    boolean editable(Field field) {
        return pending == null && lead() && switch (field) {
            case PROFILE -> !sheet.locked();
            case TRAVEL -> draft.profile().equals("long") && view().canSkip();
            case VARIANT -> draft.profile().equals("mill");
            case DEPUTY, COMMANDER -> view().members().size() > 1;
            default -> true;
        };
    }

    void cycle(Field field) { cycle(field, 1); }

    void cycle(Field field, int step) {
        if (!editable(field)) return;
        notice = "";
        Rules r = draft;
        String profile = field == Field.PROFILE ? next(Rules.PROFILES, r.profile(), step) : r.profile();
        UUID commander = r.commander(), deputy = r.deputy();
        if (field == Field.COMMANDER || field == Field.DEPUTY) {
            var choices = new ArrayList<UUID>();
            choices.add(null);
            UUID leader = commander == null ? view().leader() : commander;
            UUID excluded = field == Field.COMMANDER ? view().leader() : leader;
            for (var member : view().members()) if (!member.id().equals(excluded)) choices.add(member.id());
            if (field == Field.COMMANDER) {
                commander = next(choices, commander, step);
                if (deputy != null && deputy.equals(commander == null ? view().leader() : commander)) deputy = null;
            } else deputy = next(choices, deputy, step);
        }
        draft = new Rules(profile,
                !profile.equals("mill") ? "normal" : field == Field.VARIANT ? next(Rules.VARIANTS, r.variant(), step) : r.variant(),
                field == Field.DIFFICULTY ? Math.floorMod(r.difficulty() + step, 4) : r.difficulty(),
                field == Field.PREPARATION ? next(Rules.PREPARATION, r.preparation(), step) : r.preparation(),
                field == Field.QUARTERMASTER ? next(Rules.QUARTERMASTER, r.quartermaster(), step) : r.quartermaster(),
                field == Field.WEATHER ? next(Rules.WEATHER, r.weather(), step) : r.weather(),
                field == Field.FIRE ? next(Rules.FIRE, r.fire(), step) : r.fire(),
                commander, deputy, profile.equals("long") && (field == Field.TRAVEL ? !r.fast() : r.fast()));
    }
}
