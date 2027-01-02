import com.google.gson.Gson;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import ru.lastbahmut.campaign.Campaign;
import ru.lastbahmut.campaign.Chronicle;
import ru.lastbahmut.campaign.opening.Muster;
import ru.lastbahmut.economy.Depot.Item;
import ru.lastbahmut.economy.RearPlanner;

/** E1–E3. Standalone model audit for the selected JAR, without a Minecraft world. */
public final class CampaignAudit {
    private static final long DEPARTURE = 432;
    private static final long SEED = 4107;
    private static final Gson JSON = new Gson();
    private static final int[][] STAFF = {
        {1, 6, 2, 4, 1}, {2, 5, 3, 6, 2}, {3, 6, 4, 8, 3}, {4, 6, 5, 12, 4}, {5, 6, 6, 16, 5}
    };

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

    private static int quantity(Map<Item,Integer> goods, Item item) {
        return goods.getOrDefault(item, 0);
    }

    private static Campaign start(int players, int difficulty, boolean dynamic) {
        var roster = IntStream.rangeClosed(1, players).mapToObj(i -> "P" + i).toList();
        return Campaign.reserveWinter(DEPARTURE, roster, difficulty, SEED, dynamic);
    }

    private static void budget(int players, int difficulty, boolean dynamic) {
        var c = start(players, difficulty, dynamic);
        var bill = c.muster();
        var stock = c.logistics().available(0);
        int reserve = c.reserve();
        int[] target = STAFF[players == 1 ? 0 : (players - 1) / 3 + 1];
        check(bill.groups() == target[0] && bill.size() == target[1] && bill.builders() == target[2]
                && bill.workers() == target[3] && bill.drivers() == target[4], "Состав отличается от таблицы 04");
        int soldiers = target[0] * target[1];
        int arrows = target[0] * 24;
        int cost = soldiers + target[2] + target[3] + target[4];
        var cancelled = Campaign.load(c.save());
        check(cancelled.cancelDeparture(DEPARTURE) && !cancelled.land(DEPARTURE), "Отмена отправки");
        check(cancelled.reserve() == reserve && cancelled.logistics().available(0).equals(stock), "Расход при отмене");
        c.tick(List.of(new Campaign.Player("P1", 496.5, 113.5, true)), List.of());
        check(c.ticks() == 0 && c.reserve() == reserve, "Симуляция до высадки");
        c = Campaign.load(c.save());
        check(!c.land(DEPARTURE + 1) && c.land(DEPARTURE), "ID отправления");
        check(c.reserve() == reserve - cost && c.reserve() >= players + 3, "Люди и резерв");
        check(c.kits() == quantity(stock, Item.KIT) - soldiers, "Комплекты");
        check(c.arrows() == quantity(stock, Item.ARROWS) - arrows, "Стрелы");
        check(c.materials() == quantity(stock, Item.MATERIAL), "Расход на высадке");
        check(c.settlement().staff().size() == target[2] + target[3] + target[4], "Численность тыла");
        var units = new HashSet<Long>();
        var staff = new HashSet<Long>();
        for (var unit : c.units()) check(units.add(unit.id()), "Повтор бойца");
        for (var worker : c.settlement().staff())
            check(staff.add(worker.id()) && !units.contains(worker.id()), "Повтор работника");
        for (var person : bill.crew()) {
            boolean soldier = person.role() == Muster.Role.SOLDIER || person.role() == Muster.Role.MEDIC;
            check((soldier ? units : staff).contains(person.id()), "Человек пропал после высадки");
        }
        check(c.driverTrips().size() == target[4], "Возницы");
        var loaded = Campaign.load(c.save());
        check(loaded.muster().state() == Muster.State.LANDED && loaded.units().equals(c.units())
                && loaded.settlement().staff().equals(c.settlement().staff()), "Состав после загрузки");
        String before = loaded.save();
        check(loaded.land(DEPARTURE) && !loaded.cancelDeparture(DEPARTURE)
                && before.equals(loaded.save()), "Повторный расход");
        check(!loaded.hireWorkers(loaded.reserve() - players - 2), "Израсходован защищённый резерв");
        System.out.printf("E1 players=%d difficulty=%d dynamic=%s reserve=%d cost=%d free=%d%n",
                players, difficulty, dynamic, reserve, cost, loaded.reserve());
    }

    private static void planner() {
        var c = start(1, 1, true);
        check(c.land(DEPARTURE), "Высадка для проверки интенданта");
        var planner = c.logistics().planner();
        var requests = List.of(new RearPlanner.Request(RearPlanner.Goal.HOSPITAL, 0, 1, 6),
                new RearPlanner.Request(RearPlanner.Goal.MATERIALS, 0, 2, 6));
        for (var request : requests)
            check(planner.request(c, request) && !planner.request(c, request), "Дубликат заявки");
        var before = c.logistics().available(0);
        for (var mode : RearPlanner.Mode.values()) {
            planner.mode(mode);
            var restored = Campaign.load(c.save());
            var next = restored.logistics().planner();
            check(next.mode() == mode && next.quotes(restored).stream().map(RearPlanner.Quote::request)
                    .toList().equals(requests), "Потеря приоритета при смене режима");
            check(restored.logistics().available(0).equals(before), "Расход при смене режима");
            for (var q : next.quotes(restored))
                System.out.printf("E2 mode=%s goal=%s need=%d incoming=%d reason=%s%n",
                        mode, q.request().goal(), q.need(), q.incoming(), q.status());
        }
    }

    private static void opening(int difficulty) {
        var c = start(1, difficulty, true);
        var history = new Chronicle();
        c.chronicle(history);
        c.commanders("P1", "");
        check(c.land(DEPARTURE), "Высадка");
        var party = List.of(new Campaign.Player("P1", 496.5, 113.5, true));
        var yard = c.openingBattle();
        long proximity = 0;
        var signals = new ArrayList<Long>();
        while (c.openingBattle().active() && c.ticks() < 9600) {
            c.tick(party, List.of());
            if (proximity == 0 && c.units().stream().anyMatch(u -> !u.human()
                    && Math.hypot(u.x() - yard.x(), u.z() - yard.z()) < 24)) proximity = c.ticks();
            var signal = c.settlement().lastSignal();
            if (signal != null && (signals.isEmpty() || signals.getLast() != signal.id())) signals.add(signal.id());
            if (c.ticks() == 1200 || c.ticks() == 3600 || c.ticks() == 7200) {
                var previous = c;
                c = Campaign.load(c.save());
                c.commanders("P1", "");
                history = JSON.fromJson(JSON.toJson(history), Chronicle.class);
                c.chronicle(history);
                check(c.openingBattle().equals(previous.openingBattle()) && c.units().equals(previous.units())
                        && c.settlement().staff().equals(previous.settlement().staff()), "Потеря состояния боя");
            }
        }
        var phase = c.openingBattle().phase();
        System.out.printf("E1 difficulty=%d yard=%s tick=%d proximity=%d losses=%d/%d signals=%s%n",
                difficulty, phase, c.ticks(), proximity, c.losses(true), c.losses(false), signals);
        check(!c.openingBattle().active() && proximity > 0 && proximity <= 3600, "Дозор или исход");
        check(phase.name().equals(difficulty == 0 ? "HELD" : "LOST"), "Изменился исход контрольного боя");
        check(!c.end("other") && c.end("P1") && !c.end("P1"), "Права и повтор завершения");
        var result = c.outcome();
        var replay = history.replay();
        check(result.winner().equals("none") && replay.outcome().equals(result), "Исход остановки");
        check(result.stores().equals(c.logistics().stores()) && result.objectives().equals(c.objectives())
                && result.reserve() == c.reserve(), "Итоговая ведомость");
        long sequence = replay.firstSequence();
        long tick = replay.initial().tick();
        int ends = 0;
        for (var delta : replay.changes()) {
            check(delta.sequence() == sequence++ && delta.tick() >= tick, "Нарушена последовательность");
            tick = delta.tick();
            if (delta.kind() == Chronicle.Change.FINISH) ends++;
        }
        check(ends == 1 && tick == result.tick() && replay.changes().getLast().kind() == Chronicle.Change.FINISH,
                "Конец хроники");
        var restored = Campaign.load(c.save());
        var copy = JSON.fromJson(JSON.toJson(history), Chronicle.class);
        restored.chronicle(copy);
        restored.tick(party, List.of());
        check(result.equals(restored.outcome()) && replay.equals(copy.replay())
                && !restored.spendMaterial(1), "Итог меняется после загрузки");
        System.out.printf("E3 difficulty=%d outcome=%s tick=%d events=%d%n",
                difficulty, result.winner(), tick, replay.changes().size());
    }

    public static void main(String[] args) {
        for (int players = 1; players <= 12; players++) {
            for (int difficulty = 0; difficulty <= 3; difficulty++) {
                budget(players, difficulty, false);
                budget(players, difficulty, true);
            }
        }
        planner();
        opening(0);
        opening(3);
    }
}
