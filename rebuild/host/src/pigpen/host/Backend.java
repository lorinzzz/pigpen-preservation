package pigpen.host;

import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.lang.reflect.Method;
import java.nio.file.Path;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import wildtangent.webdriver.WT;
import wildtangent.webdriver.WTAudioClip;
import wildtangent.webdriver.WTBitmap;
import wildtangent.webdriver.WTCamera;
import wildtangent.webdriver.WTContainer;
import wildtangent.webdriver.WTDrop;
import wildtangent.webdriver.WTEvent;
import wildtangent.webdriver.WTEventCallback;
import wildtangent.webdriver.WTFile;
import wildtangent.webdriver.WTGroup;
import wildtangent.webdriver.WTLight;
import wildtangent.webdriver.WTModel;
import wildtangent.webdriver.WTObject;
import wildtangent.webdriver.WTOrientation3D;
import wildtangent.webdriver.WTStage;
import wildtangent.webdriver.WTSysInfo;
import wildtangent.webdriver.WTVector3D;
import wildtangent.webdriver.WTVisualizer;

/**
 * Standalone 2D implementation of the WildTangent WebDriver interface.
 * The original game classes call this proxy; no native DLL or browser is used.
 */
public final class Backend {
    private int paintCount;
    private long statStart;
    private static Backend current;

    public static Backend current() { return current; }

    final Assets assets;
    final StageState stageState = new StageState();
    final Scene3D scene = new Scene3D();
    private final Map<Object, BitmapState> bitmapStates = new IdentityHashMap<>();
    private final Map<Object, DropState> dropStates = new IdentityHashMap<>();
    private final Map<Object, CameraState> cameraStates = new IdentityHashMap<>();
    private final Map<Object, Model3D> modelStates = new IdentityHashMap<>();
    private final Map<Object, Container3D> containerStates = new IdentityHashMap<>();

    private final WT wt;
    private final WTStage stage;
    private JPanel panel;
    private WTEventCallback onKeyboard;
    private WTEventCallback onMouse;
    private WTEventCallback onRender;
    private WTEventCallback onException;
    private boolean notifyKeyboard;
    private boolean notifyRender;
    private int notifyMouse;
    private Timer timer;
    private java.util.function.Consumer<Boolean> fullScreenHandler;

    void setFullScreenHandler(java.util.function.Consumer<Boolean> handler) {
        this.fullScreenHandler = handler;
    }
    private long lastTick;
    private boolean started;
    private boolean disposed;

    public Backend(Path assetRoot) {
        current = this;
        this.assets = new Assets(assetRoot);
        Render3D.setAssets(this.assets);
        this.stage = (WTStage) ProxySupport.proxy(WTStage.class, new StageHandler());
        this.stageState.proxy = this.stage;
        this.wt = (WT) ProxySupport.proxy(WT.class, new MainHandler());
    }

    public WT wt() { return wt; }
    public WTStage stage() { return stage; }
    public Assets assets() { return assets; }

    /** Test/diagnostic: live object counts for a level or restart soak. */
    String debugCounts() {
        return "bitmap=" + bitmapStates.size() + " model=" + modelStates.size()
                + " container=" + containerStates.size() + " drop=" + dropStates.size();
    }

    public void setPanel(JPanel p) { this.panel = p; }

    public void paint(Graphics2D g) {
        if (Boolean.getBoolean("pigpen.stats")) {
            paintCount++;
            long now = System.nanoTime();
            if (statStart == 0) statStart = now;
            else if (now - statStart >= 1_000_000_000L) {
                System.out.println("paint fps=" + paintCount);
                paintCount = 0;
                statStart = now;
            }
        }
        if (scene.hasVisibleModel()) {
            RenderSupport.paintBackground(g, stageState);
            Render3D.render(g, scene);
            RenderSupport.paintDrops(g, stageState);
        } else {
            RenderSupport.paint(g, stageState);
        }
    }

    public void repaint() {
        if (panel != null) panel.repaint();
    }

    public void fireKey(int keyCode, boolean down) {
        if (!javax.swing.SwingUtilities.isEventDispatchThread()) {
            javax.swing.SwingUtilities.invokeLater(() -> fireKey(keyCode, down));
            return;
        }
        if (!notifyKeyboard || onKeyboard == null) return;
        onKeyboard.onKeyboardEvent(new BackendEvent(this, keyCode, down ? 1 : 0, 0, 0, 0, 0));
    }

    public void fireMouse(int x, int y, int buttonState) {
        if (!javax.swing.SwingUtilities.isEventDispatchThread()) {
            javax.swing.SwingUtilities.invokeLater(() -> fireMouse(x, y, buttonState));
            return;
        }
        if (notifyMouse == 0 || onMouse == null) return;
        onMouse.onMouseEvent(new BackendEvent(this, 0, 0, x, y, buttonState, 0));
    }

    CameraState cameraStateAt(int x, int y) {
        for (CameraState c : stageState.cameras) {
            if (x >= c.viewX && x < c.viewX + c.viewW
                && y >= c.viewY && y < c.viewY + c.viewH) {
                return c;
            }
        }
        return stageState.cameras.isEmpty() ? null : stageState.cameras.get(0);
    }

    public WTObject cameraAt(int x, int y) {
        CameraState c = cameraStateAt(x, y);
        return c == null ? null : (WTObject) c.proxy;
    }

    WTBitmap newBitmap(BufferedImage image, String name) {
        BitmapState state = new BitmapState(name, image);
        WTBitmap proxy = (WTBitmap) ProxySupport.proxy(WTBitmap.class, new BitmapHandler(state));
        state.proxy = proxy;
        bitmapStates.put(proxy, state);
        return proxy;
    }

    BitmapState bitmapState(Object bitmap) {
        return bitmap == null ? null : bitmapStates.get(bitmap);
    }

    WTCamera newCamera(String name) {
        CameraState state = new CameraState(name);
        WTCamera proxy = (WTCamera) ProxySupport.proxy(WTCamera.class, new CameraHandler(state));
        state.proxy = proxy;
        cameraStates.put(proxy, state);
        stageState.cameras.add(state);
        if (scene.camera == null) scene.camera = state;
        return proxy;
    }

    CameraState cameraState(Object camera) {
        return camera == null ? null : cameraStates.get(camera);
    }

    WTDrop newDrop(CameraState camera, WTBitmap bitmap, boolean front) {
        DropState state = new DropState(camera, bitmapState(bitmap), front);
        WTDrop proxy = (WTDrop) ProxySupport.proxy(WTDrop.class, new DropHandler(state));
        state.proxy = proxy;
        dropStates.put(proxy, state);
        if (camera != null) {
            (front ? camera.frontDrops : camera.drops).add(state);
        }
        return proxy;
    }

    DropState dropState(Object drop) {
        return drop == null ? null : dropStates.get(drop);
    }

    Container3D newContainer(Class<?> type) {
        Container3D state = new Container3D("");
        Handler handler = new ContainerHandler(state);
        Object proxy = ProxySupport.proxy(type, handler);
        state.proxy = proxy;
        containerStates.put(proxy, state);
        return state;
    }

    Model3D newModel(MeshData mesh) {
        Model3D state = new Model3D(mesh);
        WTModel proxy = (WTModel) ProxySupport.proxy(WTModel.class, new ModelHandler(state));
        state.proxy = proxy;
        modelStates.put(proxy, state);
        return state;
    }

    Model3D newPlane(float w, float h) {
        Model3D state = newModel(MeshData.plane(w, h));
        // The food overlay is a decal on the maze floor; without a bias it
        // z-fights with the floor texture and appears as black speckle.
        state.zBias = 0.05f;
        return state;
    }

    Light3D newLight() {
        Light3D state = new Light3D("");
        Object proxy = ProxySupport.proxy(WTLight.class, new LightHandler(state));
        state.proxy = proxy;
        containerStates.put(proxy, state);
        return state;
    }

    Container3D containerState(Object object) {
        return object == null ? null : containerStates.get(object);
    }

    /** Forgets states for a container the game removed and will not reuse. */
    void release(Container3D container) {
        if (container == null) return;
        for (Object child : container.attached) {
            if (child instanceof Model3D model) {
                if (model.proxy != null) modelStates.remove(model.proxy);
            } else if (child instanceof Container3D nested) {
                release(nested);
            }
        }
        if (container.proxy != null) containerStates.remove(container.proxy);
    }

    /** Drops models that were created but never attached (e.g. centipede spares). */
    void pruneUnattached() {
        java.util.Set<Container3D> containers = java.util.Collections.newSetFromMap(
            new java.util.IdentityHashMap<>());
        java.util.Set<Model3D> models = java.util.Collections.newSetFromMap(
            new java.util.IdentityHashMap<>());
        for (Container3D object : scene.objects) collectLive(object, containers, models);
        long now = System.nanoTime();
        modelStates.values().removeIf(model -> !models.contains(model)
            && now - model.createdNanos > 500_000_000L);
    }

    private void collectLive(Container3D container, java.util.Set<Container3D> containers,
                             java.util.Set<Model3D> models) {
        if (container == null || !containers.add(container)) return;
        for (Object child : container.attached) {
            if (child instanceof Model3D model) {
                models.add(model);
            } else if (child instanceof Container3D nested) {
                collectLive(nested, containers, models);
            }
        }
    }

    Model3D modelState(Object object) {
        return object == null ? null : modelStates.get(object);
    }

    WTVector3D vector(float x, float y, float z) { return Stubs.vector(x, y, z); }
    WTOrientation3D orientation(float x, float y, float z, float angle) {
        return Stubs.orientation(x, y, z, angle);
    }

    void startTimer() {
        if (started || disposed) return;
        started = true;
        lastTick = System.nanoTime();
        timer = new Timer(16, e -> {
            long now = System.nanoTime();
            int interval = (int) Math.max(0, Math.min(150, (now - lastTick) / 1_000_000L));
            lastTick = now;
            if (notifyRender && onRender != null) {
                onRender.onRenderEvent(new BackendEvent(this, 0, 0, 0, 0, 0, interval));
            }
            repaint();
        });
        timer.start();
    }

    void stopTimer() {
        started = false;
        if (timer != null) {
            timer.stop();
            timer = null;
        }
    }

    public void dispose() {
        disposed = true;
        stopTimer();
        AudioClipBackend.closeAll();
        if (panel != null) SwingUtilities.invokeLater(panel::requestFocusInWindow);
    }

    private final class MainHandler implements Handler {
        @Override public Object invoke(Object proxy, Method m, Object[] a) throws Throwable {
            switch (m.getName()) {
                case "createStage": return stage;
                case "createBitmap": {
                    String name = ProxySupport.s(a, 0);
                    int r = a.length > 1 ? ProxySupport.i(a, 1) : -1;
                    int g = a.length > 2 ? ProxySupport.i(a, 2) : -1;
                    int b = a.length > 3 ? ProxySupport.i(a, 3) : -1;
                    return newBitmap(assets.load(name, r, g, b), name);
                }
                case "createBlankBitmap": {
                    int w = ProxySupport.i(a, 0);
                    int h = ProxySupport.i(a, 1);
                    return newBitmap(assets.blank(w, h), "blank:" + w + "x" + h);
                }
                case "createAudioClip": {
                    WTAudioClip clip = AudioClipBackend.load(assets, ProxySupport.s(a, 0));
                    return clip != null ? clip : Stubs.audio();
                }
                case "readFile": return Stubs.file();
                case "createModel": {
                    Model3D model = newModel(MeshData.load(assets, ProxySupport.s(a, 0)));
                    return model.proxy;
                }
                case "createPlane":
                    return newPlane(ProxySupport.f(a, 0), ProxySupport.f(a, 1)).proxy;
                case "createBox":
                case "createCylinder":
                case "createSphere":
                case "createCone":
                case "createLine":
                case "createPatch":
                    return newModel(MeshData.plane(1f, 1f)).proxy;
                case "createContainer": return newContainer(WTContainer.class).proxy;
                case "createGroup": return newContainer(WTGroup.class).proxy;
                case "createLight": return newLight().proxy;
                case "createAudioVisualizer": return Stubs.visualizer();
                case "getWidth": return 640;
                case "getHeight": return 480;
                case "getInitStatus": {
                    // 2=false advertises 3D so the game boots in 3D like the
                    // original. 3/7/8 stay clear (ADPCM audio, no warnings).
                    return false;
                }
                case "getIsUsable": return true;
                case "getVersion": return "1.2.5.0";
                case "getFilesPath": return assets.root().toString();
                case "checkVersion": return 0;
                case "setOnKeyboardEvent": onKeyboard = (WTEventCallback) a[0]; return null;
                case "setOnMouseEvent": onMouse = (WTEventCallback) a[0]; return null;
                case "setOnRenderEvent": onRender = (WTEventCallback) a[0]; return null;
                case "setOnExceptionEvent": onException = (WTEventCallback) a[0]; return null;
                case "setNotifyKeyboardEvent": notifyKeyboard = (Boolean) a[0]; return null;
                case "getNotifyKeyboardEvent": return notifyKeyboard;
                case "setNotifyMouseEvent": notifyMouse = ProxySupport.i(a, 0); return null;
                case "getNotifyMouseEvent": return notifyMouse;
                case "setNotifyRenderEvent": notifyRender = (Boolean) a[0]; return null;
                case "getNotifyRenderEvent": return notifyRender;
                case "start": startTimer(); return null;
                case "stop": stopTimer(); return null;
                case "shutdown": stopTimer(); return null;
                case "exec": repaint(); return null;
                case "sleep": Thread.sleep(ProxySupport.i(a, 0)); return null;
                case "focus":
                    if (panel != null) SwingUtilities.invokeLater(panel::requestFocusInWindow);
                    return null;
                case "getPerformanceInfo": return Stubs.sysInfo();
                case "getEvent":
                case "getRenderEvent": return new BackendEvent(Backend.this, 0, 0, 0, 0, 0, 0);
                case "setResolution": {
                    if (fullScreenHandler != null) {
                        fullScreenHandler.accept(Boolean.TRUE);
                    }
                    return Boolean.TRUE;
                }
                case "restoreResolution":
                    if (fullScreenHandler != null) {
                        fullScreenHandler.accept(Boolean.FALSE);
                    }
                    return null;
                case "setLeftHanded":
                case "setUseHAL":
                case "setHWND":
                case "setClientRect":
                case "setClipRect":
                case "setMousePosition":
                case "setMouseCursorState":
                case "setMaxFramesPerSecond":
                case "setErrorHandling":
                case "setMaxDownloads":
                case "overrideExceptionEvent":
                case "setNotifyExceptionEvent":
                    return ProxySupport.defaultValue(m.getReturnType());
                case "getMaxFramesPerSecond": return 60;
                case "getErrorHandling": return 0;
                case "getMaxDownloads": return 0;
                case "getNotifyExceptionEvent": return false;
                default: return ProxySupport.defaultValue(m.getReturnType());
            }
        }
    }

    private final class BitmapHandler implements Handler {
        private final BitmapState state;
        BitmapHandler(BitmapState state) { this.state = state; }

        @Override public Object invoke(Object proxy, Method m, Object[] a) throws Throwable {
            switch (m.getName()) {
                case "getWidth": return state.width();
                case "getHeight": return state.height();
                case "isLoaded":
                case "getIsLoaded": return true;
                case "setColorKey":
                    BitmapOps.applyColorKey(state, ProxySupport.i(a, 0), ProxySupport.i(a, 1), ProxySupport.i(a, 2));
                    return null;
                case "unsetColorKey": BitmapOps.clearColorKey(state); return null;
                case "setColor":
                    BitmapOps.fill(state, ProxySupport.i(a, 0), ProxySupport.i(a, 1), ProxySupport.i(a, 2));
                    return null;
                case "setDrawColor":
                    state.drawR = ProxySupport.i(a, 0);
                    state.drawG = ProxySupport.i(a, 1);
                    state.drawB = ProxySupport.i(a, 2);
                    return null;
                case "setTextColor":
                    state.textR = ProxySupport.i(a, 0);
                    state.textG = ProxySupport.i(a, 1);
                    state.textB = ProxySupport.i(a, 2);
                    return null;
                case "setTextBkColor":
                    state.textBkR = ProxySupport.i(a, 0);
                    state.textBkG = ProxySupport.i(a, 1);
                    state.textBkB = ProxySupport.i(a, 2);
                    return null;
                case "setTextFace": state.textFace = ProxySupport.s(a, 0); return null;
                case "setTextHeight": state.textHeight = ProxySupport.i(a, 0); return null;
                case "drawFillRect":
                    BitmapOps.fillRect(state, ProxySupport.i(a, 0), ProxySupport.i(a, 1),
                        ProxySupport.i(a, 2), ProxySupport.i(a, 3), state.drawR, state.drawG, state.drawB);
                    return null;
                case "drawText": BitmapOps.drawText(state, ProxySupport.i(a, 0), ProxySupport.i(a, 1), ProxySupport.s(a, 2)); return null;
                case "drawLine":
                    BitmapOps.drawLine(state, ProxySupport.i(a, 0), ProxySupport.i(a, 1),
                        ProxySupport.i(a, 2), ProxySupport.i(a, 3));
                    return null;
                case "drawPixel": BitmapOps.drawPixel(state, ProxySupport.i(a, 0), ProxySupport.i(a, 1)); return null;
                case "copyRect": copyRect(a); return null;
                case "copyRectFromIntArray": BitmapOps.fromIntArray(state, (int[]) a[0]); return null;
                case "destroy":
                    bitmapStates.remove(state.proxy);
                    Render3D.forget(state);
                    state.image = null;
                    state.original = null;
                    return null;
                case "getName": return state.name;
                case "setName": return null;
                default: return ProxySupport.defaultValue(m.getReturnType());
            }
        }

        private void copyRect(Object[] a) {
            BitmapState src = bitmapState(ProxySupport.o(a, 0));
            if (src == null) return;
            int count = a.length - 1;
            if (count >= 9) {
                BitmapOps.copyRect(state, src, ProxySupport.i(a, 1), ProxySupport.i(a, 2),
                    ProxySupport.i(a, 3), ProxySupport.i(a, 4), ProxySupport.i(a, 5),
                    ProxySupport.i(a, 6), ProxySupport.i(a, 7), ProxySupport.i(a, 8), ProxySupport.i(a, 9));
            } else if (count == 8) {
                BitmapOps.copyRect(state, src, 0, ProxySupport.i(a, 1), ProxySupport.i(a, 2),
                    ProxySupport.i(a, 3), ProxySupport.i(a, 4), ProxySupport.i(a, 5),
                    ProxySupport.i(a, 6), ProxySupport.i(a, 7), ProxySupport.i(a, 8));
            } else if (count == 2) {
                BitmapOps.copyRect(state, src, 0, 0, 0, src.width(), src.height(),
                    ProxySupport.i(a, 1), ProxySupport.i(a, 2), src.width(), src.height());
            } else {
                BitmapOps.copyRect(state, src, 0, 0, 0, src.width(), src.height(), 0, 0, src.width(), src.height());
            }
        }
    }

    private final class DropHandler implements Handler {
        private final DropState state;
        DropHandler(DropState state) { this.state = state; }

        @Override public Object invoke(Object proxy, Method m, Object[] a) throws Throwable {
            switch (m.getName()) {
                case "setPosition": state.x = ProxySupport.i(a, 0); state.y = ProxySupport.i(a, 1); return null;
                case "getX": return state.x;
                case "getY": return state.y;
                case "setSize": state.w = ProxySupport.i(a, 0); state.h = ProxySupport.i(a, 1); return null;
                case "getWidth": return state.width();
                case "getHeight": return state.height();
                case "getBitmapWidth": return state.bitmap == null ? 0 : state.bitmap.width();
                case "getBitmapHeight": return state.bitmap == null ? 0 : state.bitmap.height();
                case "setVisible": state.visible = (Boolean) a[0]; return null;
                case "getVisible": return state.visible;
                case "setRotate": state.rotation = ProxySupport.i(a, 0); return null;
                case "bringToFront": {
                    List<DropState> list = state.front
                        ? state.camera.frontDrops : state.camera.drops;
                    list.remove(state);
                    list.add(state);
                    return null;
                }
                case "sendToBack": {
                    List<DropState> list = state.front
                        ? state.camera.frontDrops : state.camera.drops;
                    list.remove(state);
                    list.add(0, state);
                    return null;
                }
                case "setZOrder": return null;
                case "attach":
                    state.bitmap = bitmapState(ProxySupport.o(a, 0));
                    if (state.bitmap != null) {
                        state.w = state.bitmap.width();
                        state.h = state.bitmap.height();
                    }
                    return null;
                case "detach":
                    state.camera.remove(state);
                    return null;
                case "getBitmap": return state.bitmap == null ? null : state.bitmap.proxy;
                case "addDrop": {
                    DropState child = new DropState(state.camera,
                        bitmapState(ProxySupport.o(a, 0)), state.front);
                    child.proxy = ProxySupport.proxy(WTDrop.class, new DropHandler(child));
                    dropStates.put(child.proxy, child);
                    state.children.add(child);
                    return child.proxy;
                }
                case "removeDrop": {
                    DropState child = dropState(ProxySupport.o(a, 0));
                    if (child != null) state.children.remove(child);
                    return null;
                }
                case "getDrop": return ProxySupport.i(a, 0) < state.children.size()
                    ? state.children.get(ProxySupport.i(a, 0)).proxy : null;
                case "getDropCount": return state.children.size();
                case "getName": return "";
                case "duplicate": return state.proxy;
                default: return ProxySupport.defaultValue(m.getReturnType());
            }
        }
    }

    private final class CameraHandler implements Handler {
        private final CameraState state;
        CameraHandler(CameraState state) { this.state = state; }

        @Override public Object invoke(Object proxy, Method m, Object[] a) throws Throwable {
            switch (m.getName()) {
                case "addDrop": {
                    boolean front = a.length > 1 && (Boolean) a[1];
                    return newDrop(state, (WTBitmap) a[0], front);
                }
                case "removeDrop": {
                    // Sprite.Destructor calls removeDrop without detach. Actors
                    // live in frontDrops; removing only drops leaves stale
                    // chickens/horses clipping into the maze.
                    DropState drop = dropState(ProxySupport.o(a, 0));
                    state.remove(drop);
                    if (drop != null) dropStates.remove(drop.proxy);
                    return null;
                }
                case "getDrop": return ProxySupport.i(a, 0) < state.drops.size()
                    ? state.drops.get(ProxySupport.i(a, 0)).proxy : null;
                case "getDropCount": return state.drops.size();
                case "setViewRect":
                    state.viewX = ProxySupport.i(a, 0);
                    state.viewY = ProxySupport.i(a, 1);
                    state.viewW = ProxySupport.i(a, 2);
                    state.viewH = ProxySupport.i(a, 3);
                    return null;
                case "suspend": state.suspended = true; return 0;
                case "resume": state.suspended = false; return 0;
                case "setName":
                    state.name = ProxySupport.s(a, 0);
                    state.container.name = state.name;
                    return null;
                case "getName": return state.name;
                case "setAbsolutePosition":
                case "setPosition":
                    state.ax = ProxySupport.f(a, 0);
                    state.ay = ProxySupport.f(a, 1);
                    state.az = ProxySupport.f(a, 2);
                    state.container.position = new Vec3(state.ax, state.ay, state.az);
                    return null;
                case "moveBy":
                    state.container.position.x += ProxySupport.f(a, 0);
                    state.container.position.y += ProxySupport.f(a, 1);
                    state.container.position.z += ProxySupport.f(a, 2);
                    return null;
                case "getAbsolutePosition":
                case "getPosition": return vector(state.container.position.x,
                    state.container.position.y, state.container.position.z);
                case "setOrientationVector":
                    state.container.setOrientationVector(
                        ProxySupport.f(a, 0), ProxySupport.f(a, 1), ProxySupport.f(a, 2),
                        ProxySupport.f(a, 3), ProxySupport.f(a, 4), ProxySupport.f(a, 5));
                    return null;
                case "setOrientation":
                    state.container.setOrientation(
                        ProxySupport.f(a, 0), ProxySupport.f(a, 1),
                        ProxySupport.f(a, 2), ProxySupport.f(a, 3));
                    return null;
                case "setAbsoluteOrientation":
                    state.container.setOrientationVector(
                        ProxySupport.f(a, 0), ProxySupport.f(a, 1), ProxySupport.f(a, 2),
                        ProxySupport.f(a, 3), ProxySupport.f(a, 4), ProxySupport.f(a, 5));
                    return null;
                case "setRotation":
                    state.container.setRotation(
                        ProxySupport.f(a, 0), ProxySupport.f(a, 1),
                        ProxySupport.f(a, 2), ProxySupport.f(a, 3));
                    return null;
                case "setScale":
                case "setAbsoluteScale":
                    if (a.length >= 3) state.container.scale = new Vec3(
                        ProxySupport.f(a, 0), ProxySupport.f(a, 1), ProxySupport.f(a, 2));
                    else {
                        float s = ProxySupport.f(a, 0);
                        state.container.scale = new Vec3(s, s, s);
                    }
                    return null;
                case "setVisible": state.container.visible = (Boolean) a[0]; return null;
                case "getVisible": return state.container.visible;
                case "setLookAt":
                    state.lookAt = containerState(ProxySupport.o(a, 0));
                    return null;
                case "unsetLookAt": state.lookAt = null; return null;
                case "getLookAt": return state.lookAt == null ? null : state.lookAt.proxy;
                case "setFieldOfView": state.fov = ProxySupport.f(a, 0); return null;
                case "getOrientationVector":
                case "getOrientationUp": {
                    Vec3 v = Mat4.transformVector(state.container.rotation,
                        "getOrientationUp".equals(m.getName()) ? new Vec3(0, 1, 0) : new Vec3(0, 0, 1));
                    return vector(v.x, v.y, v.z);
                }
                case "getOrientation": return orientation(0f, 1f, 0f, 0f);
                case "attach": {
                    Object child = modelState(ProxySupport.o(a, 0));
                    if (child == null) child = containerState(ProxySupport.o(a, 0));
                    state.container.attach(child);
                    return null;
                }
                case "detach": state.container.detach(); return null;
                case "isValid":
                case "getIsValid":
                case "isLoaded":
                case "getIsLoaded": return true;
                case "duplicate": return state.proxy;
                default: return ProxySupport.defaultValue(m.getReturnType());
            }
        }
    }

    private final class ContainerHandler implements Handler {
        final Container3D state;
        ContainerHandler(Container3D state) { this.state = state; }

        @Override public Object invoke(Object proxy, Method m, Object[] a) {
            switch (m.getName()) {
                case "setAbsolutePosition":
                case "setPosition":
                    state.position = new Vec3(ProxySupport.f(a, 0),
                        ProxySupport.f(a, 1), ProxySupport.f(a, 2));
                    return null;
                case "moveBy":
                    state.position = state.position.add(new Vec3(
                        ProxySupport.f(a, 0), ProxySupport.f(a, 1), ProxySupport.f(a, 2)));
                    return null;
                case "getAbsolutePosition":
                case "getPosition": return vector(state.position.x, state.position.y, state.position.z);
                case "setOrientationVector":
                case "setAbsoluteOrientation":
                    state.setOrientationVector(
                        ProxySupport.f(a, 0), ProxySupport.f(a, 1), ProxySupport.f(a, 2),
                        ProxySupport.f(a, 3), ProxySupport.f(a, 4), ProxySupport.f(a, 5));
                    return null;
                case "setOrientation":
                    state.setOrientation(ProxySupport.f(a, 0), ProxySupport.f(a, 1),
                        ProxySupport.f(a, 2), ProxySupport.f(a, 3));
                    return null;
                case "setRotation":
                    state.setRotation(ProxySupport.f(a, 0), ProxySupport.f(a, 1),
                        ProxySupport.f(a, 2), ProxySupport.f(a, 3));
                    return null;
                case "setScale":
                case "setAbsoluteScale":
                    if (a.length >= 3) state.scale = new Vec3(
                        ProxySupport.f(a, 0), ProxySupport.f(a, 1), ProxySupport.f(a, 2));
                    else {
                        float s = ProxySupport.f(a, 0);
                        state.scale = new Vec3(s, s, s);
                    }
                    return null;
                case "setVisible": state.visible = (Boolean) a[0]; return null;
                case "getVisible": return state.visible;
                case "attach": {
                    Object child = modelState(ProxySupport.o(a, 0));
                    if (child == null) child = containerState(ProxySupport.o(a, 0));
                    state.attach(child);
                    return null;
                }
                case "detach": state.detach(); return null;
                case "getAttached":
                    for (Object child : state.attached) {
                        if (child instanceof Model3D model) return model.proxy;
                        if (child instanceof Container3D c) return c.proxy;
                    }
                    return null;
                case "setLookAt": state.lookAt = containerState(ProxySupport.o(a, 0)); return null;
                case "unsetLookAt": state.lookAt = null; return null;
                case "getLookAt": return state.lookAt == null ? null : state.lookAt.proxy;
                case "getOrientationVector":
                case "getOrientationUp": {
                    Vec3 v = Mat4.transformVector(state.rotation,
                        "getOrientationUp".equals(m.getName()) ? new Vec3(0, 1, 0) : new Vec3(0, 0, 1));
                    return vector(v.x, v.y, v.z);
                }
                case "getOrientation": return orientation(0f, 1f, 0f, 0f);
                case "getName": return state.name;
                case "setName": state.name = ProxySupport.s(a, 0); return null;
                case "isValid":
                case "getIsValid":
                case "isLoaded":
                case "getIsLoaded": return true;
                case "duplicate": return state.proxy;
                default: return ProxySupport.defaultValue(m.getReturnType());
            }
        }
    }

    private final class ModelHandler implements Handler {
        final Model3D state;
        ModelHandler(Model3D state) { this.state = state; }

        @Override public Object invoke(Object proxy, Method m, Object[] a) {
            switch (m.getName()) {
                case "setTexture": state.texture = bitmapState(ProxySupport.o(a, 0)); return null;
                case "removeTexture": state.texture = null; return null;
                case "destroy":
                    if (state.proxy != null) modelStates.remove(state.proxy);
                    state.visible = false;
                    return null;
                case "setAbsoluteScale":
                case "setScale":
                    state.scale = a.length >= 3
                        ? Math.max(ProxySupport.f(a, 0), Math.max(ProxySupport.f(a, 1), ProxySupport.f(a, 2)))
                        : ProxySupport.f(a, 0);
                    return null;
                case "setMaterial":
                    // WT order: diffuse r,g,b, power, specular r,g,b.
                    state.materialTint = new float[] {
                        ProxySupport.i(a, 0) / 255f,
                        ProxySupport.i(a, 1) / 255f,
                        ProxySupport.i(a, 2) / 255f };
                    state.specularPower = a.length > 3 ? ProxySupport.f(a, 3) : 0f;
                    state.specular = new float[] {
                        a.length > 4 ? ProxySupport.i(a, 4) / 255f : 0f,
                        a.length > 5 ? ProxySupport.i(a, 5) / 255f : 0f,
                        a.length > 6 ? ProxySupport.i(a, 6) / 255f : 0f };
                    return null;
                case "setOpacity": state.opacity = ProxySupport.i(a, 0); return null;
                case "playDxAnimation":
                    // WebDriver: start time, stop time, loop (seconds).
                    state.animating = true;
                    state.animStart = a.length > 0 ? ProxySupport.f(a, 0) : 0f;
                    state.animStop = a.length > 1 ? ProxySupport.f(a, 1) : state.animStart + 1f;
                    state.animTime = state.animStart;
                    state.animLength = Math.max(0.001f, state.animStop - state.animStart);
                    state.animSpeed = 1f;
                    state.animLoop = a.length > 2 && Boolean.TRUE.equals(a[2]);
                    return null;
                case "stopDxAnimation":
                    state.animating = false;
                    return null;
                case "isDxAnimationPlaying":
                    return state.animating;
                case "getDxAnimationLength":
                    return state.animLength;
                case "getDxAnimationRate":
                    return Math.round(state.animSpeed * 1000f);
                case "setDxAnimationRate":
                    if (a.length > 0) state.animSpeed = ProxySupport.f(a, 0) / 1000f;
                    return null;
                case "setDxAnimationTime":
                    if (a.length > 0) state.animTime = ProxySupport.f(a, 0);
                    return null;
                case "getVertex": return vector(0f, 0f, 0f);
                case "hasDxAnimations": return 1;
                case "getName": return state.mesh == null ? "Model" : "Model";
                case "isValid":
                case "getIsValid":
                case "isLoaded":
                case "getIsLoaded": return true;
                case "duplicate": return state.proxy;
                default: return ProxySupport.defaultValue(m.getReturnType());
            }
        }
    }

    private final class LightHandler implements Handler {
        final Light3D state;
        final ContainerHandler base;
        LightHandler(Light3D state) {
            this.state = state;
            this.base = new ContainerHandler(state);
        }

        @Override public Object invoke(Object proxy, Method m, Object[] a) {
            switch (m.getName()) {
                case "setColor":
                    state.color = new Vec3(ProxySupport.i(a, 0) / 255f,
                        ProxySupport.i(a, 1) / 255f, ProxySupport.i(a, 2) / 255f);
                    return null;
                case "setRange": state.range = ProxySupport.f(a, 0); return null;
                case "getRange": return state.range;
                default: return base.invoke(proxy, m, a);
            }
        }
    }

    private final class StageHandler implements Handler {
        @Override public Object invoke(Object proxy, Method m, Object[] a) {
            switch (m.getName()) {
                case "createCamera": return newCamera("Camera");
                case "addObject": {
                    Container3D object = containerState(ProxySupport.o(a, 0));
                    scene.addObject(object);
                    return null;
                }
                case "removeObject": {
                    Container3D object = containerState(ProxySupport.o(a, 0));
                    boolean mazeRemoved = false;
                    if (object != null) {
                        for (Object child : object.attached) {
                            if (child instanceof Model3D model && model.texture != null
                                    && model.texture.name.startsWith("Mazes/")) {
                                mazeRemoved = true;
                                break;
                            }
                        }
                    }
                    scene.removeObject(object);
                    release(object);
                    if (mazeRemoved) pruneUnattached();
                    return null;
                }
                case "setBGColor":
                    stageState.bgR = ProxySupport.i(a, 0);
                    stageState.bgG = ProxySupport.i(a, 1);
                    stageState.bgB = ProxySupport.i(a, 2);
                    return null;
                case "getName": return "Stage";
                case "isValid":
                case "getIsValid":
                case "isLoaded":
                case "getIsLoaded": return true;
                default: return ProxySupport.defaultValue(m.getReturnType());
            }
        }
    }
}
