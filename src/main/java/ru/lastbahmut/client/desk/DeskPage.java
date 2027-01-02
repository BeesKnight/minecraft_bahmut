package ru.lastbahmut.client.desk;

import java.util.List;

/** Page indices are protocol-independent shortcuts shared with the radio and the field guide. */
public enum DeskPage {
    ORDERS("squad"), WORKS("work"), SUPPLIES("crate"), INTEL("intel"), CARE("care"),
    RADIO("radio"), JOURNAL("paper"), FRONT("desk"), RIDES("wagon"),
    EVACUATION("wagon"), CARGO("crate"), ROUTE("wagon"), RESULTS("paper"),
    CREATE("desk"), BUILDING("work"), LOBBY("squad"), JOIN("squad"), OBJECT("pin");

    public static final List<DeskPage> STANDARD=List.of(ORDERS,WORKS,SUPPLIES,INTEL,CARE,RADIO,JOURNAL);
    public static final List<DeskPage> WINTER=List.of(ORDERS,WORKS,SUPPLIES,INTEL,CARE,RADIO,JOURNAL,FRONT,RIDES);
    public static final List<DeskPage> MILL=List.of(EVACUATION,CARGO,ROUTE,CARE,RADIO,JOURNAL);
    public static final List<DeskPage> END=List.of(RESULTS,JOURNAL);
    public final String icon;
    public final String key;
    DeskPage(String icon) {
        this.icon=icon;
        this.key="desk.page."+name().toLowerCase(java.util.Locale.ROOT);
    }

    public static List<DeskPage> pages(boolean member,String phase,String profile) {
        if(!member)return List.of();
        if(phase.equals("FINISHED"))return END;
        if(!phase.equals("ACTIVE"))return List.of();
        return switch(profile) {
            case "mill" -> MILL;
            case "long" -> WINTER;
            default -> STANDARD;
        };
    }

    public static DeskPage fallback(String phase) {
        return switch(phase) {
            case "EMPTY" -> CREATE;
            case "BUILDING" -> BUILDING;
            case "ACTIVE" -> JOIN;
            default -> LOBBY;
        };
    }
}
