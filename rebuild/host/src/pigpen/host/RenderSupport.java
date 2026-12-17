package pigpen.host;

import java.awt.AlphaComposite;
import java.awt.Color;
import java.awt.Composite;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.lang.reflect.Field;

/**
 * Deterministic painter for the standalone 2D stage.
 *
 * <p>Layout comes from the original 640x480 frame: cameras are drawn in
 * creation order, each clipped to its own view rectangle ({@code viewX/Y/W/H})
 * and translated by that origin. Drops are then drawn in list order, which is
 * the order the game's {@code WTCamera.addDrop} calls produced. The stage
 * background fills the current clip first so stale pixels never survive a
 * frame.
 *
 * <p>Assumptions:
 * <ul>
 *   <li>Camera-local drop coordinates are relative to the view rect origin;
 *       button/HUD positions like (6,286) confirm this.</li>
 *   <li>Color keys are already baked into the bitmap alpha channel by
 *       {@code BitmapOps.applyColorKey}; this class only alpha-composites and
 *       never scans pixels.</li>
 *   <li>{@code CameraState.suspended} is the original driver's
 *       retained-layer optimization. A canvas repaint rebuilds every layer
 *       from live state, so suspended cameras are still painted; skipping them
 *       would erase the UI panel after the game suspends it.</li>
 *   <li>Rotation is a clockwise angle about the drop's centre; only
 *       multiples of 90 degrees are meaningful and other values snap to the
 *       nearest quadrant. The drop rectangle keeps its declared w/h while
 *       rotating, matching a rotated quad rather than a swapped bounding box.</li>
 *   <li>{@code Model.java} has no scalar drop alpha, so alpha defaults to
 *       fully opaque. If a numeric {@code alpha} (0..255) or {@code opacity}
 *       (0..1) field is later added to {@code DropState}, it is honoured; such
 *       a field must default to 255 (or 1.0) for "not faded out".</li>
 * </ul>
 *
 * <p>This class only reads state: it never writes simulation, camera, or drop
 * fields and uses no randomness.
 */
final class RenderSupport {

    /** Original stage size, used when the caller supplies no clip. */
    private static final int STAGE_W = 640;
    private static final int STAGE_H = 480;

    /** Pre-built SrcOver composites for the 256 integer alpha levels. */
    private static final AlphaComposite[] ALPHA = new AlphaComposite[256];
    static {
        for (int i = 0; i < ALPHA.length; i++) {
            ALPHA[i] = AlphaComposite.getInstance(AlphaComposite.SRC_OVER, i / 255.0f);
        }
    }

    /** Optional scalar-alpha field on DropState, resolved once. */
    private static final Field ALPHA_FIELD = findAlphaField();

    private RenderSupport() {}

    /**
     * Paints the whole stage: background, then every camera, then its drops.
     *
     * @param g     destination graphics; may be a scratch graphics whose clip
     *              and transform are respected
     * @param stage stage snapshot; {@code null} only clears the background
     */
    static void paint(Graphics2D g, StageState stage) {
        if (g == null) {
            return;
        }
        if (stage == null) {
            fillBackground(g, 0, 0, 0);
            return;
        }

        fillBackground(g, stage.bgR, stage.bgG, stage.bgB);
        paintDrops(g, stage);
    }

    /** Stage background only; the 3D renderer fills the play area itself. */
    static void paintBackground(Graphics2D g, StageState stage) {
        if (g == null) {
            return;
        }
        if (stage == null) {
            fillBackground(g, 0, 0, 0);
        } else {
            fillBackground(g, stage.bgR, stage.bgG, stage.bgB);
        }
    }

    /** Every camera's drops, without touching the background (3D overlay pass). */
    static void paintDrops(Graphics2D g, StageState stage) {
        if (g == null || stage == null) {
            return;
        }
        Object oldInterpolation = g.getRenderingHint(RenderingHints.KEY_INTERPOLATION);
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION,
                RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR);
        try {
            for (int i = 0; i < stage.cameras.size(); i++) {
                paintCamera(g, stage.cameras.get(i));
            }
        } finally {
            if (oldInterpolation != null) {
                g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, oldInterpolation);
            }
        }
    }

    /** Fills the drawable area with the stage background color. */
    private static void fillBackground(Graphics2D g, int r, int gg, int b) {
        Rectangle clip = g.getClipBounds();
        int x = 0, y = 0, w = STAGE_W, h = STAGE_H;
        if (clip != null) {
            x = clip.x;
            y = clip.y;
            w = clip.width;
            h = clip.height;
        }
        if (w <= 0 || h <= 0) {
            return;
        }
        g.setColor(new Color(clamp(r), clamp(gg), clamp(b)));
        g.fillRect(x, y, w, h);
    }

    /** Draws one camera layer, clipped and offset by its view rectangle. */
    private static void paintCamera(Graphics2D g, CameraState camera) {
        if (camera == null || camera.viewW <= 0 || camera.viewH <= 0) {
            return;
        }
        Graphics2D c = (Graphics2D) g.create();
        try {
            c.clipRect(camera.viewX, camera.viewY, camera.viewW, camera.viewH);
            c.translate(camera.viewX, camera.viewY);
            for (int i = 0; i < camera.drops.size(); i++) {
                paintDrop(c, camera.drops.get(i));
            }
            // Actors and overlays were added with addDrop(bitmap, true) and
            // must draw above the maze/panel background layer.
            for (int i = 0; i < camera.frontDrops.size(); i++) {
                paintDrop(c, camera.frontDrops.get(i));
            }
        } finally {
            c.dispose();
        }
    }

    /** Draws one drop: visibility, size, rotation and alpha. */
    private static void paintDrop(Graphics2D g, DropState drop) {
        if (drop == null || !drop.visible) {
            return;
        }
        BitmapState bitmap = drop.bitmap;
        if (bitmap == null) {
            return;
        }
        BufferedImage image = bitmap.image;
        if (image == null) {
            return;
        }

        int w = drop.width();
        int h = drop.height();
        if (w <= 0 || h <= 0) {
            return;
        }

        int alpha = alphaOf(drop);
        if (alpha <= 0) {
            return;
        }

        // Rotation snaps to the nearest quarter turn; clockwise on screen.
        int quarter = (Math.floorMod(drop.rotation, 360) + 45) / 90;
        if (quarter == 4) {
            quarter = 0;
        }

        Composite oldComposite = null;
        if (alpha < 255) {
            oldComposite = g.getComposite();
            g.setComposite(ALPHA[alpha]);
        }
        try {
            if (quarter == 0) {
                g.drawImage(image, drop.x, drop.y, w, h, null);
                return;
            }
            Graphics2D d = (Graphics2D) g.create();
            try {
                d.translate(drop.x + w / 2.0, drop.y + h / 2.0);
                d.rotate(quarter * (Math.PI / 2.0));
                d.drawImage(image, -w / 2, -h / 2, w, h, null);
            } finally {
                d.dispose();
            }
        } finally {
            if (oldComposite != null) {
                g.setComposite(oldComposite);
            }
        }
    }

    /** Scalar alpha in 0..255; 255 unless DropState gained an alpha field. */
    private static int alphaOf(DropState drop) {
        Field field = ALPHA_FIELD;
        if (field == null) {
            return 255;
        }
        try {
            if (field.getType() == int.class) {
                int value = field.getInt(drop);
                return value < 0 ? 0 : (value > 255 ? 255 : value);
            }
            float value = field.getFloat(drop);
            if (value <= 0.0f) {
                return 0;
            }
            if (value >= 1.0f) {
                return 255;
            }
            return (int) (value * 255.0f + 0.5f);
        } catch (ReflectiveOperationException | RuntimeException e) {
            return 255;
        }
    }

    private static Field findAlphaField() {
        String[] names = { "alpha", "opacity" };
        for (String name : names) {
            try {
                Field field = DropState.class.getDeclaredField(name);
                Class<?> type = field.getType();
                if (type == int.class || type == float.class) {
                    field.setAccessible(true);
                    return field;
                }
            } catch (NoSuchFieldException e) {
                // Not present: drops are opaque unless the model grows one.
            } catch (RuntimeException e) {
                return null;
            }
        }
        return null;
    }

    private static int clamp(int value) {
        return value < 0 ? 0 : (value > 255 ? 255 : value);
    }
}
