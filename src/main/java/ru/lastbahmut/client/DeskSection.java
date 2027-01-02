package ru.lastbahmut.client;

import java.util.List;

/** Stable page numbers are also used by the radio, field reports and test clients. */
enum DeskSection {
    MAP("map","layers",List.of(7,3,1),List.of(3,1)),
    ARMY("army","squad",List.of(0,9,4),List.of(0,9,4)),
    SUPPLY("supply","crate",List.of(2,8),List.of(2)),
    SUMMARY("summary","paper",List.of(6,5),List.of(6,5));

    static final int ROSTER=9, JOURNAL=6;
    final String key,icon;
    private final List<Integer> winter,standard;
    DeskSection(String key,String icon,List<Integer> winter,List<Integer> standard) {
        this.key="desk.section."+key;
        this.icon=icon;
        this.winter=winter;
        this.standard=standard;
    }

    List<Integer> pages(boolean longMap) {return longMap?winter:standard;}
    static DeskSection of(int page) {
        for(var section:values())if(section.winter.contains(page))return section;
        return null;
    }
}
