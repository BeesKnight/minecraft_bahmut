package ru.lastbahmut.transport;

import com.google.gson.JsonParser;

import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Resolve only known keys for the receiving player while the existing field DTO carries strings. */
public final class TripText {
    private static final String PREFIX = "lastbahmut.02.transport.";
    private static final String WITHDRAWAL = "lastbahmut.04.withdraw.";
    private static final TripText RU = new TripText("ru_ru"), EN = new TripText("en_us");
    private final Map<String,String> words;

    private TripText(String language) {
        var entries = new HashMap<String,String>();
        try (var source = TripText.class.getResourceAsStream("/assets/lastbahmut/lang/" + language + ".json")) {
            if (source == null) throw new IllegalStateException("Missing transport locale " + language);
            var json = JsonParser.parseReader(new InputStreamReader(source, StandardCharsets.UTF_8)).getAsJsonObject();
            json.entrySet().forEach(e -> {
                if (e.getKey().startsWith(PREFIX)) entries.put(e.getKey().substring(PREFIX.length()), e.getValue().getAsString());
                else if (e.getKey().startsWith(WITHDRAWAL)) entries.put(e.getKey(), e.getValue().getAsString());
            });
        } catch (IOException ex) {
            throw new IllegalStateException(ex);
        }
        words = Map.copyOf(entries);
    }

    public static TripText forLanguage(String language) {
        return "ru_ru".equals(language) ? RU : EN;
    }

    public String text(String key, Object... values) {
        return String.format(Locale.ROOT, words.getOrDefault(key, PREFIX + key), values);
    }

    public String withdrawal(String key, List<String> arguments) {
        return String.format(Locale.ROOT, words.getOrDefault(key, key), arguments.toArray());
    }

    public String destination(int index) {
        if (index < 0) return text("hamlet");
        String key = "flag." + index;
        return text("goal", words.containsKey(key) ? text(key) : text("lane." + index%3, index/3+1));
    }

    /** The service code comes from a validated offer. A passenger may use another language. */
    public String title(PassengerTrip trip) {
        String[] parts = trip.service().split(" ");
        if (parts.length < 2) return trip.title();
        return switch (parts[1]) {
            case "home" -> text("home");
            case "front" -> destination(Integer.parseInt(parts[2]));
            case "return" -> text("return", parts[2]);
            case "squad" -> "№" + parts[2] + " · " + destination(Integer.parseInt(parts[3]));
            case "aid" -> parts.length == 5 ? text("gate".equals(parts[4]) ? "city_gate" : "city_court") : text("ward."+parts[2].toLowerCase(Locale.ROOT));
            default -> trip.title();
        };
    }
}
