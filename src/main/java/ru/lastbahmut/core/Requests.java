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

    public enum Status { REPLY, STALE, CHANGED }
    /** Retain the reason, so a replay after reconnect can be presented in another language. */
    public record Receipt(Status status, String reply, String key, String argumentKey, java.util.List<String> values) {
        public Receipt { values=java.util.List.copyOf(values); }
        public Receipt(Status status,String reply,String key,String argumentKey) {
            this(status,reply,key,argumentKey,java.util.List.of());
        }
        public Receipt(Status status, String reply) { this(status, reply, "", ""); }
        public static Receipt translated(String key, String reply) {
            return new Receipt(Status.REPLY,reply,key,"");
        }
    }
    private record Entry(String body, Receipt receipt) {}
    private final Map<String, Entry> recent = new LinkedHashMap<>();
    public boolean seen(UUID actor,UUID request) {return recent.containsKey(actor+"/"+request);}
    public String execute(UUID actor, UUID request, long expected, long actual, String body, Supplier<String> action) {
        var result=receipt(actor,request,expected,actual,body,action);
        return switch(result.status()) {
            case REPLY -> result.reply();
            case CHANGED -> "Запрос с таким номером уже был изменён.";
            case STALE -> "План уже изменён. Проверьте обновление и повторите.";
        };
    }
    public Receipt receipt(UUID actor, UUID request, long expected, long actual, String body, Supplier<String> action) {
        return issue(actor,request,expected,actual,body,()->new Receipt(Status.REPLY,action.get()));
    }
    public Receipt issue(UUID actor, UUID request, long expected, long actual, String body, Supplier<Receipt> action) {
        String key = actor + "/" + request;
        Entry hit = recent.get(key);
        if (hit != null) return hit.body.equals(body) ? hit.receipt : new Receipt(Status.CHANGED,"");
        Receipt result = expected != actual ? new Receipt(Status.STALE,"") : action.get();
        if (recent.size() >= 256) recent.remove(recent.keySet().iterator().next());
        recent.put(key, new Entry(body, result));
        return result;
    }
}
