package ru.lastbahmut.campaign;

import java.util.List;

/** A suggestion based on the other participants. No assignments or team reservations. */
public final class KitChoice {
    private static final List<String> ORDER=List.of("knight","medic","engineer","scout","officer","sapper","archer","sniper","viking");
    private KitChoice() {}

    public static String suggest(List<String> otherKits) {
        for(var kit:ORDER)if(!otherKits.contains(kit))return kit;
        return "medic";
    }
}
