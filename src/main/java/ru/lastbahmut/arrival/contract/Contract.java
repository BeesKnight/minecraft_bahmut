package ru.lastbahmut.arrival.contract;

import ru.lastbahmut.api.Board;
import ru.lastbahmut.core.Requests;

import java.util.*;

/**
 * One station register. Only the server thread mutates it. Persist the register together with the
 * world plan. The generation number identifies a set of terms, while a personal revision identifies
 * the particular copy the player is signing. A second person's signature changes neither.
 */
public final class Contract {
    public static final int CAPACITY = 12;
    public static final int COUNTDOWN = 200;

    public enum Action { KIT, SIGN, REVOKE, CONFIGURE, CANCEL, RECOVER }

    public enum Result {
        JOINED, UNCHANGED, FULL, DEPARTED, INVALID, CHANGED, STALE, TOO_FAR, NOT_MEMBER,
        LEADER_ONLY, NEED_KIT, KIT_SELECTED, SIGNED, REVOKED, CONFIGURED, CANCELLED,
        NO_COUNTDOWN, MAP_LOCKED, INTRO_REQUIRED, RESUMED;

        public String key() {
            return "lastbahmut.02.contract." + name().toLowerCase(Locale.ROOT);
        }

        public boolean changed() {
            return switch (this) {
                case JOINED, KIT_SELECTED, SIGNED, REVOKED, CONFIGURED, CANCELLED, RESUMED -> true;
                default -> false;
            };
        }
    }

    /** Commander defaults to the station leader. The two offices never confer station privileges. */
    public record Rules(String profile, String variant, int difficulty, String preparation,
                        String quartermaster, String weather, String fire, UUID commander,
                        UUID deputy, boolean fast) {
        public static final List<String> PROFILES = List.of("long", "normal", "blitz", "mill");
        public static final List<String> VARIANTS = List.of("normal", "close-entry", "break-bridge", "raid");
        public static final List<String> PREPARATION = List.of("dynamic", "classic");
        public static final List<String> QUARTERMASTER = List.of("manual", "auto");
        public static final List<String> WEATHER = List.of("dynamic", "clear", "snow", "blizzard");
        public static final List<String> FIRE = List.of("safe", "friendly");

        public static Rules defaults() {
            return new Rules("long", "normal", 1, "dynamic", "auto", "dynamic", "safe", null, null, false);
        }

        public boolean valid() {
            return profile != null && PROFILES.contains(profile)
                    && ("normal".equals(variant) || profile.equals("mill") && variant != null && VARIANTS.contains(variant))
                    && difficulty >= 0 && difficulty <= 3
                    && preparation != null && PREPARATION.contains(preparation)
                    && quartermaster != null && QUARTERMASTER.contains(quartermaster)
                    && weather != null && WEATHER.contains(weather)
                    && fire != null && FIRE.contains(fire)
                    && (commander == null || !commander.equals(deputy))
                    && (!fast || profile.equals("long"));
        }

        public Rules command(UUID commander, UUID deputy) {
            return new Rules(profile, variant, difficulty, preparation, quartermaster, weather,
                    fire, commander, deputy, fast);
        }
    }

    public record Request(UUID id, long operation, long version, Action action, String kit, Rules rules) {
        // Keep only small, unambiguous tuples in the replay journal, even on malformed traffic.
        private boolean valid() {
            if (id == null || id.equals(new UUID(0, 0)) || operation <= 0 || version < 0 || action == null
                    || (kit != null && !kit.isEmpty() && !Board.KITS.contains(kit)))
                return false;
            return switch (action) {
                case CONFIGURE -> (kit == null || kit.isEmpty()) && rules != null && rules.valid();
                case CANCEL, RECOVER -> (kit == null || kit.isEmpty()) && rules == null;
                case KIT -> rules == null && kit != null && !kit.isEmpty();
                case SIGN, REVOKE -> rules == null;
            };
        }
    }

    public record Receipt(Result result, boolean replay) {
        public boolean changed() { return !replay && result.changed(); }
    }

    public record Ready(boolean map, boolean yard, boolean route, boolean seats) {
        public static final Ready NONE = new Ready(false, false, false, false);
        public boolean all() { return map && yard && route && seats; }
    }

    public record Member(UUID id, String name, String kit, boolean signed) {}
    public record View(long operation, long version, long plan, Rules rules, UUID leader, List<Member> members,
                       Ready ready, int remaining, boolean canSkip, boolean departed) {
        public View { members = List.copyOf(members); }
        public Optional<Member> member(UUID id) {
            return members.stream().filter(m -> m.id.equals(id)).findFirst();
        }
    }

    public record Departure(long id, long plan, UUID leader, Rules rules, List<Member> members, boolean fullIntro) {
        public Departure { members = List.copyOf(members); }
    }

    private record Entry(String name, String kit, long version, long signedPlan) {
        boolean signed(long plan) { return signedPlan == plan && kit != null && Board.KITS.contains(kit); }
    }

    private final long operation;
    private final Map<UUID, Entry> roster = new LinkedHashMap<>();
    private final Set<UUID> viewed = new HashSet<>();
    // Bound the journal to the current enlistment. One player's retries cannot evict a
    // neighbour's receipt. Leaving and coming back invalidates even the old acknowledgement.
    private final Map<UUID, Requests> journals = new HashMap<>();
    private UUID leader;
    private Rules rules;
    private String fixedProfile;
    private long plan = 1;
    private long revision;
    private Ready ready = Ready.NONE;
    private int remaining;
    private Departure departure;
    private transient boolean checkedDeparture;
    private boolean reinforcement;
    private boolean confirmed;

    public Contract(long operation, Rules rules) {
        if (operation <= 0 || !rules.valid()) throw new IllegalArgumentException("operation / rules");
        this.operation = operation;
        this.rules = rules;
    }

    /** Explicit replay of a finished operation in the same world. No signatures or countdown survive. */
    public Contract next(long operation, Rules rules) {
        if (operation <= this.operation || fixedProfile != null && !fixedProfile.equals(rules.profile))
            throw new IllegalArgumentException("operation / world");
        Contract next = new Contract(operation, rules);
        next.plan = Math.incrementExact(plan);
        next.fixedProfile = fixedProfile;
        next.viewed.addAll(viewed);
        return next;
    }

    /** One additional enlistment. No right to change the operation or start another convoy. */
    public Contract reinforcement(long operation) {
        if (operation == this.operation || departure().isEmpty()) throw new IllegalStateException("departure");
        Contract extra = new Contract(operation, rules);
        extra.reinforcement = true;
        extra.fixedProfile = rules.profile;
        extra.plan = plan;
        extra.ready = ready;
        return extra;
    }

    public boolean seen(UUID actor) { return viewed.contains(actor); }

    /** Call only with those present at the confirmed handover of this departure. */
    public boolean markSeen(UUID actor) {
        return departure().isPresent() && departure.fullIntro && roster.containsKey(actor) && viewed.add(actor);
    }

    public Result join(UUID actor, String name) {
        if (actor == null || name == null || name.isBlank() || name.length() > 16) return Result.INVALID;
        if (departure != null) return Result.DEPARTED;
        Entry returning = roster.get(actor);
        if (returning != null) {
            if (!returning.name.equals(name))
                roster.put(actor, new Entry(name, returning.kit, ++revision, returning.signedPlan));
            return Result.UNCHANGED;
        }
        if (roster.size() >= (reinforcement ? 1 : CAPACITY)) return Result.FULL;
        if (leader == null && !reinforcement) leader = actor;
        recheckSeats();
        roster.put(actor, new Entry(name, "", ++revision, 0));
        if (!reinforcement && rules.fast && !seen(actor)) {
            changeTerms(new Rules(rules.profile, rules.variant, rules.difficulty, rules.preparation,
                    rules.quartermaster, rules.weather, rules.fire, rules.commander, rules.deputy, false));
        }
        return Result.JOINED;
    }

    /** Departure freezes the roster, including the seats of disconnected passengers. */
    public boolean leave(UUID actor) {
        if (departure != null || roster.remove(actor) == null) return false;
        journals.remove(actor);
        recheckSeats();
        if (reinforcement) return true;
        boolean replacingHost = actor.equals(leader);
        if (replacingHost)
            leader = roster.containsKey(rules.deputy) ? rules.deputy : roster.keySet().stream().findFirst().orElse(null);
        UUID commander = actor.equals(rules.commander) ? null : rules.commander;
        UUID deputy = actor.equals(rules.deputy) || Objects.equals(rules.deputy, commander == null ? leader : commander)
                ? null : rules.deputy;
        Rules revised = rules.command(commander, deputy);
        if (!revised.equals(rules)) changeTerms(revised);
        else if (replacingHost && leader != null) {
            // An automatic succession preserves signed terms, but a copy still showing the
            // former leader must be reviewed before signing or exercising the new authority.
            roster.replaceAll((id, entry) -> new Entry(entry.name, entry.kit, ++revision, entry.signedPlan));
            if (roster.get(leader).signed(plan)) lockProfile(plan);
        }
        return true;
    }

    public View view(UUID actor) {
        Entry entry = roster.get(actor);
        return new View(operation, entry == null ? 0 : entry.version, plan, rules, leader,
                members(), ready, remaining, canSkip(), departure != null);
    }

    private List<Member> members() {
        return roster.entrySet().stream().map(row -> {
            Entry entry = row.getValue();
            return new Member(row.getKey(), entry.name, entry.kit, entry.signed(plan));
        }).toList();
    }

    private boolean canSkip() {
        return !reinforcement && rules.profile.equals("long") && !roster.isEmpty() && viewed.containsAll(roster.keySet());
    }

    /** The actor is always obtained from the connection, never supplied by the request. */
    public Receipt apply(UUID actor, Request request, boolean reachable) {
        if (actor == null || request == null || !request.valid()) return new Receipt(Result.INVALID, false);
        Entry entry = roster.get(actor);
        if (entry == null)
            return new Receipt(request.operation == operation && request.version == 0 ? Result.NOT_MEMBER : Result.STALE, false);
        Requests requests = journals.computeIfAbsent(actor, ignored -> new Requests());
        boolean replay = requests.seen(actor, request.id);
        var receipt = requests.issue(actor, request.id, request.version, entry.version,
                request.toString(), () -> new Requests.Receipt(Requests.Status.REPLY,
                        dispatch(actor, entry, request, reachable).name()));
        return new Receipt(switch (receipt.status()) {
            case REPLY -> Result.valueOf(receipt.reply());
            case CHANGED -> Result.CHANGED;
            case STALE -> Result.STALE;
        }, replay);
    }

    private Result dispatch(UUID actor, Entry self, Request request, boolean reachable) {
        if (operation != request.operation) return Result.STALE;
        if (departure != null) return Result.DEPARTED;
        if (!reachable) return Result.TOO_FAR;
        return switch (request.action) {
            case KIT -> {
                if (self.kit.equals(request.kit)) yield Result.UNCHANGED;
                recheckSeats();
                roster.put(actor, new Entry(self.name, request.kit, ++revision, 0));
                yield Result.KIT_SELECTED;
            }
            case SIGN, REVOKE -> {
                if (self.kit.isEmpty()) yield Result.NEED_KIT;
                if (!self.kit.equals(request.kit)) yield Result.STALE;
                boolean sign = request.action == Action.SIGN;
                if (sign == self.signed(plan)) yield Result.UNCHANGED;
                stop();
                roster.put(actor, new Entry(self.name, self.kit, ++revision, sign ? plan : 0));
                yield sign ? Result.SIGNED : Result.REVOKED;
            }
            case CONFIGURE -> actor.equals(leader) ? configure(request.rules) : Result.LEADER_ONLY;
            case CANCEL -> {
                if (!actor.equals(leader)) yield Result.LEADER_ONLY;
                if (remaining == 0) yield Result.NO_COUNTDOWN;
                // The leader signs again to re-arm automatic departure. Nobody else needs to.
                stop();
                roster.put(actor, new Entry(self.name, self.kit, ++revision, 0));
                yield Result.CANCELLED;
            }
            case RECOVER -> Result.INVALID; // Only the active scene can be recovered.
        };
    }

    private boolean staffed(Rules selected) {
        UUID commander = selected.commander == null ? leader : selected.commander;
        return roster.containsKey(commander) && (selected.deputy == null
                || roster.containsKey(selected.deputy) && !selected.deputy.equals(commander));
    }

    private Result configure(Rules selected) {
        if (!staffed(selected)) return Result.INVALID;
        if (selected.equals(rules)) {
            if (confirmed || locked()) return Result.UNCHANGED;
            confirmed = true;
            touch(leader);
            return Result.CONFIGURED;
        }
        if (fixedProfile != null && !fixedProfile.equals(selected.profile)) return Result.MAP_LOCKED;
        if (selected.fast && !canSkip()) return Result.INTRO_REQUIRED;
        confirmed = true;
        changeTerms(selected);
        return Result.CONFIGURED;
    }

    private void changeTerms(Rules selected) {
        rules = selected;
        plan = Math.incrementExact(plan);
        ready = Ready.NONE;
        remaining = 0;
        roster.replaceAll((id, entry) -> new Entry(entry.name, entry.kit, ++revision, 0));
    }

    public boolean locked() { return fixedProfile != null; }

    /** Call at the point where a world is committed to this map, before writing the first chunk. */
    public boolean lockProfile(long generation) {
        if (generation != plan || reinforcement || departure != null) return false;
        fixedProfile = rules.profile;
        return true;
    }

    /** No stale generation may make the current plan ready, nor invalidate a newer check. */
    public boolean ready(long generation, Ready status) {
        if (generation != plan || reinforcement || departure != null) return false;
        ready = Objects.requireNonNull(status);
        if (!ready.all()) stop();
        return true;
    }

    private void touch(UUID actor) {
        roster.computeIfPresent(actor, (id, entry) -> new Entry(entry.name, entry.kit, ++revision, entry.signedPlan));
    }

    private void stop() {
        if (remaining != 0) {
            remaining = 0;
            touch(leader); // A cancelled bell must not authorize cancellation of the next one.
        }
    }

    private void recheckSeats() {
        if (reinforcement) return;
        stop();
        ready = new Ready(ready.map, ready.yard, ready.route, false);
    }

    private boolean unanimous() {
        if (operation <= 0 || plan <= 0 || !rules.valid() || rules.fast && !canSkip()
                || roster.isEmpty() || roster.size() > CAPACITY || !roster.containsKey(leader)
                || !staffed(rules)) return false;
        for (Entry entry : roster.values()) if (!entry.signed(plan)) return false;
        return true;
    }

    /** Tick only on a running, occupied server. Ring once on the transition from zero to COUNTDOWN. */
    public Optional<Departure> tick() {
        if (reinforcement || departure != null) return Optional.empty();
        // In particular, never turn a saved last tick into a departure on the strength
        // of a counter alone. Check the same agreement as at the bell.
        if (!ready.all() || !unanimous() || remaining < 0 || remaining > COUNTDOWN) {
            stop();
            return Optional.empty();
        }
        if (remaining == 0) {
            remaining = COUNTDOWN;
            touch(leader);
        } else if (--remaining == 0) {
            boolean full = rules.profile.equals("long") && !(rules.fast && canSkip());
            departure = new Departure(operation, plan, leader, rules, members(), full);
            checkedDeparture = true;
            fixedProfile = rules.profile;
            return Optional.of(departure);
        }
        return Optional.empty();
    }

    /** Reconcile a committed reservation after restart without running the departure event twice. */
    public Optional<Departure> departure() {
        if (departure != null && !checkedDeparture) {
            // Gson restores the immutable handover and the signed ledger independently.
            // Do not reserve or issue anything if the two disagree.
            if (reinforcement || remaining != 0 || !unanimous() || !rules.profile.equals(fixedProfile)
                    || departure.id != operation || departure.plan != plan || !leader.equals(departure.leader)
                    || !rules.equals(departure.rules) || !members().equals(departure.members)
                    || departure.fullIntro != (rules.profile.equals("long") && !rules.fast))
                throw new IllegalStateException("Departure does not match the signed station register");
            checkedDeparture = true;
        }
        return Optional.ofNullable(departure);
    }
}
