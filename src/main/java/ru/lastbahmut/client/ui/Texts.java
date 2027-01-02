package ru.lastbahmut.client.ui;

import java.util.HashMap;
import java.util.Map;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.Component;

/** Frame labels are shared only until Minecraft replaces the active language, including on resource reload. */
public final class Texts {
    private static final String PREFIX = "lastbahmut.03.";
    private static final Map<String, String> labels = new HashMap<>();
    private static Language language;

    private Texts() {}

    public static String get(String key) {
        var current = Language.getInstance();
        if (language != current) {
            labels.clear();
            language = current;
        }
        var cached = labels.get(key);
        if (cached != null) return cached;
        String id = PREFIX + key;
        String value = Component.translatable(id).getString();
        if (current.has(id)) labels.put(key, value);
        return value;
    }

    /** Do not retain player names, command arguments, counts or timers. */
    public static String get(String key, Object... args) {
        if (args.length == 0) return get(key);
        return Component.translatable(PREFIX + key, args).getString();
    }
}
