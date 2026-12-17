package pigpen.host;

import wildtangent.webdriver.WTEvent;
import wildtangent.webdriver.WTObject;

/**
 * Immutable snapshot of one WildTangent input/render event.
 *
 * <p>All immutable event data is captured in the constructor; the mutable
 * bookkeeping fields of the original driver interface (id, exception data,
 * type, done flag) are intentionally left at zero/no-op. The WT callbacks the
 * game actually uses are {@code getKey}, {@code getKeyState}, {@code getX},
 * {@code getY}, {@code getButtonState}, {@code getInterval} and
 * {@code getCamera} (see {@code Main}).
 */
public final class BackendEvent implements WTEvent {
    private final Backend backend;
    private final int key;
    private final int keyState;
    private final int x;
    private final int y;
    private final int buttonState;
    private final int interval;
    private final CameraState camera;

    public BackendEvent(Backend backend, int key, int keyState,
                        int x, int y, int buttonState, int interval) {
        this.backend = backend;
        this.key = key;
        this.keyState = keyState;
        this.x = x;
        this.y = y;
        this.buttonState = buttonState;
        this.interval = interval;
        this.camera = backend.cameraStateAt(x, y);
    }

    @Override
    public int getId() {
        return 0;
    }

    @Override
    public int getExceptionData() {
        return 0;
    }

    @Override
    public int getExceptionType() {
        return 0;
    }

    @Override
    public void eventDone() {
        // Nothing to release: this event owns no driver resources.
    }

    @Override
    public int getWTX() {
        return x;
    }

    @Override
    public int getWTY() {
        return y;
    }

    @Override
    public int getX() {
        // The original driver delivers mouse coordinates in the owning
        // camera's local space. UI widgets use (6,286), not screen (510,286).
        return camera == null ? x : x - camera.viewX;
    }

    @Override
    public int getY() {
        return camera == null ? y : y - camera.viewY;
    }

    @Override
    public int getButtonState() {
        return buttonState;
    }

    @Override
    public int getTime() {
        return 0;
    }

    @Override
    public int getKey() {
        return key;
    }

    @Override
    public int getKeyState() {
        return keyState;
    }

    @Override
    public int getInterval() {
        return interval;
    }

    @Override
    public int getType() {
        return 0;
    }

    @Override
    public WTObject getCamera() {
        return camera == null ? null : (WTObject) camera.proxy;
    }

    @Override
    public WTObject getStage() {
        return backend.stage();
    }

    @Override
    public WTObject getObject() {
        return null;
    }
}
