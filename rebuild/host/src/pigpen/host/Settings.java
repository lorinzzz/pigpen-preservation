package pigpen.host;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

/**
 * Local replacement for the original page's cookies: 3D mode, audio and the
 * high-score table. Kept next to the working directory so the game folder stays
 * self-contained and portable.
 */
final class Settings {
    private static final String FILE_PROPERTY = "pigpen.settings";
    private static final String DEFAULT_FILE = "pigpen.properties";

    private Settings() {}

    static Path file() {
        return Path.of(System.getProperty(FILE_PROPERTY, DEFAULT_FILE));
    }

    static Properties load() {
        Properties properties = new Properties();
        Path path = file();
        if (!Files.isRegularFile(path)) {
            return properties;
        }
        try (InputStream in = Files.newInputStream(path)) {
            properties.load(in);
        } catch (IOException | IllegalArgumentException ignored) {
            // A broken settings file must never block startup.
        }
        return properties;
    }

    static void save(Boolean threeD, Boolean audio, String highScores) {
        Properties properties = load();
        if (threeD != null) {
            properties.setProperty("3d", Boolean.toString(threeD));
        }
        if (audio != null) {
            properties.setProperty("audio", Boolean.toString(audio));
        }
        if (highScores != null) {
            properties.setProperty("highscores", highScores);
        }
        try {
            Path target = file();
            Path temporary = target.resolveSibling(target.getFileName() + ".tmp");
            try (OutputStream out = Files.newOutputStream(temporary)) {
                properties.store(out, "Pig Pen settings");
            }
            try {
                Files.move(temporary, target,
                        java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                        java.nio.file.StandardCopyOption.ATOMIC_MOVE);
            } catch (java.nio.file.AtomicMoveNotSupportedException e) {
                Files.move(temporary, target,
                        java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException ignored) {
            // Read-only media: the game still runs, it just forgets.
        }
    }

    /** 1 = on, 0 = off, -1 = use the game's default. */
    static int toggle(Properties properties, String key) {
        String value = properties.getProperty(key);
        if (value == null) {
            return -1;
        }
        return "true".equalsIgnoreCase(value) ? 1 : 0;
    }
}
