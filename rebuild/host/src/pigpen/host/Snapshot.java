package pigpen.host;

import java.applet.Applet;
import java.applet.AppletContext;
import java.applet.AppletStub;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.lang.reflect.Field;
import java.net.URL;
import java.nio.file.Path;
import javax.imageio.ImageIO;
import javax.swing.SwingUtilities;

/**
 * Repeatable verification render. Starts the game, clicks New Game, steers
 * right briefly, waits, then paints the backend stage to a PNG. Test-only.
 *
 * <p>Usage: {@code Snapshot [assets] [3d] [level]}.
 */
public final class Snapshot {
    private Snapshot() {}

    public static void main(String[] args) throws Exception {
        Backend backend = new Backend(Path.of(args.length > 0 ? args[0] : "rebuild/assets"));
        boolean threeD = args.length > 1 && "3d".equalsIgnoreCase(args[1]);
        int level = args.length > 2 ? Integer.parseInt(args[2]) : -1;
        final Object[] main = new Object[1];
        final Class<?>[] mainClass = new Class<?>[1];

        SwingUtilities.invokeAndWait(() -> {
            try {
                mainClass[0] = Class.forName("Main");
                Object applet = mainClass[0].getDeclaredConstructor().newInstance();
                ((Applet) applet).setStub(new Stub());
                main[0] = applet;
                mainClass[0].getMethod("Begin", Object.class).invoke(applet, (Object) null);
                mainClass[0].getMethod("ApplyDefaults", int.class, int.class, String.class)
                    .invoke(applet, threeD ? 1 : 0, 0, null);
                Field page = mainClass[0].getDeclaredField("m_HostPage");
                page.setAccessible(true);
                page.set(applet, new HostPage(() -> {}));
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        });

        Thread.sleep(400);
        SwingUtilities.invokeAndWait(() -> {
            backend.fireMouse(541, 300, 1);
            backend.fireMouse(541, 300, 0);
        });
        Thread.sleep(2200);
        Integer camType = Integer.getInteger("pigpen.camtype");
        if (camType != null) {
            SwingUtilities.invokeAndWait(() -> {
                try {
                    java.lang.reflect.Field cameraField = mainClass[0].getDeclaredField("m_Camera");
                    cameraField.setAccessible(true);
                    Object wtCamera = cameraField.get(main[0]);
                    java.lang.reflect.Field gameField = mainClass[0].getDeclaredField("m_Game");
                    gameField.setAccessible(true);
                    Object game = gameField.get(main[0]);
                    java.lang.reflect.Field gameCamera = game.getClass().getDeclaredField("m_Camera");
                    gameCamera.setAccessible(true);
                    Object camera = gameCamera.get(game);
                    java.lang.reflect.Method setType = camera.getClass().getMethod("SetType",
                        Class.forName("wildtangent.webdriver.WTCamera"), int.class);
                    setType.invoke(camera, wtCamera, camType);
                    Object now = camera.getClass().getMethod("GetType").invoke(camera);
                    System.out.println("camera type requested " + camType + ", now " + now);
                    Vec3 eye = backend.scene.camera.container.position;
                    Vec3 look = backend.scene.camera.lookAt.position;
                    System.out.println("host camera eye=(" + eye.x + "," + eye.y + "," + eye.z
                        + ") look=(" + look.x + "," + look.y + "," + look.z + ")");
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            });
            Thread.sleep(800);
        }
        if (level >= 0) {
            SwingUtilities.invokeAndWait(() -> {
                try {
                    jumpToLevel(main[0], mainClass[0], level);
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            });
            Thread.sleep(800);
        }
        SwingUtilities.invokeAndWait(() -> backend.fireKey(39, true));
        Thread.sleep(700);
        SwingUtilities.invokeAndWait(() -> backend.fireKey(39, false));
        Thread.sleep(1200);
        if (Boolean.getBoolean("pigpen.playerdebug")) {
            try {
                SwingUtilities.invokeAndWait(() -> {
                    try {
                        java.lang.reflect.Field gameField = mainClass[0].getDeclaredField("m_Game");
                        gameField.setAccessible(true);
                        Object game = gameField.get(main[0]);
                        java.lang.reflect.Field playerField = game.getClass().getDeclaredField("m_Player1");
                        playerField.setAccessible(true);
                        Object player = playerField.get(game);
                        java.lang.reflect.Field px = player.getClass().getDeclaredField("m_PosX");
                        java.lang.reflect.Field py = player.getClass().getDeclaredField("m_PosY");
                        px.setAccessible(true); py.setAccessible(true);
                        int x = px.getInt(player), y = py.getInt(player);
                        System.out.println("player px=" + x + " py=" + y
                            + " cell=(" + (y / 24) + "," + (x / 24) + ")");
                    } catch (Exception e) {
                        System.out.println("playerdebug failed: " + e);
                    }
                });
            } catch (Exception e) {
                System.out.println("playerdebug invoke failed: " + e);
            }
        }
        Thread.sleep(4000);

        String forceEye = System.getProperty("pigpen.forceeye");
        String forceLook = System.getProperty("pigpen.forcelook");
        if (forceEye != null && forceLook != null) {
            String[] e = forceEye.split(",");
            String[] l = forceLook.split(",");
            SwingUtilities.invokeAndWait(() -> {
                backend.scene.camera.container.position = new Vec3(
                    Float.parseFloat(e[0].trim()), Float.parseFloat(e[1].trim()),
                    Float.parseFloat(e[2].trim()));
                backend.scene.camera.lookAt.position = new Vec3(
                    Float.parseFloat(l[0].trim()), Float.parseFloat(l[1].trim()),
                    Float.parseFloat(l[2].trim()));
            });
            Thread.sleep(500);
        }
        int scale = Integer.getInteger("pigpen.snapshot.scale", 1);
        Integer soak = Integer.getInteger("pigpen.soak");
        if (soak != null) {
            System.out.println("soak start " + backend.debugCounts());
            for (int i = 0; i < soak; i++) {
                final int soakLevel = i % 15;
                SwingUtilities.invokeAndWait(() -> {
                    try {
                        java.lang.reflect.Field gameField = mainClass[0].getDeclaredField("m_Game");
                        gameField.setAccessible(true);
                        Object game = gameField.get(main[0]);
                        game.getClass().getMethod("JumpToLevel", int.class).invoke(game, soakLevel);
                    } catch (Exception e) {
                        throw new RuntimeException(e);
                    }
                });
                final java.awt.image.BufferedImage frameImage = new java.awt.image.BufferedImage(
                    640, 480, java.awt.image.BufferedImage.TYPE_INT_ARGB);
                SwingUtilities.invokeAndWait(() -> {
                    java.awt.Graphics2D g = frameImage.createGraphics();
                    backend.paint(g);
                    g.dispose();
                });
                if (i % 10 == 9) System.out.println("soak " + (i + 1) + " " + backend.debugCounts());
            }
            System.out.println("soak end " + backend.debugCounts());
        }
        Integer autoSteps = Integer.getInteger("pigpen.autosteps");
        Integer autoDir = Integer.getInteger("pigpen.autodir");
        if (autoSteps != null || autoDir != null) {
            int dir = autoDir == null ? 0 : autoDir;
            int steps = autoSteps == null ? 0 : autoSteps;
            SwingUtilities.invokeAndWait(() -> {
                try {
                    java.lang.reflect.Field gameField = mainClass[0].getDeclaredField("m_Game");
                    gameField.setAccessible(true);
                    Object game = gameField.get(main[0]);
                    Object player = field(game, "m_Player1");
                    player.getClass().getMethod("RequestDirection", int.class, boolean.class)
                        .invoke(player, dir, true);
                    if (steps > 0) {
                        Object maze = field(game, "m_Maze");
                        for (int i = 0; i < steps; i++) {
                            player.getClass().getMethod("UpdatePlayerPos", int.class,
                                Class.forName("Maze"), boolean.class).invoke(player, 10, maze, false);
                        }
                    }
                } catch (Exception e) {
                    System.out.println("autosteps failed: " + e);
                }
            });
            Thread.sleep(2200);
        }
        String eatCell = System.getProperty("pigpen.eatcell");
        if (eatCell != null) {
            String[] pair = eatCell.split(",");
            int eatCol = Integer.parseInt(pair[0].trim());
            int eatRow = Integer.parseInt(pair[1].trim());
            SwingUtilities.invokeAndWait(() -> {
                try {
                    java.lang.reflect.Field gameField = mainClass[0].getDeclaredField("m_Game");
                    gameField.setAccessible(true);
                    Object game = gameField.get(main[0]);
                    game.getClass().getMethod("JumpToLevel", int.class).invoke(game, 0);
                    java.lang.reflect.Field mazeField = game.getClass().getDeclaredField("m_Maze");
                    mazeField.setAccessible(true);
                    Object maze = mazeField.get(game);
                    java.lang.reflect.Field foodField = maze.getClass().getDeclaredField("m_Food");
                    foodField.setAccessible(true);
                    Object food = foodField.get(maze);
                    System.out.println("eat before version=" + System.identityHashCode(food));
                    food.getClass().getMethod("Eat", int.class, int.class)
                        .invoke(food, eatCol * 24, eatRow * 24);
                    System.out.println("eat after");
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            });
            Thread.sleep(300);
        }
        BufferedImage shot = new BufferedImage(640 * scale, 480 * scale, BufferedImage.TYPE_INT_ARGB);
        int bench = Integer.getInteger("pigpen.bench", 0);
        if (bench > 0) {
            Graphics2D bg = shot.createGraphics();
            bg.scale(scale, scale);
            for (int i = 0; i < bench; i++) backend.paint(bg);
            bg.dispose();
            long start = System.nanoTime();
            Graphics2D g = shot.createGraphics();
            g.scale(scale, scale);
            for (int i = 0; i < bench; i++) backend.paint(g);
            g.dispose();
            double ms = (System.nanoTime() - start) / 1.0e6 / bench;
            System.out.println(String.format("bench %.2f ms/frame (%.1f fps)", ms, 1000.0 / ms));
        }
        SwingUtilities.invokeAndWait(() -> {
            Graphics2D g = shot.createGraphics();
            g.scale(scale, scale);
            backend.paint(g);
            g.dispose();
        });
        String name = threeD ? "standalone-3d.png" : "standalone-2d.png";
        java.io.File outDir = new java.io.File("snapshots");
        outDir.mkdirs();
        ImageIO.write(shot, "png", new java.io.File(outDir, name));
        backend.dispose();
        System.out.println("wrote " + name + "; missing assets=" + backend.assets().missing());
        System.exit(0);
    }

    private static Object field(Object owner, String name) throws Exception {
        Class<?> type = owner.getClass();
        while (type != null) {
            try {
                java.lang.reflect.Field f = type.getDeclaredField(name);
                f.setAccessible(true);
                return f.get(owner);
            } catch (NoSuchFieldException e) {
                type = type.getSuperclass();
            }
        }
        throw new NoSuchFieldException(name);
    }

    private static void jumpToLevel(Object main, Class<?> mainClass, int level) throws Exception {
        Field field = mainClass.getDeclaredField("m_Game");
        field.setAccessible(true);
        Object game = field.get(main);
        game.getClass().getMethod("StartNewGame").invoke(game);
        game.getClass().getMethod("JumpToLevel", int.class).invoke(game, level);
    }

    private static final class Stub implements AppletStub {
        private final URL base;
        Stub() throws Exception {
            base = Path.of(".").toAbsolutePath().toUri().toURL();
        }
        public boolean isActive() { return true; }
        public URL getDocumentBase() { return base; }
        public URL getCodeBase() { return base; }
        public String getParameter(String name) {
            return "productcode".equals(name) ? "pigp-10-060600-wildt" : null;
        }
        public AppletContext getAppletContext() { return null; }
        public void appletResize(int w, int h) {}
    }
}
