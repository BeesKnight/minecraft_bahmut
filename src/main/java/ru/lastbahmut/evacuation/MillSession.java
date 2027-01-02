package ru.lastbahmut.evacuation;

import com.google.gson.Gson;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import ru.lastbahmut.logistics.CargoLedger;
import ru.lastbahmut.logistics.CargoLedger.Kind;
import ru.lastbahmut.logistics.Transport;
import ru.lastbahmut.medical.MedicalStation;

/**
 * Deterministic two-crew evacuation exercise. World positions are projections of this timeline.
 * The server calls all methods on the simulation thread. A frame ends after medical deadlines.
 */
public final class MillSession {
    public static final int PATIENT_DEADLINE = 180 * 20;
    public static final int EXIT_DEADLINE = 90 * 20;
    private static final int CLOSURE_TICK = 40 * 20;
    private static final int STRETCHER = 6 * 20;
    private static final int CRATE = 2 * 20;
    private static final int FOLD_GUN = 24 * 20;
    private static final int LOAD_GUN = 8 * 20;
    private static final int PEOPLE_PER_CART = 3;
    private static final int STARTING_BOXES = 27;
    private static final int MAX_TICKS = 6 * 60 * 20;
    private static final int MAX_ORDERS = 4096;
    private static final Gson JSON = new Gson();

    public record View(long tick, String scenario, boolean mobs, boolean entryClosed, boolean bridgeBroken,
                       boolean finished, boolean paused, boolean cover, boolean radio, int saved, int died,
                       int boxesDelivered, int boxesLeft, boolean gunDelivered, int lastArrivalTick,
                       int boxLimit, List<Wagon> wagons, int estimatedLastTick, String advice) {}

    /** etaTick is the estimated arrival at the ward, before the stretcher crew unloads. */
    public record Wagon(String id, String state, double x, double z, int patients, int boxes, boolean gun,
                        int departureTick, int arrivalTick, int etaTick, boolean detour) {}

    public record Plan(long revision, int boxesA, int boxesB, String priority, int estimatedLastTick) {}
    public record Outcome(long tick, List<String> admitted, List<String> fatalities,
                          List<CargoLedger.Batch> delivered, List<CargoLedger.Batch> left) {
        public Outcome {
            admitted = List.copyOf(admitted);
            fatalities = List.copyOf(fatalities);
            delivered = List.copyOf(delivered);
            left = List.copyOf(left);
        }
        public int gunsDelivered() {
            return delivered.stream().filter(b -> b.kind() == Kind.GUN).mapToInt(CargoLedger.Batch::amount).sum();
        }
        public boolean gunDelivered() { return gunsDelivered() > 0; }
    }
    public record Handling(String patient, boolean unloading, double progress) {}
    enum Stage { LOAD, DEPART, ROUTE, ROAD, ARRIVE, ADMIT, LOSS, ORDER, FINISH }
    record Transit(int tick, Stage stage, String wagon, String detail) {}

    private enum Action { CLOSE, BREAK, REPAIR, LEAVE, SEND_A, SEND_B, CANCEL, RESUME, LIMIT, PRIORITY, COVER, RADIO, OPEN }
    private record Order(int at, Action action, int value) {}
    private record Snapshot(int schema, String scenario, boolean mobs, int ticks, List<Order> orders,
                            Kind priority, List<MedicalStation.Patient> patients, View result) {}

    private final String scenario;
    private final boolean mobs;
    private final MedicalStation hospital = new MedicalStation(6, 6, 0);
    private final MillCargo cargo = new MillCargo();
    private final List<Order> orders = new ArrayList<>();
    private final List<Transit> transfers = new ArrayList<>();
    private final Cart a = new Cart("A", 14);
    private final Cart b = new Cart("B", 6);
    private final List<Cart> carts = List.of(a, b);

    private Kind priority = Kind.MEDICINE;
    private int clock;
    private boolean radio = true;
    private boolean cover = true;
    private boolean paused;
    private boolean entryClosed;
    private boolean bridgeBroken;
    private boolean finished;
    private int saved;
    private int died;
    private int delivered;
    private int lastArrival = -1;

    private MillSession(String scenario, boolean mobs) {
        this.scenario = Objects.requireNonNull(scenario);
        this.mobs = mobs;
        if (!List.of("normal", "close-entry", "break-bridge").contains(scenario))
            throw new IllegalArgumentException("Unknown mill scenario " + scenario);
        for (Cart cart : carts) {
            for (int i = 0; i < PEOPLE_PER_CART; i++)
                hospital.admitToRoster(cart.id + i, PATIENT_DEADLINE);
        }
        reserve();
    }

    public static MillSession create(String scenario, boolean mobs) { return new MillSession(scenario, mobs); }

    /** IDs are A, B, yard and ward. The returned list is immutable. */
    public List<CargoLedger.Batch> contents(String holder) { return cargo.contents(holder); }
    public List<MedicalStation.Patient> patients() { return hospital.roster(); }

    /** Derive the closing manifest from the patient and cargo ledgers, including stranded wagons. */
    public Outcome outcome() {
        if (!finished) return null;
        var admitted = new ArrayList<String>();
        var fatalities = new ArrayList<String>();
        for (var patient : hospital.roster()) {
            if (patient.admittedAt() >= 0) admitted.add(patient.id());
            else fatalities.add(patient.id());
        }
        var left = new ArrayList<>(cargo.contents("yard"));
        for (var cart : carts) left.addAll(cargo.contents(cart.id));
        return new Outcome(clock, admitted, fatalities, cargo.contents("ward"), left);
    }

    // Recorded after the actual operation. Replay recreates this sequence without consulting wall time.
    int transferCount() { return transfers.size(); }
    int time() { return clock; }
    Transit transfer(int index) { return transfers.get(index); }

    private void record(Stage stage, String wagon, String detail) {
        transfers.add(new Transit(clock, stage, wagon, detail));
    }

    /** A stretcher team has one active patient and a separate loading clock per wagon. */
    public Handling handling(String wagon) {
        Cart cart = "A".equals(wagon) ? a : "B".equals(wagon) ? b : null;
        if (cart == null || cart.done) return null;
        if (cart.atYard() && !paused && cart.boarded < PEOPLE_PER_CART)
            return new Handling(cart.id + cart.boarded, false, (double) cart.work / STRETCHER);
        if (cart.arrived >= 0 && !cart.riders.isEmpty())
            return new Handling(cart.riders.getFirst(), true, (double) cart.work / STRETCHER);
        return null;
    }

    private boolean needsDetour() { return bridgeBroken || entryClosed; }
    private boolean atYard() { return a.atYard() || b.atYard(); }

    private void reserve() {
        int outstanding = a.target - a.loaded + b.target - b.loaded;
        cargo.reserve(paused ? 0 : outstanding, priority, !paused && b.atYard() && !b.gun);
    }

    /** A cancellation halts loading only. Campaign time, travel and treatment continue. */
    public boolean cancel() { return order(Action.CANCEL, 0); }
    public boolean resume() { return order(Action.RESUME, 0); }
    public boolean urgentExit() { return order(Action.LEAVE, 0); }
    public boolean closeEntry() { return order(Action.CLOSE, 0); }
    public boolean reopenEntry() { return order(Action.OPEN, 0); }
    public boolean breakBridge() { return order(Action.BREAK, 0); }
    public boolean repairBridge() { return order(Action.REPAIR, 0); }
    public boolean setCover(boolean cover) { return order(Action.COVER, cover ? 1 : 0); }
    public boolean setRadio(boolean radio) { return order(Action.RADIO, radio ? 1 : 0); }
    public boolean setBoxLimit(int total) { return order(Action.LIMIT, total); }
    public boolean depart(String id) {
        if ("A".equals(id)) return order(Action.SEND_A, 0);
        if ("B".equals(id)) return order(Action.SEND_B, 0);
        return false;
    }

    public boolean setPriority(String kind) {
        Kind chosen = parsePriority(kind);
        return chosen != null && order(Action.PRIORITY, chosen.ordinal());
    }

    private static Kind parsePriority(String name) {
        if (name == null) return null;
        return switch (name.toUpperCase(Locale.ROOT)) {
            case "MEDICINE", "SHELLS", "RATIONS", "STONE" -> Kind.valueOf(name.toUpperCase(Locale.ROOT));
            default -> null;
        };
    }

    /** A proposal never changes bookings. A null result means the requested load no longer fits. */
    public Plan propose(int boxes, String first) {
        Kind next = parsePriority(first);
        if (next == null || finished || !radio || !atYard() || boxes < a.loaded + b.loaded) return null;
        int maxA = a.atYard() ? 14 : a.loaded;
        int maxB = b.atYard() && !b.loadingGun() ? 6 : b.loaded;
        if (boxes > maxA + maxB) return null;
        int targetB = Math.min(maxB, boxes - a.loaded);
        int targetA = boxes - targetB;
        long revision = ((long) clock << 32) + orders.size();
        return new Plan(revision, targetA, targetB, next.name(), estimatedEnd(targetA, targetB));
    }

    public boolean commit(Plan plan) {
        if (plan == null || orders.size() > MAX_ORDERS - 2
                || !plan.equals(propose(plan.boxesA + plan.boxesB, plan.priority))) return false;
        int total = plan.boxesA + plan.boxesB;
        if (total != a.target + b.target && !setBoxLimit(total)) return false;
        if (!priority.name().equals(plan.priority)) return setPriority(plan.priority);
        return true;
    }

    private boolean order(Action action, int value) {
        if (finished || orders.size() >= MAX_ORDERS) return false;
        if (!radio && action != Action.RADIO && action != Action.BREAK && action != Action.REPAIR
                && action != Action.CLOSE && action != Action.OPEN) return false;
        if (action != Action.PRIORITY && action != Action.LIMIT) {
            boolean toggle = action == Action.RADIO || action == Action.COVER;
            if (value != 0 && (!toggle || value != 1)) return false;
        }
        switch (action) {
            case CLOSE -> {
                if (entryClosed) return false;
                entryClosed = true;
                record(Stage.ROAD, "", "Въезд закрыт");
                emergencyCheck();
            }
            case OPEN -> {
                if (!entryClosed) return false;
                entryClosed = false;
                record(Stage.ROAD, "", "Въезд открыт");
            }
            case BREAK -> {
                if (bridgeBroken) return false;
                collapseBridge();
                emergencyCheck();
            }
            case REPAIR -> {
                if (!bridgeBroken) return false;
                bridgeBroken = false;
                for (Cart cart : carts) if (cart.road != null) cart.road.repairBridge();
                record(Stage.ROAD, "", "Мост восстановлен");
            }
            case LEAVE -> {
                if (!atYard()) return false;
                record(Stage.ORDER, "", "Срочный выход колонны");
                for (Cart cart : carts) if (cart.atYard()) cart.leave();
            }
            case SEND_A, SEND_B -> {
                Cart selected = action == Action.SEND_A ? a : b;
                if (!selected.atYard()) return false;
                record(Stage.ORDER, selected.id, "Приказ на немедленный выход");
                selected.leave();
            }
            case CANCEL, RESUME -> {
                if (!atYard() || paused == (action == Action.CANCEL)) return false;
                paused = !paused;
                for (Cart cart : carts) if (cart.atYard()) cart.work = 0;
                reserve();
                record(Stage.ORDER, "", paused ? "Погрузка остановлена" : "Погрузка возобновлена");
            }
            case LIMIT -> {
                Plan plan = propose(value, priority.name());
                if (plan == null || value == a.target + b.target) return false;
                if (plan.boxesA != a.target && a.boarded == PEOPLE_PER_CART && a.loaded == plan.boxesA) a.work = 0;
                if (plan.boxesB != b.target && b.boarded == PEOPLE_PER_CART && b.loaded == plan.boxesB) b.work = 0;
                a.target = plan.boxesA;
                b.target = plan.boxesB;
                reserve();
            }
            case PRIORITY -> {
                Kind[] kinds = Kind.values();
                if (value < 0 || value >= kinds.length || parsePriority(kinds[value].name()) == null
                        || !atYard() || priority == kinds[value]) return false;
                priority = kinds[value];
                reserve();
            }
            case COVER -> {
                if (!atYard() || clock >= EXIT_DEADLINE || cover == (value == 1)) return false;
                cover = value == 1;
            }
            case RADIO -> {
                if (radio == (value == 1)) return false;
                radio = value == 1;
            }
        }
        orders.add(new Order(clock, action, value));
        return true;
    }

    private void collapseBridge() {
        bridgeBroken = true;
        record(Stage.ROAD, "", "Пролёт моста разрушен");
        for (Cart cart : carts) {
            if (cart.road == null || cart.road.detour() || cart.done) continue;
            cart.road.breakBridge();
            if (cart.road.stranded()) record(Stage.ROUTE, cart.id, "Остановка на пролёте");
            else if (cart.road.returning()) record(Stage.ROUTE, cart.id, "Разворот к развилке");
            else if (cart.road.detour()) record(Stage.ROUTE, cart.id, "Переход на объезд");
        }
    }

    /** Local crews retain the last confirmed safety rule even without radio contact. */
    private void emergencyCheck() {
        // Keep one crate interval in reserve for the last patient at the ward.
        int lastSafeStart = PATIENT_DEADLINE - MillRoad.DETOUR - PEOPLE_PER_CART * STRETCHER - CRATE;
        if (!needsDetour() || paused || clock < lastSafeStart) return;
        for (Cart cart : carts) {
            if (cart.atYard() && cart.finishEstimate(cart.target) > PATIENT_DEADLINE) cart.leave();
        }
    }

    public void tick() {
        if (finished) return;
        clock++;
        List<String> unloaded = new ArrayList<>(2);
        // Pre-existing trips move once. A departure at this tick only starts moving next tick.
        for (Cart cart : carts) if (!cart.atYard()) cart.drive(unloaded);

        // Entry control changes before new departures. The box completed at t=40 still counts.
        if (clock == CLOSURE_TICK) {
            if (scenario.equals("close-entry") && !entryClosed) {
                entryClosed = true;
                record(Stage.ROAD, "", "Въезд закрыт");
            }
            if (scenario.equals("break-bridge") && !bridgeBroken) collapseBridge();
        }
        for (Cart cart : carts) if (!paused && cart.atYard()) cart.load();
        emergencyCheck();
        if (clock >= EXIT_DEADLINE) {
            cover = false;
            if (!paused) for (Cart cart : carts) if (cart.atYard()) cart.leave();
        }
        hospital.tick(unloaded);
        for (String id : unloaded) {
            if (hospital.get(id).admittedAt() == clock) {
                saved++;
                lastArrival = clock;
                record(Stage.ADMIT, id.substring(0, 1), "На койке " + id + " • спасено " + saved + "/6");
            }
        }
        if (clock == PATIENT_DEADLINE) {
            died = 6 - saved;
            if (died > 0) record(Stage.LOSS, "", "Истёк срок помощи • погибло " + died);
            for (Cart cart : carts) {
                cart.riders.clear();
                if (cart.atYard()) cart.abandon();
                if (cart.road != null && cart.road.stranded()) cart.abandon();
            }
        }
        finished = (saved + died == 6 && a.done && b.done) || clock == MAX_TICKS;
        if (finished) {
            var result = outcome();
            if (result.admitted().size() != saved || result.fatalities().size() != died
                    || result.delivered().stream().filter(b -> b.kind() != Kind.GUN).count() != delivered
                    || result.left().size() + result.delivered().size() != STARTING_BOXES + 1)
                throw new IllegalStateException("Mill outcome disagrees with the transfer ledger");
            record(Stage.FINISH, "", "Итог • спасено " + saved + "/6 • ящиков " + delivered
                    + " • " + (result.gunDelivered() ? "орудие доставлено" : "орудие не доставлено"));
        }
    }

    public void advance(int ticks) {
        if (ticks < 0) throw new IllegalArgumentException("Cannot reverse time");
        for (int step = 0; step < ticks && !finished; step++) tick();
    }

    private int estimatedEnd(int boxesA, int boxesB) {
        if (finished) return lastArrival;
        int endA = a.finishEstimate(boxesA);
        int endB = b.finishEstimate(boxesB);
        if (endA < 0 || endB < 0) return -1;
        int expected = Math.max(endA, endB);
        return expected == 0 ? lastArrival : Math.max(lastArrival, expected);
    }

    private String advice(int estimate) {
        if (finished) return saved == 6 ? "Все раненые спасены." : "Рейс завершён. Потери " + died + "/6.";
        for (Cart cart : carts) {
            if (cart.road != null && cart.road.stranded()) return "Повозка на пролёте. Восстановите мост!";
            if (cart.road != null && cart.road.returning()) return "Мост разрушен. Возврат к развилке.";
        }
        if (!radio) return "Связь потеряна. Действует последний приказ.";
        if (paused) return "Погрузка остановлена. Таймер раненых идёт!";
        if (estimate > PATIENT_DEADLINE && atYard()) return "Угроза раненым! Отправьте готовые повозки.";
        if (atYard() && !cover) return "Двор без прикрытия. Верните гарнизон.";
        if (atYard()) return needsDetour() ? "Объезд 720 блоков. Сократите погрузку." : "Прикрывайте двор до выхода обоза.";
        if (died > 0) return "Подтверждённые потери " + died + "/6.";
        if (a.boarded + b.boarded < 6) return "Во дворе остались раненые!";
        if (a.arrived >= 0 || b.arrived >= 0) return "Идёт разгрузка у госпиталя.";
        if (needsDetour()) return "Обоз в пути. Следите за временем.";
        return "Обоз вышел. Прикрывайте дорогу к госпиталю.";
    }

    public View view() { return view(true); }

    private View view(boolean includeAdvice) {
        int estimate = estimatedEnd(a.target, b.target);
        return new View(clock, scenario, mobs, entryClosed, bridgeBroken, finished, paused, cover, radio,
                saved, died, delivered, STARTING_BOXES - a.loaded - b.loaded, cargo.gunDelivered(), lastArrival,
                a.target + b.target, List.of(a.view(), b.view()), estimate, includeAdvice ? advice(estimate) : "");
    }

    public String report() {
        return "Мельница • " + (mobs ? "мобы" : "люди") + " • такт " + clock + " • спасено " + saved
                + "/6 • погибло " + died + " • ящиков в госпитале " + delivered + "/27 • во дворе "
                + (STARTING_BOXES - a.loaded - b.loaded) + " • орудие " + (cargo.gunDelivered() ? "доставлено" : "не доставлено")
                + (lastArrival < 0 ? "" : " • последний раненый " + (lastArrival / 20.0) + " с");
    }

    /** Persist only accepted commands plus the clock and a verification view. The whole exercise is bounded. */
    public String save() {
        return JSON.toJson(new Snapshot(1, scenario, mobs, clock, orders, priority, patients(), view(false)));
    }

    public static MillSession load(String text) {
        if (text == null || text.length() > 512_000) throw new IllegalArgumentException("Invalid mill save size");
        try {
            Snapshot snapshot = JSON.fromJson(text, Snapshot.class);
            if (snapshot.schema != 1 || snapshot.ticks < 0 || snapshot.ticks > MAX_TICKS
                    || snapshot.orders.size() > MAX_ORDERS) throw new IllegalArgumentException("Invalid mill save");
            MillSession result = create(snapshot.scenario, snapshot.mobs);
            for (Order order : snapshot.orders) {
                if (order.at < result.clock || order.at > snapshot.ticks)
                    throw new IllegalArgumentException("Unordered mill command");
                result.advance(order.at - result.clock);
                if (!result.order(order.action, order.value)) throw new IllegalArgumentException("Invalid mill command");
            }
            result.advance(snapshot.ticks - result.clock);
            if (result.clock != snapshot.ticks || result.priority != snapshot.priority
                    || !result.patients().equals(snapshot.patients) || !result.view(false).equals(snapshot.result))
                throw new IllegalArgumentException("Inconsistent mill save");
            return result;
        } catch (RuntimeException error) {
            throw new IllegalArgumentException("Cannot restore mill session", error);
        }
    }

    private final class Cart {
        private final String id;
        private final List<String> riders = new ArrayList<>();
        private MillRoad road;
        private int target;
        private int loaded;
        private int boarded;
        private int work;
        private int departed = -1;
        private int arrived = -1;
        private boolean gun;
        private boolean done;

        Cart(String id, int target) {
            this.id = id;
            this.target = target;
        }

        boolean atYard() { return departed < 0 && !done; }
        boolean loadingGun() {
            return this == b && boarded == PEOPLE_PER_CART && loaded == target && work > 0;
        }

        void load() {
            if (boarded < PEOPLE_PER_CART) {
                if (++work == STRETCHER) {
                    String patient = id + boarded;
                    if (!hospital.board(patient, id)) throw new IllegalStateException("Patient already claimed");
                    riders.add(patient);
                    boarded++;
                    record(Stage.LOAD, id, "На носилках погружен " + patient);
                    work = 0;
                }
            } else if (loaded < target) {
                if (++work == CRATE) {
                    var box = cargo.loadBox(id);
                    loaded++;
                    String goods = switch (box.kind()) {
                        case MEDICINE -> "Медикаменты";
                        case SHELLS -> "Снаряды";
                        case STONE -> "Камень";
                        case RATIONS -> "Пайки";
                        default -> box.kind().name();
                    };
                    record(Stage.LOAD, id, goods + " №" + box.id().substring(box.id().lastIndexOf('-') + 1)
                            + " • ящиков на борту " + loaded);
                    work = 0;
                }
            } else if (this == b && clock > FOLD_GUN && ++work == LOAD_GUN) {
                cargo.loadGun();
                gun = true;
                record(Stage.LOAD, id, "Орудие погружено");
                work = 0;
            }
            if (!Transport.WAGON.fits(loaded + (gun ? Kind.GUN.slots : 0), boarded))
                throw new IllegalStateException("Wagon overloaded");
            if (boarded == PEOPLE_PER_CART && loaded == target && (this == a || gun)) leave();
        }

        void leave() {
            target = loaded;
            departed = clock;
            road = new MillRoad(needsDetour());
            record(Stage.DEPART, id, (road.detour() ? "Выезд по объезду" : "Выезд на мост")
                    + " • раненых " + boarded + " • ящиков " + loaded + (gun ? " • орудие" : ""));
            work = 0;
            if (!MillSession.this.atYard()) {
                paused = false;
                cover = false;
            }
            reserve();
        }

        void abandon() {
            target = loaded;
            done = true;
            if (!MillSession.this.atYard()) paused = false;
            reserve();
        }

        void drive(List<String> unloaded) {
            if (done) return;
            if (arrived < 0) {
                boolean returning = road.returning();
                if (road.advance()) {
                    arrived = clock;
                    cargo.receiveAtWard(id);
                    delivered += loaded;
                    done = riders.isEmpty();
                    record(Stage.ARRIVE, id, "У госпиталя • сдано ящиков " + loaded + (gun ? " • орудие" : ""));
                } else if (returning && !road.returning()) record(Stage.ROUTE, id, "На развилке • западный объезд");
            } else if (riders.isEmpty()) done = true;
            else if (++work == STRETCHER) {
                unloaded.add(riders.removeFirst());
                work = 0;
                done = riders.isEmpty();
            }
        }

        int eta(int boxes) {
            if (arrived >= 0) return arrived;
            if (done) return -1;
            if (!atYard()) return road.remaining() < 0 ? -1 : clock + road.remaining();
            if (paused) return -1;
            int leave = clock + (PEOPLE_PER_CART - boarded) * STRETCHER + (boxes - loaded) * CRATE;
            if (!loadingGun() && (boarded < PEOPLE_PER_CART || boxes > loaded)) leave -= work;
            if (this == b) leave = Math.max(FOLD_GUN, leave) + LOAD_GUN - (loadingGun() ? work : 0);
            leave = Math.min(EXIT_DEADLINE, Math.max(clock + 1, leave));
            return leave + (needsDetour() ? MillRoad.DETOUR : MillRoad.DIRECT);
        }

        int finishEstimate(int boxes) {
            if (done || (!atYard() && riders.isEmpty())) return 0;
            if (arrived >= 0) return clock + riders.size() * STRETCHER - work;
            int atWard = eta(boxes);
            return atWard < 0 ? -1 : atWard + (atYard() ? PEOPLE_PER_CART : riders.size()) * STRETCHER;
        }

        Wagon view() {
            String state;
            if (done) state = "DONE";
            else if (atYard()) state = paused ? "WAITING" : "LOADING";
            else if (arrived >= 0) state = "UNLOADING";
            else if (road.stranded()) state = "WAITING";
            else if (road.returning()) state = "RETURNING";
            else state = "MOVING";
            return new Wagon(id, state, road == null ? MillRoad.EAST : road.x(), road == null ? MillRoad.YARD : road.z(),
                    riders.size(), arrived < 0 ? loaded : 0, arrived < 0 && gun, departed, arrived, eta(target),
                    road == null ? needsDetour() : road.detour());
        }
    }
}
