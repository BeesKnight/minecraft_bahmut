package ru.lastbahmut.client;

import java.util.List;

/** Navigation over the existing command pages, including direct links from the battlefield. */
enum DeskSection {
    MAP("Карта","layers",List.of(7,0,3,1),List.of(0,3,1)),
    SQUAD("Отряд","squad",List.of(9,4,5),List.of(9,4,5)),
    REAR("Тыл","crate",List.of(2,8),List.of(2));

    static final int ROSTER=9, JOURNAL=6;
    final String name,icon;
    private final List<Integer> winter,standard;
    DeskSection(String name,String icon,List<Integer> winter,List<Integer> standard) {
        this.name=name;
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
