package ru.lastbahmut.api;

import java.util.List;

/** Only facts the recipient can see. No positions from the hostile roster. */
public record Board(String phase, String profile, String variant, int difficulty, long revision,
                    boolean leader, boolean member, boolean ready, String kit, int players, int readyCount,
                    long ticks, String headline, String detail, String advice, List<String> rows,
                    int width, int length, List<Mark> marks, List<Long> squads, String radio, boolean paused,
                    List<String> ledger, List<String> journal, List<String> jobs, Briefing field) {
    public record Mark(int x, int z, String label, int color, String kind) {
        public Mark(int x, int z, String label, int color) {
            this(x,z,label,color,label.startsWith("✚")?"care":"point");
        }
    }
    public record Load(String id,String stage,int wounded,int boxes,boolean gun,int eta,boolean detour) {
        public int used() { return wounded*2+boxes+(gun?8:0); }
    }
    public record Arrow(long id,int x,int z,int toX,int toZ,String task) {}
    public record Briefing(boolean broken, boolean closed, int limit, List<Load> wagons, String forecast,
                           List<String> mail,List<String> rescue,java.util.Map<Long,List<String>> squads,
                           List<Arrow> arrows,List<String> roster,String leader,String deputy) {}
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
