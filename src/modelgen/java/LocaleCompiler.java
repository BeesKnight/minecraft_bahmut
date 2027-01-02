import com.google.gson.GsonBuilder;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Pattern;

/** Merge the base dictionaries and optional numbered team directories before resource processing. */
public final class LocaleCompiler {
    private static final String EN = "en_us.json", RU = "ru_ru.json";
    private static final Pattern FORMAT = Pattern.compile("%(?:%|(?:([1-9][0-9]*)\\$)?s)");

    private final Map<String, String> english = new TreeMap<>(), russian = new TreeMap<>();

    private static Map<String, String> read(Path file) throws IOException {
        var entries = new TreeMap<String, String>();
        // Gson's object mapper silently replaces a repeated property. Inspect each key as it arrives.
        try (var json = new JsonReader(Files.newBufferedReader(file))) {
            json.beginObject();
            while (json.hasNext()) {
                String key = json.nextName();
                if (key.isBlank() || json.peek() != JsonToken.STRING)
                    throw new IllegalArgumentException("Expected translation text for " + key);
                String value = json.nextString();
                if (value.isBlank()) throw new IllegalArgumentException("Empty translation for " + key);
                if (entries.put(key, value) != null) throw new IllegalArgumentException("Duplicate key " + key);
            }
            json.endObject();
            if (json.peek() != JsonToken.END_DOCUMENT) throw new IllegalArgumentException("Unexpected trailing content");
        } catch (IOException | RuntimeException e) {
            throw new IllegalArgumentException(file + " - " + e.getMessage(), e);
        }
        return entries;
    }

    /** Minecraft accepts %s, positional arguments and %% literals. Word order can differ between languages. */
    private static List<Integer> arguments(Path file, String key, String value) {
        var result = new ArrayList<Integer>();
        int next = 1;
        var matcher = FORMAT.matcher(value);
        for (int i = value.indexOf('%'); i != -1; i = value.indexOf('%', matcher.end())) {
            if (!matcher.region(i, value.length()).lookingAt())
                throw new IllegalArgumentException(file + " - invalid format for " + key + " at " + i);
            if (!matcher.group().equals("%%"))
                result.add(matcher.group(1) == null ? next++ : Integer.parseInt(matcher.group(1)));
        }
        Collections.sort(result);
        return result;
    }

    private void merge(Path folder) throws IOException {
        try (var files = Files.list(folder)) {
            for (var file : files.toList()) {
                String name = file.getFileName().toString();
                if (name.endsWith(".json") && !name.equals(EN) && !name.equals(RU))
                    throw new IllegalArgumentException("Unsupported language file " + file);
            }
        }
        var en = read(folder.resolve(EN));
        var ru = read(folder.resolve(RU));
        for (String key : en.keySet()) {
            if (!ru.containsKey(key)) throw new IllegalArgumentException(folder + " - missing RU key " + key);
            if (english.containsKey(key)) throw new IllegalArgumentException(folder + " - duplicate key " + key);
            if (!arguments(folder.resolve(EN), key, en.get(key)).equals(arguments(folder.resolve(RU), key, ru.get(key))))
                throw new IllegalArgumentException(folder + " - translation arguments differ for " + key);
        }
        for (String key : ru.keySet())
            if (!en.containsKey(key)) throw new IllegalArgumentException(folder + " - missing EN key " + key);
        english.putAll(en);
        russian.putAll(ru);
    }

    public static void main(String[] args) throws IOException {
        var compiler = new LocaleCompiler();
        compiler.merge(Path.of(args[0]));
        Path teams = Path.of(args[1]);
        if (Files.exists(teams)) {
            try (var files = Files.list(teams)) {
                for (Path team : files.sorted().toList()) {
                    if (Files.isHidden(team)) continue;
                    if (!Files.isDirectory(team) || !team.getFileName().toString().matches("[0-9]{2}"))
                        throw new IllegalArgumentException("Expected a numbered locale directory at " + team);
                    compiler.merge(team);
                }
            }
        }
        Path output = Files.createDirectories(Path.of(args[2]));
        var json = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
        Files.writeString(output.resolve(EN), json.toJson(compiler.english) + "\n");
        Files.writeString(output.resolve(RU), json.toJson(compiler.russian) + "\n");
    }
}
