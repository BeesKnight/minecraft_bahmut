package ru.lastbahmut.client.ui;

import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Properties;

/** Presentation only. No campaign, binding, sound or server state belongs here. */
public record HudSettings(Mode mode, boolean minimap, boolean hints, int scale, int motion,
                          boolean clickOrders, int subtitles) {
    public enum Mode {
        NORMAL, DETAILED, MINIMAL;

        public Mode next() {
            return switch (this) {
                case NORMAL -> DETAILED;
                case DETAILED -> MINIMAL;
                case MINIMAL -> NORMAL;
            };
        }
    }

    public static final HudSettings DEFAULT = new HudSettings(Mode.NORMAL, true, true, 100, 100, false, 100);

    public HudSettings {
        if (mode == null) mode = Mode.NORMAL;
        if (scale != 115 && scale != 130) scale = 100;
        if (motion != 0 && motion != 50) motion = 100;
        if (subtitles != 0 && subtitles != 125 && subtitles != 150 && subtitles != 175) subtitles = 100;
    }

    public static HudSettings read(Path path) throws IOException {
        if (Files.notExists(path)) return DEFAULT;
        Properties p = new Properties();
        try (var reader = Files.newBufferedReader(path)) {
            p.load(reader);
        }
        Mode mode;
        try {
            mode = Mode.valueOf(p.getProperty("mode", "NORMAL"));
        } catch (IllegalArgumentException ex) {
            mode = DEFAULT.mode;
        }
        return new HudSettings(mode, !"false".equals(p.getProperty("minimap")), !"false".equals(p.getProperty("hints")),
                percent(p, "scale"), percent(p, "motion"), "true".equals(p.getProperty("clickOrders")), percent(p, "subtitles"));
    }

    private static int percent(Properties p, String name) {
        try {
            return Integer.parseInt(p.getProperty(name, "100"));
        } catch (NumberFormatException ex) {
            return 100;
        }
    }

    public void write(Path path) throws IOException {
        Properties p = new Properties();
        p.setProperty("mode", mode.name());
        p.setProperty("minimap", Boolean.toString(minimap));
        p.setProperty("hints", Boolean.toString(hints));
        p.setProperty("scale", Integer.toString(scale));
        p.setProperty("motion", Integer.toString(motion));
        p.setProperty("clickOrders", Boolean.toString(clickOrders));
        p.setProperty("subtitles", Integer.toString(subtitles));
        Path dir = Files.createDirectories(path.toAbsolutePath().getParent());
        Path temp = Files.createTempFile(dir, "lastbahmut-hud-", ".tmp");
        try {
            try (var writer = Files.newBufferedWriter(temp)) {
                p.store(writer, "Last Bahmut HUD");
            }
            try {
                Files.move(temp, path, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException ex) {
                Files.move(temp, path, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temp);
        }
    }
}
