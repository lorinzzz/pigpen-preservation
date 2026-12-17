package pigpen.host;

import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import javax.imageio.ImageIO;

/**
 * Resolves the game's WildTangent asset names against a prepared directory and
 * decodes images with {@link ImageIO}.
 *
 * <p>Logical names use the original extensions ({@code .wpg}, {@code .wjp},
 * {@code .wwv}); the preparation step stores them as {@code .png}, {@code .jpg}
 * and {@code .wav}. Audio is not decoded here (the backend stubs audio clips),
 * so {@code .wwv} names simply resolve to a {@code .wav} path.
 *
 * <p>Failure is always soft: an unreadable or absent file is recorded once in
 * {@link #missing()} and a fresh 1x1 fully transparent image is returned. A
 * fresh image is used so a caller can never corrupt a later load by drawing
 * into the fallback.
 */
public final class Assets {
    private final Path root;

    /** LinkedHashSet keeps the report in first-failure order and removes duplicates. */
    private final Set<String> missingNames = new LinkedHashSet<>();

    public Assets(Path root) {
        this.root = root == null ? Path.of(".") : root;
    }

    /**
     * Loads a logical asset as an ARGB image. When all three key components are
     * non-negative, pixels matching that RGB are made transparent (the color
     * key is baked into the alpha channel, as the painter expects).
     */
    public BufferedImage load(String logicalName, int keyR, int keyG, int keyB) {
        BufferedImage image = read(logicalName);
        if (keyR >= 0 && keyG >= 0 && keyB >= 0) {
            applyKey(image, keyR, keyG, keyB);
        }
        return image;
    }

    /** Loads a logical asset without a color key. */
    public BufferedImage load(String logicalName) {
        return load(logicalName, -1, -1, -1);
    }

    /** A fresh, fully transparent ARGB surface, as used by createBlankBitmap. */
    public BufferedImage blank(int w, int h) {
        return new BufferedImage(Math.max(1, w), Math.max(1, h), BufferedImage.TYPE_INT_ARGB);
    }

    /** Maps a logical name to a path under {@link #root()} (existence not required). */
    public Path resolve(String logicalName) {
        String name = logicalName == null ? "" : logicalName.replace('\\', '/');
        int slash = name.lastIndexOf('/');
        int dot = name.lastIndexOf('.');
        if (dot > slash) {
            String ext = name.substring(dot).toLowerCase(Locale.ROOT);
            String mapped = switch (ext) {
                case ".wpg" -> ".png";
                case ".wjp" -> ".jpg";
                case ".wwv" -> ".pcm.wav";
                case ".wt" -> ".pwt";
                default -> null;
            };
            if (mapped != null) {
                name = name.substring(0, dot) + mapped;
            }
        }
        return root.resolve(name).normalize();
    }

    /** Logical names that could not be decoded, in first-failure order. */
    public List<String> missing() {
        synchronized (missingNames) {
            return List.copyOf(missingNames);
        }
    }

    public Path root() {
        return root;
    }

    private BufferedImage read(String logicalName) {
        final Path path;
        try {
            path = resolve(logicalName);
        } catch (RuntimeException e) {
            return record(logicalName);
        }
        if (!Files.isRegularFile(path)) {
            return record(logicalName);
        }
        try {
            BufferedImage src = ImageIO.read(path.toFile());
            if (src == null) {
                return record(logicalName);
            }
            BufferedImage out = new BufferedImage(src.getWidth(), src.getHeight(),
                    BufferedImage.TYPE_INT_ARGB);
            Graphics2D g = out.createGraphics();
            try {
                g.drawImage(src, 0, 0, null);
            } finally {
                g.dispose();
            }
            return out;
        } catch (IOException | RuntimeException e) {
            return record(logicalName);
        }
    }

    private BufferedImage record(String logicalName) {
        synchronized (missingNames) {
            missingNames.add(logicalName == null ? "null" : logicalName);
        }
        return new BufferedImage(1, 1, BufferedImage.TYPE_INT_ARGB);
    }

    private static void applyKey(BufferedImage image, int r, int g, int b) {
        int w = image.getWidth();
        int h = image.getHeight();
        int[] pixels = image.getRGB(0, 0, w, h, null, 0, w);
        int key = (r << 16) | (g << 8) | b;
        boolean changed = false;
        for (int i = 0; i < pixels.length; i++) {
            if ((pixels[i] & 0x00FFFFFF) == key) {
                // Keep the RGB so a later clearColorKey can restore it.
                pixels[i] &= 0x00FFFFFF;
                changed = true;
            }
        }
        if (changed) {
            image.setRGB(0, 0, w, h, pixels, 0, w);
        }
    }
}
