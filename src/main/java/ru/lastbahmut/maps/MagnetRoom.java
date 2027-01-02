package ru.lastbahmut.maps;

/** The three lodestone sites use the same local axes at both ends of a campaign. */
public enum MagnetRoom {
    ARSENAL("I · Арсенал", "Боковой вход с востока"),
    COURT("II · Двор", "Держите проход у ворот"),
    TOWER("III · Башня", "Вход со двора или по настилу со стены");

    public final String title,approach;
    MagnetRoom(String title,String approach) {
        this.title=title;
        this.approach=approach;
    }

    public static MagnetRoom of(String id) {
        return switch(id) {
            case "human0","mob0" -> ARSENAL;
            case "human1","mob1" -> COURT;
            case "human2","mob2" -> TOWER;
            default -> throw new IllegalArgumentException("Unknown lodestone site: "+id);
        };
    }

    public static final int STAIR_X=3;
    public boolean contains(double x,double z) {
        // Local origin is the NW corner of the lodestone block. Neither the doors at
        // ±4 nor the stairwell at +3 belong to the capture floor, even on step one.
        return x>-3 && x<(this==TOWER?STAIR_X:4) && z>-3 && z<4;
    }
}
