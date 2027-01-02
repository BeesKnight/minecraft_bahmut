package ru.lastbahmut.campaign;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import ru.lastbahmut.maps.BattleMap;

/** One live signal per sender. The platform supplies an authenticated position and a visible target. */
public final class TeamSignals {
    public enum Kind {
        MARK, HELP, REPAIR, SUPPLY, CONTACT, GO, HOLD, BACK, DONE;
        public String key() { return label(this); }
    }

    public enum Channel {
        FIELD, RADIO;
        public String key() { return label(this); }
    }

    public enum Status {
        SENT, ACCEPTED, COMPLETED, CANCELLED;
        public String key() { return label(this); }
    }

    private static String label(Enum<?> value) {
        return "lastbahmut.04.signal." + value.name().toLowerCase(java.util.Locale.ROOT);
    }

    public record View(long id, long tick, long expires, int receivingGroup, Channel channel,
                       Kind kind, long targetId, BattleMap.Point point, String sender, String helper,
                       Status status, long replyTo, long nextSignalTick) {}

    /** A server-resolved address. Identities are scoped to a kind and a source registry. */
    public record Target(Kind kind, long id, BattleMap.Point point) {
        public Target {
            if (kind == null || point == null || id <= 0 ||
                    !List.of(Kind.REPAIR, Kind.SUPPLY, Kind.CONTACT, Kind.HELP).contains(kind))
                throw new IllegalArgumentException("Invalid signal target");
        }
    }

    public static long repairSite(long id) { return address(id, 2, -1); }
    public static long repairDamage(long id) { return address(id, 2, 0); }
    public static long supplyStore(int id) { return address(id, 3, 1); }
    public static long supplyTrip(long id) { return address(id, 3, 2); }
    public static long supplyGun(long id) { return address(id, 3, 3); }

    private static long address(long id, int scale, int offset) {
        if (id < 0 || id == 0 && offset != 1) throw new IllegalArgumentException("Invalid source ID");
        return Math.addExact(Math.multiplyExact(id, scale), offset);
    }

    public record Options(Map<Long,List<Status>> replies, List<Kind> kinds,
                          List<Channel> channels, long nextSignalTick, List<Target> targets) {
        public Options(Map<Long,List<Status>> replies, List<Kind> kinds,
                       List<Channel> channels, long nextSignalTick) {
            this(replies, kinds, channels, nextSignalTick, List.of());
        }

        public Options {
            replies = Map.copyOf(replies);
            kinds = List.copyOf(kinds);
            channels = List.copyOf(channels);
            targets = List.copyOf(targets);
        }
    }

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
                case DONE -> targetId >= 1 && targetId <= 3;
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
        if (kind == Kind.DONE) return 0;
        return issue(campaign, actor, kind, channel, point, targetId, Status.SENT);
    }

    /** A volunteer's report confirms the current duty without releasing the post or awarding goods. */
    public long report(Campaign campaign, Campaign.Player actor, Channel channel,
                       BattleMap.Point point, int objective, int task) {
        if (actor == null || task <= 0) return 0;
        var operation = campaign.operation(actor.id());
        if (operation == null || operation.duty() != task || operation.target().index() != objective) return 0;
        return issue(campaign, actor, Kind.DONE, channel, point, task, Status.COMPLETED);
    }

    private long issue(Campaign campaign, Campaign.Player actor, Kind kind, Channel channel,
                       BattleMap.Point point, long targetId, Status status) {
        if (actor == null || kind == null || channel == null || point == null
                || !canIssue(campaign, actor, kind) || !campaign.signalTarget(point)
                || Math.hypot(actor.x() - point.x(), actor.z() - point.z()) > 12) return 0;
        var signal = new Signal(sequence + 1, campaign.ticks(), campaign.operationWing(actor.id()),
                channel, kind, targetId, point, actor.id(), "", status);
        if (!signal.validTarget()) return 0;
        // A succession of departures must not exhaust the live team's signal slots.
        if (!signals.containsKey(actor.id()) && signals.size() >= MAX_SIGNALS) {
            var expiredSender = signals.values().stream().filter(s -> !s.open())
                    .map(Signal::sender).findFirst().orElse(null);
            if (expiredSender == null) return 0;
            signals.remove(expiredSender);
        }
        sequence++;
        signals.put(actor.id(), signal);
        cooldowns.put(actor.id(), campaign.ticks() + COOLDOWN);
        return signal.id;
    }

    /** Assignments have one helper. A reply is always tied to the original signal, never the latest one. */
    public boolean reply(Campaign campaign, Campaign.Player actor, long id, Status reply) {
        if (actor == null || reply == null) return false;
        var signal = signals.values().stream().filter(s -> s.id == id).findFirst().orElse(null);
        if (signal == null || !canReply(campaign, actor, signal, reply)) return false;
        signals.put(signal.sender, signal.reply(reply, reply == Status.ACCEPTED ? actor.id() : signal.helper));
        cooldowns.put(actor.id(), campaign.ticks() + COOLDOWN);
        return true;
    }

    private boolean canIssue(Campaign campaign, Campaign.Player actor, Kind kind) {
        if (!available(campaign, actor.id()) || !actor.active() && kind != Kind.HELP
                || !Double.isFinite(actor.x()) || !Double.isFinite(actor.z())) return false;
        var old = signals.get(actor.id());
        if (old != null) return old.status != Status.ACCEPTED;
        return signals.size() < MAX_SIGNALS || signals.values().stream().anyMatch(s -> !s.open());
    }

    private boolean canReply(Campaign campaign, Campaign.Player actor, Signal signal, Status reply) {
        if (!campaign.signalLive() || reply != Status.CANCELLED && !available(campaign, actor.id())
                || !signal.open() || signal.expires() <= campaign.ticks()
                || signal.wing != campaign.operationWing(actor.id())) return false;
        boolean sender = actor.id().equals(signal.sender);
        boolean helper = actor.id().equals(signal.helper);
        return switch (reply) {
            case SENT -> false;
            case ACCEPTED -> actor.active() && campaign.canAssist(actor.id()) && !sender && signal.status == Status.SENT
                    && signals.values().stream().noneMatch(s -> s.status == Status.ACCEPTED && s.helper.equals(actor.id()));
            case COMPLETED -> actor.active() && campaign.canAssist(actor.id()) && helper && signal.status == Status.ACCEPTED;
            case CANCELLED -> sender || helper;
        };
    }

    /** The platform also checks local targets and the radio link before offering a transmission. */
    public Options options(Campaign campaign, Campaign.Player actor) {
        if (actor == null || campaign.operationWing(actor.id()) == 0 || campaign.finished())
            return new Options(Map.of(), List.of(), List.of(), 0);
        var replies = new LinkedHashMap<Long,List<Status>>();
        for (Signal signal : signals.values()) {
            var allowed = new ArrayList<Status>();
            for (Status reply : Status.values())
                if (canReply(campaign, actor, signal, reply)) allowed.add(reply);
            if (!allowed.isEmpty()) replies.put(signal.id, List.copyOf(allowed));
        }
        var kinds = new ArrayList<Kind>();
        for (Kind kind : Kind.values())
            if (kind != Kind.DONE && canIssue(campaign, actor, kind)) kinds.add(kind);
        return new Options(Map.copyOf(replies), List.copyOf(kinds),
                kinds.isEmpty() ? List.of() : List.of(Channel.values()), nextSignalTick(actor.id()));
    }

    public List<View> view(Campaign campaign, String recipient) {
        int wing = campaign.operationWing(recipient);
        if (wing == 0 || campaign.finished()) return List.of();
        var result = new ArrayList<View>();
        for (Signal s : signals.values()) {
            if (s.wing != wing || s.expires() <= campaign.ticks()) continue;
            result.add(new View(s.id, s.sent, s.expires(), s.wing, s.channel, s.kind, s.targetId, s.point,
                    s.sender, s.helper, s.status, s.helper.isEmpty() ? 0 : s.id, nextSignalTick(recipient)));
        }
        return List.copyOf(result);
    }

    void update(Campaign campaign) {
        long now = campaign.ticks();
        cooldowns.entrySet().removeIf(entry -> entry.getValue() <= now || campaign.operationWing(entry.getKey()) == 0);
        signals.values().removeIf(s -> s.expires() <= now || campaign.finished());
        signals.replaceAll((sender, s) -> {
            boolean left = campaign.operationWing(sender) != s.wing
                    || !s.helper.isEmpty() && (campaign.operationWing(s.helper) != s.wing || !campaign.canAssist(s.helper));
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
                    || s.point.y() < -64 || s.point.y() >= 320
                    || !Campaign.validPlayer(s.sender) || !s.sender.equals(entry.getKey())
                    || s.helper == null || s.helper.equals(s.sender)
                    || !s.helper.isEmpty() && !Campaign.validPlayer(s.helper)
                    || s.status == Status.SENT && !s.helper.isEmpty()
                    || s.kind == Kind.DONE && (s.status != Status.COMPLETED || !s.helper.isEmpty())
                    || s.kind != Kind.DONE && (s.status == Status.ACCEPTED || s.status == Status.COMPLETED)
                            && s.helper.isEmpty()
                    || s.status == Status.ACCEPTED && !helpers.add(s.helper))
                throw new IllegalArgumentException("Повреждён полевой сигнал");
        }
    }
}
