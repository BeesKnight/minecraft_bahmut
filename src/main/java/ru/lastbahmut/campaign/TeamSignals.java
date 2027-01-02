package ru.lastbahmut.campaign;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import ru.lastbahmut.maps.BattleMap;

/** One live signal per sender. The platform supplies an authenticated position and a visible target. */
public final class TeamSignals {
    public enum Kind { MARK, HELP, REPAIR, SUPPLY, CONTACT, GO, HOLD, BACK }
    public enum Channel { FIELD, RADIO }
    public enum Status { SENT, ACCEPTED, COMPLETED, CANCELLED }

    public record View(long id, long tick, long expires, int receivingGroup, Channel channel,
                       Kind kind, long targetId, BattleMap.Point point, String sender, String helper,
                       Status status, long replyTo, long nextSignalTick) {}

    private static final int COOLDOWN = 3 * Profile.SECOND;
    private static final int DURATION = 20 * Profile.SECOND;
    private static final int MAX_SIGNALS = 12;
    private final Map<String, Signal> signals = new LinkedHashMap<>();
    private final Map<String, Long> cooldowns = new LinkedHashMap<>();
    private long sequence;

    private record Signal(long id, long sent, int wing, Channel channel, Kind kind, long targetId,
                          BattleMap.Point point, String sender, String helper, Status status) {
        boolean open() { return status == Status.SENT || status == Status.ACCEPTED; }
        long expires() { return sent + DURATION; }

        Signal reply(Status next, String responder) {
            return new Signal(id, sent, wing, channel, kind, targetId, point, sender, responder, next);
        }

        boolean validTarget() {
            return switch (kind) {
                case REPAIR, SUPPLY, CONTACT -> targetId > 0;
                case HELP -> targetId >= 0;
                default -> targetId == 0;
            };
        }
    }

    private boolean available(Campaign campaign, String actor) {
        return campaign.signalLive() && campaign.operationWing(actor) != 0
                && campaign.ticks() >= nextSignalTick(actor);
    }

    public long nextSignalTick(String actor) { return cooldowns.getOrDefault(actor, 0L); }

    /** Returns the signal ID, or zero when rejected. A live assignment must be closed first. */
    public long send(Campaign campaign, Campaign.Player actor, Kind kind, Channel channel,
                     BattleMap.Point point, long targetId) {
        if (actor == null || kind == null || channel == null || point == null
                || !available(campaign, actor.id()) || !campaign.signalTarget(point)
                || !actor.active() && kind != Kind.HELP
                || Math.hypot(actor.x() - point.x(), actor.z() - point.z()) > 12
                || !Double.isFinite(actor.x()) || !Double.isFinite(actor.z())) return 0;
        var old = signals.get(actor.id());
        if (old != null && old.status == Status.ACCEPTED) return 0;
        if (old == null && signals.size() >= MAX_SIGNALS) return 0;
        var signal = new Signal(sequence + 1, campaign.ticks(), campaign.operationWing(actor.id()),
                channel, kind, targetId, point, actor.id(), "", Status.SENT);
        if (!signal.validTarget()) return 0;
        sequence++;
        signals.put(actor.id(), signal);
        cooldowns.put(actor.id(), campaign.ticks() + COOLDOWN);
        return signal.id;
    }

    /** Assignments have one helper. A reply is always tied to the original signal, never the latest one. */
    public boolean reply(Campaign campaign, Campaign.Player actor, long id, Status reply) {
        if (actor == null || reply == null || !available(campaign, actor.id())) return false;
        var signal = signals.values().stream().filter(s -> s.id == id).findFirst().orElse(null);
        if (signal == null || !signal.open() || signal.expires() <= campaign.ticks()
                || signal.wing != campaign.operationWing(actor.id())) return false;
        boolean sender = actor.id().equals(signal.sender);
        boolean helper = actor.id().equals(signal.helper);
        boolean allowed = switch (reply) {
            case SENT -> false;
            case ACCEPTED -> actor.active() && !sender && signal.status == Status.SENT
                    && signals.values().stream().noneMatch(s -> s.status == Status.ACCEPTED && s.helper.equals(actor.id()));
            case COMPLETED -> actor.active() && helper && signal.status == Status.ACCEPTED;
            case CANCELLED -> sender || helper;
        };
        if (!allowed) return false;
        signals.put(signal.sender, signal.reply(reply, reply == Status.ACCEPTED ? actor.id() : signal.helper));
        cooldowns.put(actor.id(), campaign.ticks() + COOLDOWN);
        return true;
    }

    public List<View> view(Campaign campaign, String recipient) {
        int wing = campaign.operationWing(recipient);
        if (wing == 0 || campaign.finished()) return List.of();
        var result = new ArrayList<View>();
        for (Signal s : signals.values()) {
            if (s.wing != wing || s.expires() <= campaign.ticks()) continue;
            result.add(new View(s.id, s.sent, s.expires(), s.wing, s.channel, s.kind, s.targetId, s.point,
                    s.sender, s.helper, s.status, s.status == Status.SENT ? 0 : s.id, nextSignalTick(recipient)));
        }
        return List.copyOf(result);
    }

    void update(Campaign campaign) {
        long now = campaign.ticks();
        cooldowns.entrySet().removeIf(entry -> entry.getValue() <= now || campaign.operationWing(entry.getKey()) == 0);
        signals.values().removeIf(s -> s.expires() <= now || campaign.finished());
        signals.replaceAll((sender, s) -> {
            boolean left = campaign.operationWing(sender) != s.wing
                    || !s.helper.isEmpty() && campaign.operationWing(s.helper) != s.wing;
            return left && s.open() ? s.reply(Status.CANCELLED, s.helper) : s;
        });
    }

    void validate(BattleMap map, long now) {
        if (sequence < 0 || sequence == Long.MAX_VALUE || signals.size() > MAX_SIGNALS
                || cooldowns.size() > MAX_SIGNALS || cooldowns.entrySet().stream().anyMatch(e ->
                !Campaign.validPlayer(e.getKey()) || e.getValue() <= now || e.getValue() > now + COOLDOWN))
            throw new IllegalArgumentException("Повреждены сроки передачи");
        var ids = new java.util.HashSet<Long>();
        var helpers = new java.util.HashSet<String>();
        for (var entry : signals.entrySet()) {
            var s = entry.getValue();
            if (s == null || s.id <= 0 || s.id > sequence || !ids.add(s.id)
                    || s.sent < 0 || s.sent > now || s.expires() <= now || s.wing < 1 || s.wing > 2
                    || s.channel == null || s.kind == null || s.status == null || !s.validTarget()
                    || s.point == null || s.point.x() < 0 || s.point.x() >= map.width()
                    || s.point.z() < 0 || s.point.z() >= map.length()
                    || !Campaign.validPlayer(s.sender) || !s.sender.equals(entry.getKey())
                    || s.helper == null || s.helper.equals(s.sender)
                    || !s.helper.isEmpty() && !Campaign.validPlayer(s.helper)
                    || s.status == Status.SENT && !s.helper.isEmpty()
                    || (s.status == Status.ACCEPTED || s.status == Status.COMPLETED) && s.helper.isEmpty()
                    || s.status == Status.ACCEPTED && !helpers.add(s.helper))
                throw new IllegalArgumentException("Повреждён полевой сигнал");
        }
    }
}
