package ru.lastbahmut.evacuation;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import ru.lastbahmut.logistics.CargoLedger;
import ru.lastbahmut.logistics.CargoLedger.Batch;
import ru.lastbahmut.logistics.CargoLedger.Kind;
import ru.lastbahmut.logistics.Transport;

/** The yard and hospital manifests live in the same inventory as both wagons. */
final class MillCargo {
    private static final String YARD = "yard";
    private static final String WARD = "ward";
    private static final String BOOKING = "evacuation";
    private static final String GUN = "gun";
    private final CargoLedger stock = new CargoLedger();
    private final Deque<String> queue = new ArrayDeque<>();
    private boolean gunBooked;

    MillCargo() {
        stock.addHolder(YARD, 100);
        stock.addHolder(WARD, 100);
        stock.addHolder("A", Transport.WAGON.slots());
        stock.addHolder("B", Transport.WAGON.slots());
        receive(Kind.MEDICINE, 4);
        receive(Kind.SHELLS, 6);
        receive(Kind.RATIONS, 10);
        receive(Kind.STONE, 7);
        stock.receive(GUN, Kind.GUN, 1, YARD);
    }

    private void receive(Kind kind, int count) {
        for (int i = 1; i <= count; i++) stock.receive(kind.name() + "-" + i, kind, kind.units, YARD);
    }

    /** Keep the order of the remaining categories stable if the commander changes priority. */
    void reserve(int count, Kind first, boolean gun) {
        var ids = new ArrayList<String>();
        var atYard = stock.contents(YARD);
        for (Batch b : atYard) if (b.kind() == first && ids.size() < count) ids.add(b.id());
        for (Batch b : atYard) {
            if (b.kind() != first && b.kind() != Kind.GUN && ids.size() < count) ids.add(b.id());
        }
        if (ids.size() != count) throw new IllegalStateException("Reservation exceeds remaining stock");
        if (gun) ids.add(GUN);
        if (!stock.book(YARD, ids, BOOKING)) throw new IllegalStateException("Reservation conflict");
        queue.clear();
        queue.addAll(ids.subList(0, count));
        gunBooked = gun;
    }

    Batch loadBox(String wagon) {
        String id = queue.getFirst();
        load(wagon, id);
        queue.removeFirst();
        return stock.get(id);
    }

    void loadGun() {
        if (!gunBooked) throw new IllegalStateException("Gun not booked");
        load("B", GUN);
        gunBooked = false;
    }

    private void load(String wagon, String id) {
        if (!stock.move("load-" + id, id, YARD, wagon, BOOKING)) throw new IllegalStateException("Invalid load");
    }

    void receiveAtWard(String wagon) {
        for (Batch batch : stock.contents(wagon)) {
            if (!stock.move("deliver-" + batch.id(), batch.id(), wagon, WARD, null))
                throw new IllegalStateException("Invalid unload");
        }
    }

    boolean gunDelivered() { return WARD.equals(stock.get(GUN).holder()); }

    List<Batch> contents(String holder) {
        return stock.contents(holder);
    }
}
