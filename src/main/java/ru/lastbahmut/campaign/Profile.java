package ru.lastbahmut.campaign;

import java.util.Objects;

/** Unscaled values for a party of six. Players joining later never modify the budget. */
public enum Profile {
    BLITZ("blitz", 3, 10, 72, 1500, 1, 3),
    NORMAL("normal", 6, 15, 168, 5000, 3, 6),
    LONG("long", 10, 20, 300, 12000, 5, 12);

    public static final int SECOND = 20, MINUTE = 60 * SECOND;
    private static final double[] RESOURCES = {1.5, 1, .85, .7};
    private static final double[] POTENTIAL = {.7, 1, 1.25, 1.5};

    public final String key;
    public final int sectors, preparation, men, potential, minPause, maxPause;

    Profile(String key, int sectors, int minutes, int men, int potential, int minPause, int maxPause) {
        this.key = key;
        this.sectors = sectors;
        this.preparation = minutes * MINUTE;
        this.men = men;
        this.potential = potential;
        this.minPause = minPause * MINUTE;
        this.maxPause = maxPause * MINUTE;
    }

    public static Profile find(String key) {
        for (Profile p : values()) if (p.key.equals(Objects.requireNonNull(key))) return p;
        throw new IllegalArgumentException("Неизвестный профиль кампании: " + key);
    }

    public static void validate(int players, int difficulty) {
        if (players < 1 || players > 12 || difficulty < 0 || difficulty > 3)
            throw new IllegalArgumentException("Нужно от 1 до 12 игроков и сложность 0–3");
    }

    public int men(int players) { return scale(men, players); }
    public int potential(int players, int difficulty) {
        return (int) Math.round(potential * POTENTIAL[difficulty] * players / 6.0);
    }
    public int material(int count, int players, int difficulty) {
        return (int) Math.round(count * RESOURCES[difficulty] * players / 6.0);
    }
    public static int scale(int count, int players) { return (int) Math.round(count * players / 6.0); }
}
