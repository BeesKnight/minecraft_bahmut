package ru.lastbahmut.platform;

import net.minecraft.server.level.ServerPlayer;
import ru.lastbahmut.api.Board;
import ru.lastbahmut.arrival.contract.Contract.*;
import ru.lastbahmut.arrival.station.StationPlan.Kind;

import java.util.Optional;
import java.util.UUID;

/**
 * Legacy command entry in station mode. MatchServer keeps its normal campaign, revision and
 * Requests checks around this bridge. A handled but unparsed command must never fall through to
 * Orders.issue. Login, explicit exit and replay use their own session transitions.
 */
public final class ArrivalContractCommands {
    private ArrivalContractCommands() {}

    public static boolean handles(String line) {
        if (line == null) return false;
        return switch (line.trim().split("\\s+", 2)[0]) {
            case "join", "leave", "create", "kit", "ready", "lead", "deputy",
                    "start", "replay", "cancel" -> true;
            default -> false;
        };
    }

    /** The supplied view must be the one for the requesting connection, never another member's. */
    public static Optional<Request> parse(String line, UUID id, View view, UUID actor) {
        if (line == null || line.length() > 160 || id == null || id.equals(new UUID(0, 0))
                || view == null || actor == null
                || view.departed() || line.chars().anyMatch(Character::isISOControl)) return Optional.empty();
        Member self = view.member(actor).orElse(null);
        if (self == null) return Optional.empty();
        String[] words = line.trim().split(" +");
        Action action;
        String kit = null;
        Rules selected = null;
        switch (words[0]) {
            case "kit" -> {
                if (words.length != 2 || !Board.KITS.contains(words[1])) return Optional.empty();
                action = Action.KIT;
                kit = words[1];
            }
            case "ready" -> {
                // A late recruit must explicitly choose a server-issued destination. A legacy
                // ready toggle carries no route and cannot be translated into that consent.
                if (view.leader() == null) return Optional.empty();
                if (words.length == 1) action = self.signed() ? Action.REVOKE : Action.SIGN;
                else if (words.length == 2 && words[1].equals("yes")) action = Action.SIGN;
                else if (words.length == 2 && words[1].equals("no")) action = Action.REVOKE;
                else return Optional.empty();
                kit = self.kit();
            }
            case "create" -> {
                if (words.length < 2 || words.length > 3) return Optional.empty();
                Rules old = view.rules();
                String profile = words[1];
                String variant = "normal";
                int difficulty = 1;
                if (words.length == 3) {
                    if (profile.equals("mill")) variant = words[2];
                    else if (words[2].matches("[0-3]")) difficulty = words[2].charAt(0) - '0';
                    else return Optional.empty();
                }
                selected = new Rules(profile, variant, difficulty, old.preparation(), old.quartermaster(),
                        old.weather(), old.fire(), old.commander(), old.deputy(), old.fast() && profile.equals("long"));
                if (!selected.valid()) return Optional.empty();
                action = Action.CONFIGURE;
            }
            case "lead", "deputy" -> {
                if (words.length != 2) return Optional.empty();
                // Resolve only exact, unambiguous callsigns. Persist the identity, never the text.
                var match = view.members().stream().filter(m -> m.name().equalsIgnoreCase(words[1])).toList();
                if (match.size() != 1) return Optional.empty();
                UUID target = match.getFirst().id();
                Rules old = view.rules();
                if (words[0].equals("lead")) {
                    // The desk represents "the station leader" by a null override. Using their
                    // name here must not invalidate everyone's signatures on identical terms.
                    UUID commander = target.equals(view.leader()) ? null : target;
                    selected = old.command(commander, target.equals(old.deputy()) ? null : old.deputy());
                } else selected = old.command(old.commander(), target);
                if (!selected.valid()) return Optional.empty();
                action = Action.CONFIGURE;
            }
            case "cancel" -> {
                if (words.length != 1) return Optional.empty();
                action = Action.CANCEL;
            }
            default -> { return Optional.empty(); }
        }
        return Optional.of(new Request(id, view.operation(), view.version(), action, kit, selected));
    }

    public static boolean reachable(ServerPlayer player, Request request) {
        if (request == null || request.action() == null || !player.isAlive() || player.isSpectator()
                || player.isSleeping() || player.isPassenger()) return false;
        return switch (request.action()) {
            case KIT -> request.kit() != null && ArrivalStation.near(player, Kind.KIT, request.kit());
            case SIGN, REVOKE -> ArrivalStation.near(player, Kind.CONTRACT, "");
            case CONFIGURE -> ArrivalStation.near(player, Kind.TABLE, "");
            case CANCEL -> ArrivalStation.near(player, Kind.TABLE, "")
                    || ArrivalStation.near(player, Kind.CONTRACT, "") || ArrivalStation.near(player, Kind.BOARD, "");
            case RECOVER -> false;
        };
    }
}
