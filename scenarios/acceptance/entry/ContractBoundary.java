import com.google.gson.Gson;
import java.util.List;
import java.util.UUID;
import ru.lastbahmut.arrival.contract.Contract;
import ru.lastbahmut.arrival.contract.Contract.Action;
import ru.lastbahmut.arrival.contract.Contract.Request;
import ru.lastbahmut.arrival.contract.Contract.Result;
import ru.lastbahmut.arrival.contract.Contract.Rules;

/** B1: exercise the shipped register, including the last tick of a restored countdown. */
public final class ContractBoundary {
    private static final Gson JSON = new Gson();
    private static final UUID HOST = new UUID(0, 1);
    private static final Contract.Ready READY = new Contract.Ready(true, true, true, true);
    private static final List<String> KITS = List.of("viking", "knight", "sniper", "archer",
            "engineer", "medic", "scout", "sapper", "officer");
    private static long serial;

    private static void require(boolean passed, String message) {
        if (!passed) throw new AssertionError(message);
    }

    private static Request request(Contract book, UUID actor, Action action, String kit, Rules rules) {
        var view = book.view(actor);
        return new Request(new UUID(1, ++serial), view.operation(), view.version(), action, kit, rules);
    }

    private static void use(Contract book, UUID actor, Request request, Result expected) {
        var receipt = book.apply(actor, request, true);
        require(receipt.result() == expected && !receipt.replay(), request.action() + ": " + receipt);
    }

    private static void sign(Contract book, UUID actor) {
        String kit = book.view(actor).member(actor).orElseThrow().kit();
        var paper = request(book, actor, Action.SIGN, kit, null);
        use(book, actor, paper, Result.SIGNED);
        var retry = book.apply(actor, paper, true);
        require(retry.replay() && !retry.changed(), "Повтор подписи изменил состав");
    }

    private static Contract lastTick(Contract book) {
        require(book.ready(book.view(HOST).plan(), READY), "План отклонён");
        require(book.tick().isEmpty() && book.view(HOST).remaining() == 200, "Нет общего отсчёта");
        for (int tick = 1; tick < 200; tick++)
            require(book.tick().isEmpty(), "Ранняя отправка");
        var restored = JSON.fromJson(JSON.toJson(book), Contract.class);
        require(restored.view(HOST).remaining() == 1, "Потерян последний такт");
        return restored;
    }

    private static void group(int size) {
        var book = new Contract(size, Rules.defaults());
        for (int i = 1; i <= size; i++) {
            var id = new UUID(0, i);
            require(book.join(id, "P" + i) == Result.JOINED, "Отказ в зачислении");
            var kit = KITS.get((i - 1) % KITS.size());
            use(book, id, request(book, id, Action.KIT, kit, null), Result.KIT_SELECTED);
            sign(book, id);
        }
        if (size == 12) require(book.join(new UUID(0, 13), "P13") == Result.FULL, "Лишнее место");
        var last = new UUID(0, size);
        book = lastTick(book);
        var change = request(book, last, Action.KIT, "officer", null);
        use(book, last, change, Result.KIT_SELECTED);
        require(book.tick().isEmpty() && book.view(last).remaining() == 0, "Смена класса не остановила отправку");
        require(book.view(last).members().stream().filter(Contract.Member::signed).count() == size - 1,
                "Снята чужая подпись");
        sign(book, last);
        book = lastTick(book);
        require(book.apply(last, change, true).replay(), "Повтор после загрузки не узнан");
        var old = book.view(HOST);
        var stale = request(book, last, Action.SIGN, "officer", null);
        var rules = new Rules("long", "normal", 2, "dynamic", "auto", "dynamic", "safe", null, null, false);
        use(book, HOST, request(book, HOST, Action.CONFIGURE, "", rules), Result.CONFIGURED);
        require(book.view(HOST).members().stream().noneMatch(Contract.Member::signed), "Подписи старого плана");
        require(!book.ready(old.plan(), READY), "Принята старая генерация");
        use(book, last, stale, Result.STALE);
        require(book.tick().isEmpty() && book.view(HOST).remaining() == 0, "Отправка по старому плану");
        for (var member : book.view(HOST).members()) sign(book, member.id());
        book = lastTick(book);
        var departure = book.tick().orElseThrow();
        require(departure.members().size() == size && departure.fullIntro(), "Состав или первая поездка");
        require(book.tick().isEmpty(), "Повторная отправка");
        System.out.printf("PASS B1 size=%d members=%d plan=%d%n", size, departure.members().size(), departure.plan());
    }

    public static void main(String[] args) {
        for (int size : List.of(1, 2, 6, 12)) group(size);
    }
}
