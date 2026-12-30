package ru.lastbahmut.intelligence;

import java.util.HashMap;
import java.util.Map;

/** An interrupted look cannot be resumed or used to continuously update a moving mark. */
public final class Observation {
    public record Target(String key, String label, int x, int z) {}
    public record Progress(int held, int needed, boolean complete) {}
    private record Look(String key, String label, long tick, int held) {}
    private final Map<String, Look> active = new HashMap<>();

    public static int required(String label) {
        return 20 * switch (label) {
            case "Бункер" -> 3;
            case "Батарея" -> 4;
            case "Командир" -> 5;
            case "Штаб" -> 7;
            case "Генерал" -> 8;
            default -> 2;
        };
    }

    public Progress watch(String author, Target target, long now) {
        if (target == null) {
            active.remove(author);
            return new Progress(0,0,false);
        }
        int needed = required(target.label);
        Look prior = active.get(author);
        boolean same = prior != null && prior.key.equals(target.key) && prior.label.equals(target.label);
        if (same && prior.tick == now) return new Progress(prior.held,needed,false);
        int held = same && prior.tick == now - 1 ? prior.held + 1 : 1;
        active.put(author,new Look(target.key,target.label,now,Math.min(held,needed)));
        return new Progress(held,needed,held == needed);
    }

    public void forgetOffline(long now) { active.values().removeIf(look -> look.tick < now); }
}
