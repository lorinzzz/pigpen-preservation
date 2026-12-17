package pigpen.host;

import java.awt.AlphaComposite;
import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;

/**
 * Bitmap drawing primitives used by the WTBitmap proxy.
 *
 * <p>All drawing targets {@link BitmapState#image}, the mutable working copy.
 * {@link #surface(BitmapState)} lazily detaches that copy from
 * {@link BitmapState#original} (and normalises it to TYPE_INT_ARGB) the first
 * time a state is modified, so the decoded source is never overwritten and the
 * alpha channel always survives. Fields that are not part of an operation
 * (draw/text colors, keys other than the one being changed, drop/camera state)
 * are left untouched.
 */
final class BitmapOps {
    private BitmapOps() {}

    // ------------------------------------------------------------------
    // Color key
    // ------------------------------------------------------------------

    /** Bakes {@code (r,g,b)} into alpha=0 and remembers the key in the state. */
    static void applyColorKey(BitmapState s, int r, int g, int b) {
        if (s == null) return;

        // A second setColorKey replaces the first: undo the old one first.
        if (hasKey(s)) {
            restoreKey(s, s.keyR, s.keyG, s.keyB);
        }
        if (r < 0 || g < 0 || b < 0 || r > 255 || g > 255 || b > 255) {
            s.keyR = s.keyG = s.keyB = -1;
            return;
        }
        s.keyR = r;
        s.keyG = g;
        s.keyB = b;

        BufferedImage img = surface(s);
        if (img == null) return;
        int w = img.getWidth();
        int h = img.getHeight();
        int[] pixels = img.getRGB(0, 0, w, h, null, 0, w);
        int key = (r << 16) | (g << 8) | b;
        boolean changed = false;
        for (int i = 0; i < pixels.length; i++) {
            if ((pixels[i] & 0x00FFFFFF) == key) {
                // Retain RGB so clearColorKey can put the pixels back.
                pixels[i] &= 0x00FFFFFF;
                changed = true;
            }
        }
        if (changed) {
            img.setRGB(0, 0, w, h, pixels, 0, w);
        }
    }

    /** Removes the color key, restoring alpha for the pixels it made transparent. */
    static void clearColorKey(BitmapState s) {
        if (s == null) return;
        if (hasKey(s)) {
            restoreKey(s, s.keyR, s.keyG, s.keyB);
        }
        s.keyR = s.keyG = s.keyB = -1;
    }

    private static boolean hasKey(BitmapState s) {
        return s.keyR >= 0 && s.keyG >= 0 && s.keyB >= 0;
    }

    /** Reassert the keyed transparency after an opaque fill/fillRect. */
    private static void reapplyKey(BitmapState s, BufferedImage img) {
        if (!hasKey(s)) return;
        int w = img.getWidth();
        int h = img.getHeight();
        int[] pixels = img.getRGB(0, 0, w, h, null, 0, w);
        int key = (s.keyR << 16) | (s.keyG << 8) | s.keyB;
        boolean changed = false;
        for (int i = 0; i < pixels.length; i++) {
            if ((pixels[i] & 0x00FFFFFF) == key) {
                pixels[i] &= 0x00FFFFFF;
                changed = true;
            }
        }
        if (changed) img.setRGB(0, 0, w, h, pixels, 0, w);
    }

    private static void restoreKey(BitmapState s, int r, int g, int b) {
        BufferedImage img = surface(s);
        if (img == null) return;
        int w = img.getWidth();
        int h = img.getHeight();
        int[] pixels = img.getRGB(0, 0, w, h, null, 0, w);
        int key = (r << 16) | (g << 8) | b;
        boolean changed = false;
        for (int i = 0; i < pixels.length; i++) {
            if ((pixels[i] & 0x00FFFFFF) == key && (pixels[i] >>> 24) == 0) {
                pixels[i] |= 0xFF000000;
                changed = true;
            }
        }
        if (changed) {
            img.setRGB(0, 0, w, h, pixels, 0, w);
        }
    }

    // ------------------------------------------------------------------
    // Fills
    // ------------------------------------------------------------------

    /** Corresponds to setColor: paint the whole surface opaque. */
    static void fill(BitmapState s, int r, int g, int b) {
        if (s == null) return;
        BufferedImage img = surface(s);
        if (img == null) return;
        Graphics2D g2 = img.createGraphics();
        try {
            g2.setComposite(AlphaComposite.Src);
            g2.setColor(rgb(r, g, b));
            g2.fillRect(0, 0, img.getWidth(), img.getHeight());
        } finally {
            g2.dispose();
        }
        // The game fills its keyed HUD text bitmap with the key color on every
        // update. In the original driver that color remains transparent; a
        // plain Src fill would otherwise cover the panel with opaque magenta.
        reapplyKey(s, img);
    }

    /** Corresponds to copyRectFromIntArray: replace the surface from ARGB pixels. */
    static void fromIntArray(BitmapState s, int[] pixels) {
        if (s == null || pixels == null) return;
        BufferedImage img = surface(s);
        if (img == null) return;
        int w = img.getWidth();
        int h = img.getHeight();
        int count = Math.min(pixels.length, w * h);
        for (int i = 0; i < count; i++) {
            img.setRGB(i % w, i / w, pixels[i]);
        }
    }

    /** Corresponds to drawFillRect: paint a rectangle with the draw color. */
    static void fillRect(BitmapState s, int x, int y, int w, int h, int r, int g, int b) {
        if (s == null || w <= 0 || h <= 0) return;
        BufferedImage img = surface(s);
        if (img == null) return;
        Graphics2D g2 = img.createGraphics();
        try {
            g2.setComposite(AlphaComposite.Src);
            g2.setColor(rgb(r, g, b));
            g2.fillRect(x, y, w, h);
        } finally {
            g2.dispose();
        }
        reapplyKey(s, img);
    }

    // ------------------------------------------------------------------
    // Blit
    // ------------------------------------------------------------------

    /**
     * Raw blit with optional scaling. {@code flags} is accepted for the WT
     * 9-int form; the game always passes 0, so no flag bits are reinterpreted.
     * Using {@code Src} copies the source alpha as-is (keyed pixels stay
     * transparent) instead of blending with stale destination pixels.
     * This covers the 24x24 food/font glyph copies and the load-bar copies.
     */
    static void copyRect(BitmapState dst, BitmapState src,
                         int flags, int sx, int sy, int sw, int sh,
                         int dx, int dy, int dw, int dh) {
        if (dst == null || src == null || sw <= 0 || sh <= 0 || dw <= 0 || dh <= 0) return;
        BufferedImage target = surface(dst);
        BufferedImage source = src.image;
        if (target == null || source == null) return;

        // Clip the source rectangle without overflowing on sx + sw.
        long sourceRight = (long) sx + sw;
        long sourceBottom = (long) sy + sh;
        int sx0 = Math.max(0, sx);
        int sy0 = Math.max(0, sy);
        int sx1 = (int) Math.min(source.getWidth(), sourceRight);
        int sy1 = (int) Math.min(source.getHeight(), sourceBottom);
        if (sx0 >= sx1 || sy0 >= sy1) return;

        double scaleX = (double) dw / sw;
        double scaleY = (double) dh / sh;
        int ndx = dx + (int) Math.round((sx0 - sx) * scaleX);
        int ndy = dy + (int) Math.round((sy0 - sy) * scaleY);
        int ndw = Math.max(1, (int) Math.round((sx1 - sx0) * scaleX));
        int ndh = Math.max(1, (int) Math.round((sy1 - sy0) * scaleY));

        // Never draw an image into itself.
        if (source == target) {
            BufferedImage copy = new BufferedImage(source.getWidth(), source.getHeight(),
                    BufferedImage.TYPE_INT_ARGB);
            Graphics2D c = copy.createGraphics();
            try {
                c.drawImage(source, 0, 0, null);
            } finally {
                c.dispose();
            }
            source = copy;
        }

        Graphics2D g = target.createGraphics();
        try {
            g.setComposite(AlphaComposite.Src);
            g.drawImage(source, ndx, ndy, ndx + ndw, ndy + ndh,
                    sx0, sy0, sx1, sy1, null);
        } finally {
            g.dispose();
        }
    }

    // ------------------------------------------------------------------
    // Text, line, pixel
    // ------------------------------------------------------------------

    /** Draws with the state's text color/face/height; x,y is the text top-left. */
    static void drawText(BitmapState s, int x, int y, String text) {
        if (s == null || text == null || text.isEmpty()) return;
        BufferedImage img = surface(s);
        if (img == null) return;
        Graphics2D g = img.createGraphics();
        try {
            String face = (s.textFace == null || s.textFace.isEmpty()) ? "Dialog" : s.textFace;
            int size = s.textHeight > 0 ? s.textHeight : 16;
            g.setFont(new Font(face, Font.PLAIN, size));
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING,
                    RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            g.setColor(rgb(s.textR, s.textG, s.textB));
            FontMetrics fm = g.getFontMetrics();
            g.drawString(text, x, y + fm.getAscent());
        } finally {
            g.dispose();
        }
    }

    static void drawLine(BitmapState s, int x1, int y1, int x2, int y2) {
        if (s == null) return;
        BufferedImage img = surface(s);
        if (img == null) return;
        Graphics2D g = img.createGraphics();
        try {
            g.setColor(rgb(s.drawR, s.drawG, s.drawB));
            g.drawLine(x1, y1, x2, y2);
        } finally {
            g.dispose();
        }
    }

    static void drawPixel(BitmapState s, int x, int y) {
        if (s == null) return;
        BufferedImage img = surface(s);
        if (img == null) return;
        if (x < 0 || y < 0 || x >= img.getWidth() || y >= img.getHeight()) return;
        Graphics2D g = img.createGraphics();
        try {
            g.setColor(rgb(s.drawR, s.drawG, s.drawB));
            g.fillRect(x, y, 1, 1);
        } finally {
            g.dispose();
        }
    }

    // ------------------------------------------------------------------
    // Helpers
    // ------------------------------------------------------------------

    /** Detaches a private ARGB working copy on first write; keeps original pristine. */
    private static BufferedImage surface(BitmapState s) {
        BufferedImage img = s.image;
        if (img == null) return null;
        s.version++;
        if (img == s.original || img.getType() != BufferedImage.TYPE_INT_ARGB) {
            BufferedImage copy = new BufferedImage(img.getWidth(), img.getHeight(),
                    BufferedImage.TYPE_INT_ARGB);
            Graphics2D g = copy.createGraphics();
            try {
                g.drawImage(img, 0, 0, null);
            } finally {
                g.dispose();
            }
            s.image = copy;
        }
        return s.image;
    }

    private static Color rgb(int r, int g, int b) {
        return new Color(clamp(r), clamp(g), clamp(b));
    }

    private static int clamp(int v) {
        return v < 0 ? 0 : (v > 255 ? 255 : v);
    }
}
