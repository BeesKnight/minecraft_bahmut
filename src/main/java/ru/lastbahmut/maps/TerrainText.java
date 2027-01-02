package ru.lastbahmut.maps;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Objects;

/** Formatting for saved log entries and string-only consumers. Screens can use the same keys directly. */
public final class TerrainText {
    private TerrainText() {}

    private static final JsonObject RU = load("ru_ru");
    private static final JsonObject EN = load("en_us");

    private static JsonObject load(String locale) {
        String path = "/assets/lastbahmut/lang/" + locale + ".json";
        try (var stream = Objects.requireNonNull(TerrainText.class.getResourceAsStream(path), path);
             var reader = new InputStreamReader(stream, StandardCharsets.UTF_8)) {
            return JsonParser.parseReader(reader).getAsJsonObject();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public static String ru(String key, Object... args) {
        return format("ru_ru", key, args);
    }

    public static String format(String locale, String key, Object... args) {
        var table = "ru_ru".equalsIgnoreCase(locale) ? RU : EN;
        String pattern = Objects.requireNonNull(table.get(key), key).getAsString();
        return pattern.indexOf('%') < 0 ? pattern : String.format(Locale.ROOT, pattern, args);
    }
}
