package ru.lastbahmut.api;

import java.util.Locale;

/** Identifies the mod's own action-bar events without parsing translated or player-written text. */
public enum FieldCue {
    HIT("+ Попадание",0xb4e9a1),
    SHIELD("◈ Щит противника",0xffdc7a),
    ARMOR("Броня смягчила удар",0xb4e9a1),
    BLOCK("◈ Блок",0x8be6ef),
    BREAK("◈ Щит сбит · 2,5 с на удар",0xffb965),
    INTERRUPT("× Выстрел сорван",0xffb965),
    DRAW("◎ Полное натяжение",0xffdc7a);

    public final String key,caption;
    public final int rgb;

    FieldCue(String caption,int rgb) {
        this.key="lastbahmut.subtitle."+name().toLowerCase(Locale.ROOT);
        this.caption=caption;
        this.rgb=rgb;
    }

    public static FieldCue fromKey(String key) {
        for(var cue:values())if(cue.key.equals(key))return cue;
        return null;
    }
}
