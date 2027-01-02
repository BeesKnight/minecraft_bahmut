package ru.lastbahmut.arrival;

import ru.lastbahmut.arrival.contract.Contract;
import ru.lastbahmut.arrival.contract.Contract.Action;
import ru.lastbahmut.arrival.contract.Contract.Departure;
import ru.lastbahmut.arrival.contract.Contract.Request;
import ru.lastbahmut.arrival.contract.Contract.Result;
import ru.lastbahmut.arrival.scene.Convoy;
import ru.lastbahmut.core.Requests;

import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Durable boundary between a station register, an owned campaign reserve and a convoy.
 * The economy and the departure must be committed in the same Match snapshot.
 */
public final class DepartureFlow {
    public interface Front {
        /** Generation can run in the background. Return the actual generation of the result. */
        Preparation prepare(Contract.View party);
        /** Only reached after the roster locks. Empty means that nothing was charged. */
        Optional<Convoy.Manifest> reserve(Departure departure);
    }

    public record Preparation(long operation, long plan, Contract.Ready ready) {}
    public enum Event { NONE, BELL, DEPARTURE, BLOCKED }

    private Contract station;
    private Convoy.Save progress;
    private transient Convoy convoy;
    private boolean reservationFailed;
    private long recoveryVersion = 1;
    private Requests recoveries = new Requests();

    public DepartureFlow(long operation, Contract.Rules rules) {
        station = new Contract(operation, rules);
    }

    public long recoveryVersion() { return recoveryVersion; }
    public Contract station() { return station; }
    public boolean left() { return station.departure().isPresent(); }
    public boolean landed() { return progress != null && convoy().done(); }

    public Convoy convoy() {
        if (progress != null && convoy == null) {
            convoy = Convoy.restore(progress);
            var departure = station.departure().orElseThrow();
            if (departure.id() != convoy.departure() || departure.fullIntro() != convoy.full() ||
                    !progress.passengers().equals(departure.members().stream().map(Contract.Member::id).toList()))
                throw new IllegalStateException("Roster does not match the saved convoy");
        }
        return convoy;
    }

    public Event tick(Front front) {
        if (progress != null || reservationFailed) return Event.NONE;
        var view = station.view(null);
        if (!left() && (!station.locked() || view.members().isEmpty())) return Event.NONE;
        // A retry can follow a restart. The signed roster survives, the port's quote does not.
        var result = front.prepare(view);
        boolean valid = result.operation == view.operation() && result.plan == view.plan();
        var readiness = valid ? result.ready : Contract.Ready.NONE;
        if (left()) {
            if (!readiness.all()) {
                reservationFailed = true;
                return Event.BLOCKED;
            }
        } else {
            station.ready(view.plan(), readiness);
            if (station.tick().isEmpty()) {
                return view.remaining() == 0 && station.view(null).remaining() == Contract.COUNTDOWN
                        ? Event.BELL : Event.NONE;
            }
        }
        Departure departure = station.departure().orElseThrow();
        var manifest = front.reserve(departure);
        if (manifest.isEmpty()) {
            reservationFailed = true;
            return Event.BLOCKED;
        }
        convoy = Convoy.start(departure.id(), departure.members().stream().map(Contract.Member::id).toList(),
                departure.fullIntro(), manifest.get());
        checkpoint();
        return Event.DEPARTURE;
    }

    /** Called after each accepted frame, including a wait or the final handover. */
    public void checkpoint() {
        progress = convoy().save();
        if (convoy.done()) convoy.viewed().forEach(station::markSeen);
    }

    private boolean blocked() { return reservationFailed || progress != null && convoy().blocked(); }

    /** If the host is absent, use the deputy, then the first connected passenger in boarding order. */
    private UUID responsible(Set<UUID> connected) {
        var view = station.view(null);
        if (connected.contains(view.leader())) return view.leader();
        var deputy = view.rules().deputy();
        if (deputy != null && connected.contains(deputy)) return deputy;
        return view.members().stream().map(Contract.Member::id).filter(connected::contains).findFirst().orElse(null);
    }

    public ArrivalFrame frame(UUID id, boolean seated, Set<UUID> connected) {
        Departure d = station.departure().orElseThrow();
        var trip = convoy();
        boolean passenger = d.members().stream().anyMatch(m -> m.id().equals(id));
        boolean active = passenger && !landed();
        return new ArrivalFrame(d.id(), trip == null ? 0 : trip.tick(), d.fullIntro(),
                active && (reservationFailed || trip != null && trip.waiting()),
                active && seated && trip != null && trip.moving(), active, recoveryVersion,
                active && blocked() && id.equals(responsible(connected)));
    }

    public Result recover(UUID actor, Request request, Set<UUID> connected) {
        if (actor == null || request == null || request.id() == null || request.action() != Action.RECOVER ||
                request.rules() != null || !Objects.equals(request.kit(), "")) return Result.INVALID;
        var receipt = recoveries.issue(actor, request.id(), request.version(), recoveryVersion, request.toString(), () -> {
            Result result;
            if (!left() || request.operation() != station.departure().orElseThrow().id() || !blocked())
                result = Result.STALE;
            else if (!actor.equals(responsible(connected))) result = Result.LEADER_ONLY;
            else {
                if (reservationFailed) reservationFailed = false;
                else {
                    convoy().retry();
                    checkpoint();
                }
                recoveryVersion++;
                result = Result.RESUMED;
            }
            return new Requests.Receipt(Requests.Status.REPLY, result.name());
        });
        return switch (receipt.status()) {
            case REPLY -> Result.valueOf(receipt.reply());
            case CHANGED -> Result.CHANGED;
            case STALE -> Result.STALE;
        };
    }

    public void next(long operation, Contract.Rules rules) {
        if (!landed()) throw new IllegalStateException("Cannot replace a convoy in motion");
        station = station.next(operation, rules.command(null, null));
        convoy = null;
        progress = null;
        reservationFailed = false;
        recoveryVersion = 1;
        recoveries = new Requests();
    }
}
