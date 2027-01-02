package ru.lastbahmut.core;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

/** Server thread only. A retry can never spend another box or reinforcement. */
public final class Requests {
    /** Per connection, deliberately not persisted. A board refresh cannot swallow a field action. */
    public static final class Window {
        public enum Result { ACCEPT, DUPLICATE, BUSY }
        private int tick;
        private String action;
        private boolean view,menu,warned;
        public Result check(int now,String id,String command) {
            if(tick!=now) {
                tick=now;
                action=null;
                view=menu=warned=false;
            }
            if(command.equals("view")) {
                if(view || menu)return Result.DUPLICATE;
                view=true;
            } else if(command.equals("menu")) {
                if(menu)return Result.DUPLICATE;
                menu=true;
            } else if(action==null)action=id;
            else {
                if(action.equals(id) || warned)return Result.DUPLICATE;
                warned=true;
                return Result.BUSY;
            }
            return Result.ACCEPT;
        }
    }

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
