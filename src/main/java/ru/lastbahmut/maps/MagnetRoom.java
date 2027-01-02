package ru.lastbahmut.maps;

/** The three lodestone sites use the same local axes at both ends of a campaign. */
public enum MagnetRoom {
    ARSENAL, COURT, TOWER;

    public final String title,approach;
    MagnetRoom() {
        this.title=TerrainText.ru(titleKey());
        this.approach=TerrainText.ru(approachKey());
    }

    private String key() { return "lastbahmut.01.magnet."+name().toLowerCase(java.util.Locale.ROOT); }
    public String titleKey() { return key()+".title"; }
    public String approachKey() { return key()+".approach"; }

    public static MagnetRoom of(String id) {
        return switch(id) {
            case "human0","mob0" -> ARSENAL;
            case "human1","mob1" -> COURT;
            case "human2","mob2" -> TOWER;
            default -> throw new IllegalArgumentException("Unknown lodestone site: "+id);
        };
    }

    public static final int STAIR_X=3;
    /** Local X/Z relative to the lodestone's NW corner. Reject the gallery, the
     * tower stairs and any position where the ray to the lodestone is blocked. */
    public boolean canCapture(double x,double feetAboveFloor,double z,boolean clear) {
        return clear && feetAboveFloor>=-.5 && feetAboveFloor<1.5 && contains(x,z);
    }

    public boolean contains(double x,double z) {
        // Local origin is the NW corner of the lodestone block. Neither the doors at
        // ±4 nor the stairwell at +3 belong to the capture floor, even on step one.
        return x>-3 && x<(this==TOWER?STAIR_X:4) && z>-3 && z<4;
    }
}
