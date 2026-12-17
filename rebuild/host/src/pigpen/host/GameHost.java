package pigpen.host;

import java.applet.Applet;
import java.applet.AppletContext;
import java.applet.AppletStub;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.EventQueue;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Insets;
import java.awt.RenderingHints;
import java.awt.event.KeyAdapter;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.MouseMotionAdapter;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.net.MalformedURLException;
import java.net.URL;
import java.nio.file.Path;

import javax.swing.JCheckBoxMenuItem;
import javax.swing.JFrame;
import javax.swing.JMenu;
import javax.swing.JMenuBar;
import javax.swing.JMenuItem;
import javax.swing.JPanel;
import javax.swing.KeyStroke;
import javax.swing.WindowConstants;

/**
 * Standalone Swing host for the reconstructed Pig Pen applet.
 *
 * <p>The game classes are left untouched: {@code Main} is loaded by reflection
 * (it lives in the default package), given a local {@link AppletStub}, and
 * driven through its public {@code Begin}/{@code ApplyDefaults}/{@code End}
 * entry points. The WildTangent driver behind it is the local {@link Backend}:
 *
 * <ul>
 *   <li>{@code backend.setPanel(JPanel)} before {@code Begin},</li>
 *   <li>{@code backend.paint(Graphics2D)} from the panel,</li>
 *   <li>{@code backend.fireKey(int keyCode, boolean down)},</li>
 *   <li>{@code backend.fireMouse(int x, int y, int buttonState)},</li>
 *   <li>{@code backend.dispose()} when the window closes.</li>
 * </ul>
 *
 * <p>The game always renders its original 640x480 surface. The panel scales
 * that surface to the window with letterboxing, so enlarging the window never
 * changes the game's layout or hit-testing.
 *
 * <p>The stub's document/code base is a {@code file:} URL so {@code Main}'s
 * telemetry check sees the local protocol and never makes a network call.
 */
public final class GameHost {
    static final int BASE_WIDTH = 640;
    static final int BASE_HEIGHT = 480;
    private static final String PRODUCT_CODE = "pigp-10-060600-wildt";

    private GameHost() {}

    public static void main(String[] args) throws Exception {
        Backend backend = new Backend(
                Path.of(args.length > 0 ? args[0] : "rebuild/assets"));
        EventQueue.invokeAndWait(() -> createAndShow(backend));
    }

    private static void createAndShow(Backend backend) {
        GamePanel panel = new GamePanel(backend);
        backend.setPanel(panel);

        JFrame frame = new JFrame("Pig Pen");
        frame.setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);
        frame.setContentPane(panel);
        frame.setResizable(true);
        frame.setLocationRelativeTo(null);

        final Object main;
        final Class<?> mainClass;
        try {
            mainClass = Class.forName("Main");
            main = mainClass.getDeclaredConstructor().newInstance();
            ((Applet) main).setStub(new LocalStub(fileBase()));
            Object began = mainClass.getMethod("Begin", Object.class).invoke(main, (Object) null);
            if (!(began instanceof Boolean) || !((Boolean) began)) {
                throw new IllegalStateException("Main.Begin returned false");
            }
            java.util.Properties settings = Settings.load();
            String highScores = settings.getProperty("highscores");
            if (highScores != null && !highScores.matches("\\d+(?:-\\d+)*-?")) {
                highScores = null;
            }
            mainClass.getMethod("ApplyDefaults", int.class, int.class, String.class)
                    .invoke(main,
                            Settings.toggle(settings, "3d"),
                            Settings.toggle(settings, "audio"),
                            highScores);
            // Main catches the missing browser bridge and leaves m_HostPage
            // null. Install the local page so Quit/Help/cookie calls are safe.
            Field pageField = mainClass.getDeclaredField("m_HostPage");
            pageField.setAccessible(true);
            pageField.set(main, new HostPage(() -> {
                try {
                    mainClass.getMethod("End").invoke(main);
                } catch (ReflectiveOperationException ignored) {
                }
                backend.dispose();
                frame.dispose();
            }, () -> saveSettings(main, mainClass), name -> openHelp(backend, name)));
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Unable to start Main", e);
        }

        frame.setJMenuBar(createMenuBar(frame, main, mainClass));
        backend.setFullScreenHandler(on -> setFullScreen(frame, on));
        // pack() runs before the game's applet lifecycle settles and can
        // collapse to the decoration size; force an exact 640x480 canvas.
        // The menu bar is host chrome and sits above that area.
        setContentSize(frame, BASE_WIDTH, BASE_HEIGHT);
        frame.setLocationRelativeTo(null);
        frame.addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent event) {
                saveSettings(main, mainClass);
                try {
                    mainClass.getMethod("End").invoke(main);
                } catch (ReflectiveOperationException ignored) {
                    // Best effort only: teardown must not block closing.
                }
                backend.dispose();
                frame.dispose();
            }
        });

        frame.setVisible(true);
        // Insets are zero until the peer exists, so correct the content size
        // once the window is on screen.
        setContentSize(frame, BASE_WIDTH * Integer.getInteger("pigpen.scale", 1),
                BASE_HEIGHT * Integer.getInteger("pigpen.scale", 1));
        frame.validate();
        panel.requestFocus();

        // Verification hook: paint the real panel at its real window size.
        if (System.getProperty("pigpen.shot") != null) {
            if (System.getProperty("pigpen.bench") != null) {
                javax.swing.Timer bench = new javax.swing.Timer(3000, e -> {
                    try {
                        java.awt.image.BufferedImage img = new java.awt.image.BufferedImage(
                                panel.getWidth(), panel.getHeight(), java.awt.image.BufferedImage.TYPE_INT_ARGB);
                        Graphics2D g = img.createGraphics();
                        for (int i = 0; i < 20; i++) panel.paint(g);
                        long t0 = System.nanoTime();
                        for (int i = 0; i < 40; i++) panel.paint(g);
                        double ms = (System.nanoTime() - t0) / 1.0e6 / 40;
                        g.dispose();
                        System.out.println(String.format("panel bench %.2f ms/frame", ms));
                    } catch (Exception ex) {
                        ex.printStackTrace();
                    }
                });
                bench.setRepeats(false);
                bench.start();
            }
            if (System.getProperty("pigpen.clickfullscreen") != null) {
                javax.swing.Timer click = new javax.swing.Timer(1500, e -> {
                    backend.fireMouse(538, 356, 1);
                    backend.fireMouse(538, 356, 0);
                });
                click.setRepeats(false);
                click.start();
                javax.swing.Timer check = new javax.swing.Timer(3000, e ->
                        System.out.println("fullscreen after in-game click: undecorated="
                                + frame.isUndecorated() + " maximized="
                                + ((frame.getExtendedState() & JFrame.MAXIMIZED_BOTH) != 0)));
                check.setRepeats(false);
                check.start();
            }
            if (System.getProperty("pigpen.clickhelp") != null) {
                javax.swing.Timer click = new javax.swing.Timer(1500, e -> {
                    backend.fireMouse(538, 385, 1);
                    backend.fireMouse(538, 385, 0);
                });
                click.setRepeats(false);
                click.start();
            }
            if (System.getProperty("pigpen.shotgame") != null) {
                javax.swing.Timer start = new javax.swing.Timer(800, e -> {
                    backend.fireMouse(541, 300, 1);
                    backend.fireMouse(541, 300, 0);
                });
                start.setRepeats(false);
                start.start();
            }
            javax.swing.Timer shot = new javax.swing.Timer(
                    Integer.getInteger("pigpen.shotdelay", 6000), e -> {
                try {
                    java.awt.image.BufferedImage image = new java.awt.image.BufferedImage(
                            panel.getWidth(), panel.getHeight(),
                            java.awt.image.BufferedImage.TYPE_INT_ARGB);
                    Graphics2D g = image.createGraphics();
                    panel.paint(g);
                    g.dispose();
                    javax.imageio.ImageIO.write(image, "png",
                            new java.io.File(System.getProperty("pigpen.shot")));
                    System.out.println("wrote " + System.getProperty("pigpen.shot")
                            + " (" + panel.getWidth() + "x" + panel.getHeight() + ")");
                } catch (Exception ex) {
                    ex.printStackTrace();
                }
                System.exit(0);
            });
            shot.setRepeats(false);
            shot.start();
        }
    }

    /**
     * Host chrome kept outside the game surface: window scaling and a level
     * jump menu. Nothing here changes the rebuilt game classes' rendering.
     */
    private static JMenuBar createMenuBar(JFrame frame, Object main, Class<?> mainClass) {
        JMenuBar bar = new JMenuBar();

        JMenu gameMenu = new JMenu("Game");
        JMenuItem newGame = new JMenuItem("New Game");
        newGame.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_N, 0));
        newGame.addActionListener(e -> invokeGame(main, mainClass, "StartNewGame"));
        gameMenu.add(newGame);
        gameMenu.addSeparator();
        JMenuItem quit = new JMenuItem("Quit");
        quit.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_Q, KeyEvent.CTRL_DOWN_MASK));
        quit.addActionListener(e -> {
            frame.dispatchEvent(new WindowEvent(frame, WindowEvent.WINDOW_CLOSING));
        });
        gameMenu.add(quit);

        JMenu viewMenu = new JMenu("View");
        viewMenu.add(sizeItem(frame, "640 x 480 (1x)", 1));
        viewMenu.add(sizeItem(frame, "1280 x 960 (2x)", 2));
        viewMenu.add(sizeItem(frame, "1920 x 1440 (3x)", 3));
        viewMenu.addSeparator();
        JCheckBoxMenuItem fullScreen = new JCheckBoxMenuItem("Full Screen");
        fullScreen.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_F11, 0));
        fullScreen.addActionListener(e -> {
            boolean on = fullScreen.isSelected();
            setFullScreen(frame, on);
        });
        viewMenu.add(fullScreen);

        JMenu levelMenu = new JMenu("Level");
        JMenuItem next = new JMenuItem("Next Level");
        next.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_PAGE_DOWN, 0));
        next.addActionListener(e -> changeLevel(main, mainClass, +1));
        levelMenu.add(next);
        JMenuItem prev = new JMenuItem("Previous Level");
        prev.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_PAGE_UP, 0));
        prev.addActionListener(e -> changeLevel(main, mainClass, -1));
        levelMenu.add(prev);
        JMenuItem restart = new JMenuItem("Restart Level");
        restart.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_R, 0));
        restart.addActionListener(e -> jumpToLevel(main, mainClass, currentLevel(main, mainClass) - 1));
        levelMenu.add(restart);
        levelMenu.addSeparator();
        int count = levelCount(main, mainClass);
        for (int i = 1; i <= count; i++) {
            final int level = i - 1;
            JMenuItem item = new JMenuItem("Level " + i);
            item.addActionListener(e -> jumpToLevel(main, mainClass, level));
            levelMenu.add(item);
        }

        bar.add(gameMenu);
        bar.add(viewMenu);
        bar.add(levelMenu);
        return bar;
    }

    private static JMenuItem sizeItem(JFrame frame, String label, int factor) {
        JMenuItem item = new JMenuItem(label);
        item.addActionListener(e -> {
            if (frame.isUndecorated()) {
                return;
            }
            setContentSize(frame, BASE_WIDTH * factor, BASE_HEIGHT * factor);
            frame.setLocationRelativeTo(null);
        });
        return item;
    }

    /** Toggles borderless maximized (the original's setResolution path). */
    private static void setFullScreen(JFrame frame, boolean on) {
        boolean alreadyOn = frame.isUndecorated()
                && (frame.getExtendedState() & JFrame.MAXIMIZED_BOTH) != 0;
        if (on == alreadyOn) {
            return;
        }
        frame.dispose();
        frame.setUndecorated(on);
        if (on) {
            frame.setExtendedState(JFrame.MAXIMIZED_BOTH);
        } else {
            frame.setExtendedState(JFrame.NORMAL);
            int scale = Integer.getInteger("pigpen.scale", 1);
            setContentSize(frame, BASE_WIDTH * scale, BASE_HEIGHT * scale);
            frame.setLocationRelativeTo(null);
        }
        frame.setVisible(true);
        frame.validate();
        frame.requestFocus();
    }

    /** The original Help button opened Web/help.html in a popup window. */
    private static void openHelp(Backend backend, String name) {
        try {
            java.nio.file.Path file = backend.assets().root().resolve("Web").resolve(name);
            if (!java.nio.file.Files.isRegularFile(file)) {
                return;
            }
            if (System.getProperty("pigpen.nobrowse") != null) {
                System.out.println("help: " + file);
                return;
            }
            if (java.awt.Desktop.isDesktopSupported()
                    && java.awt.Desktop.getDesktop().isSupported(java.awt.Desktop.Action.BROWSE)) {
                java.awt.Desktop.getDesktop().browse(file.toAbsolutePath().toUri());
            }
        } catch (Exception ignored) {
            // Help is optional; never break the game over it.
        }
    }

    private static void setContentSize(JFrame frame, int width, int height) {
        Insets insets = frame.getInsets();
        int menuHeight = frame.getJMenuBar() == null ? 0
                : frame.getJMenuBar().getPreferredSize().height;
        frame.setSize(width + insets.left + insets.right,
                      height + menuHeight + insets.top + insets.bottom);
    }

    private static Object game(Object main, Class<?> mainClass) {
        try {
            Field field = mainClass.getDeclaredField("m_Game");
            field.setAccessible(true);
            return field.get(main);
        } catch (ReflectiveOperationException e) {
            return null;
        }
    }

    private static int levelCount(Object main, Class<?> mainClass) {
        Object game = game(main, mainClass);
        if (game == null) {
            return 0;
        }
        try {
            return (Integer) game.getClass().getMethod("GetLevelCount").invoke(game);
        } catch (ReflectiveOperationException e) {
            return 0;
        }
    }

    private static int currentLevel(Object main, Class<?> mainClass) {
        Object game = game(main, mainClass);
        if (game == null) {
            return 1;
        }
        try {
            return (Integer) game.getClass().getMethod("GetLevel").invoke(game);
        } catch (ReflectiveOperationException e) {
            return 1;
        }
    }

    private static void changeLevel(Object main, Class<?> mainClass, int delta) {
        int count = Math.max(1, levelCount(main, mainClass));
        int level = ((currentLevel(main, mainClass) - 1 + delta) % count + count) % count;
        jumpToLevel(main, mainClass, level);
    }

    private static void jumpToLevel(Object main, Class<?> mainClass, int level) {
        Object game = game(main, mainClass);
        if (game == null) {
            return;
        }
        int count = Math.max(1, levelCount(main, mainClass));
        int target = ((level % count) + count) % count;
        try {
            game.getClass().getMethod("StartNewGame").invoke(game);
            game.getClass().getMethod("JumpToLevel", int.class).invoke(game, target);
        } catch (ReflectiveOperationException e) {
            e.printStackTrace();
        }
    }

    private static void invokeGame(Object main, Class<?> mainClass, String method) {
        Object game = game(main, mainClass);
        if (game == null) {
            return;
        }
        try {
            game.getClass().getMethod(method).invoke(game);
        } catch (ReflectiveOperationException e) {
            e.printStackTrace();
        }
    }

    /** Mirrors the original page's SaveUICookies/SaveHighScoreCookies. */
    private static void saveSettings(Object main, Class<?> mainClass) {
        try {
            Field uiField = mainClass.getDeclaredField("m_UI");
            uiField.setAccessible(true);
            Object ui = uiField.get(main);
            Boolean threeD = null;
            Boolean audio = null;
            if (ui != null) {
                threeD = (Boolean) ui.getClass().getMethod("Get3dMode").invoke(ui);
                audio = (Boolean) ui.getClass().getMethod("GetAudio").invoke(ui);
            }
            String scores = null;
            Object game = game(main, mainClass);
            if (game != null) {
                scores = (String) game.getClass().getMethod("GetHighScores").invoke(game);
            }
            Settings.save(threeD, audio, scores);
        } catch (ReflectiveOperationException | RuntimeException ignored) {
            // Persistence is best effort; gameplay must not depend on it.
        }
    }

    private static URL fileBase() {
        try {
            return Path.of(".").toAbsolutePath().toUri().toURL();
        } catch (MalformedURLException e) {
            throw new IllegalStateException("Cannot build a file: base URL", e);
        }
    }

    /** Minimal applet stub: only the browser values {@code Main} reads matter. */
    private static final class LocalStub implements AppletStub {
        private final URL base;

        LocalStub(URL base) {
            this.base = base;
        }

        @Override
        public boolean isActive() {
            return true;
        }

        @Override
        public URL getDocumentBase() {
            return base;
        }

        @Override
        public URL getCodeBase() {
            return base;
        }

        @Override
        public AppletContext getAppletContext() {
            return null;
        }

        @Override
        public String getParameter(String name) {
            return "productcode".equals(name) ? PRODUCT_CODE : null;
        }

        @Override
        public void appletResize(int width, int height) {
            // The game keeps its fixed 640x480 surface; the panel scales it.
        }
    }

    /** Scaled drawing surface and the AWT-to-WT input bridge. */
    private static final class GamePanel extends JPanel {
        private final Backend backend;
        private double scale = 1.0;
        private int offsetX, offsetY;

        GamePanel(Backend backend) {
            this.backend = backend;
            setPreferredSize(new Dimension(BASE_WIDTH, BASE_HEIGHT));
            setBackground(Color.BLACK);
            setFocusable(true);
            addKeyListener(new KeyAdapter() {
                @Override
                public void keyPressed(KeyEvent e) {
                    backend.fireKey(e.getKeyCode(), true);
                }

                @Override
                public void keyReleased(KeyEvent e) {
                    backend.fireKey(e.getKeyCode(), false);
                }
            });
            addMouseListener(new MouseAdapter() {
                @Override
                public void mousePressed(MouseEvent e) {
                    requestFocusInWindow();
                    backend.fireMouse(gameX(e.getX()), gameY(e.getY()), buttonState(e));
                }

                @Override
                public void mouseReleased(MouseEvent e) {
                    backend.fireMouse(gameX(e.getX()), gameY(e.getY()), buttonState(e));
                }
            });
            addMouseMotionListener(new MouseMotionAdapter() {
                @Override
                public void mouseDragged(MouseEvent e) {
                    backend.fireMouse(gameX(e.getX()), gameY(e.getY()), buttonState(e));
                }

                @Override
                public void mouseMoved(MouseEvent e) {
                    backend.fireMouse(gameX(e.getX()), gameY(e.getY()), buttonState(e));
                }
            });
        }

        private void updateScale() {
            int w = getWidth();
            int h = getHeight();
            if (w <= 0 || h <= 0) {
                return;
            }
            scale = Math.min(w / (double) BASE_WIDTH, h / (double) BASE_HEIGHT);
            offsetX = (int) Math.round((w - BASE_WIDTH * scale) / 2.0);
            offsetY = (int) Math.round((h - BASE_HEIGHT * scale) / 2.0);
        }

        private int gameX(int x) {
            return (int) Math.round((x - offsetX) / scale);
        }

        private int gameY(int y) {
            return (int) Math.round((y - offsetY) / scale);
        }

        /**
         * WT button state: 1 = left, 2 = right, 3 = both. AWT does not include
         * the released button in {@code getModifiersEx()} on mouseReleased,
         * which is exactly the "button up" transition the game's button
         * widgets look for.
         */
        private static int buttonState(MouseEvent e) {
            int modifiers = e.getModifiersEx();
            int state = 0;
            if ((modifiers & MouseEvent.BUTTON1_DOWN_MASK) != 0) {
                state |= 1;
            }
            if ((modifiers & MouseEvent.BUTTON3_DOWN_MASK) != 0) {
                state |= 2;
            }
            return state;
        }

        @Override
        protected void paintComponent(Graphics g) {
            super.paintComponent(g);
            updateScale();
            Graphics2D g2 = (Graphics2D) g.create();
            g2.translate(offsetX, offsetY);
            g2.scale(scale, scale);
            g2.setRenderingHint(RenderingHints.KEY_INTERPOLATION,
                    Math.abs(scale - 1.0) < 0.01
                            ? RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR
                            : RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            backend.paint(g2);
            g2.dispose();
        }
    }
}
