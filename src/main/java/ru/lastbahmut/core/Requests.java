package ru.lastbahmut.core;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

/** Server thread only. A retry can never spend another box or reinforcement. */
public final class Requests {
    private record Entry(String body, String reply) {}
    private final Map<String, Entry> recent = new LinkedHashMap<>();
    public boolean seen(UUID actor,UUID request) {return recent.containsKey(actor+"/"+request);}
    public String execute(UUID actor, UUID request, long expected, long actual, String body, Supplier<String> action) {
        String key = actor + "/" + request;
        Entry hit = recent.get(key);
        if (hit != null) return hit.body.equals(body) ? hit.reply : "Запрос с таким номером уже был изменён.";
        String result = expected != actual ? "План уже изменён. Проверьте обновление и повторите." : action.get();
        if (recent.size() >= 256) recent.remove(recent.keySet().iterator().next());
        recent.put(key, new Entry(body, result));
        return result;
    }
}
