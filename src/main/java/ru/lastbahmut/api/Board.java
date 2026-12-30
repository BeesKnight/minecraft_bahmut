package ru.lastbahmut.api;

import java.util.List;

/** Only facts the recipient can see. No positions from the hostile roster. */
public record Board(String phase, String profile, String variant, int difficulty, long revision,
                    boolean leader, boolean member, boolean ready, String kit, int players, int readyCount,
                    long ticks, String headline, String detail, String advice, List<String> rows,
                    int width, int length, List<Mark> marks, List<Long> squads, String radio, boolean paused,
                    List<String> ledger, List<String> journal, List<String> jobs) {
    public record Mark(int x, int z, String label, int color) {}
    public static final List<String> KITS = List.of("viking","knight","sniper","archer","engineer","medic","scout","sapper","officer");
    public static final List<String> ROLES = List.of("Викинг","Рыцарь","Снайпер","Арбалетчик","Инженер","Медик","Разведчик","Сапёр","Офицер");
    public static final List<String> DIFFICULTIES = List.of("Новобранец","Ветеран","Кошмар","Последний рубеж");
    public static String title(String id) {
        return switch (id) {
            case "mill" -> "Мельница";
            case "blitz" -> "Блиц";
            case "normal" -> "Обычная";
            case "long" -> "Долгая";
            default -> "Последний Бахмут";
        };
    }
    public static String time(long ticks) {
        long seconds = Math.max(0, ticks / 20);
        return (seconds / 60) + ":" + (seconds % 60 < 10 ? "0" : "") + seconds % 60;
    }
}
