package pigpen.host;

import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.List;

/** Plain state shared by the backend handlers and the 2D painter. */
final class BitmapState {
    final String name;
    BufferedImage original;
    BufferedImage image;
    /** Bumped whenever the pixels are drawn into; 3D textures cache by it. */
    int version;
    int keyR = -1, keyG = -1, keyB = -1;
    int drawR = 0, drawG = 0, drawB = 0;
    int textR = 255, textG = 255, textB = 255;
    int textBkR = 0, textBkG = 0, textBkB = 0;
    String textFace = "Dialog";
    int textHeight = 16;
    Object proxy;

    BitmapState(String name, BufferedImage image) {
        this.name = name;
        this.original = image;
        this.image = image;
    }

    int width() { return image.getWidth(); }
    int height() { return image.getHeight(); }
}

final class DropState {
    final CameraState camera;
    final boolean front;
    BitmapState bitmap;
    int x, y;
    int w, h;
    int rotation;
    boolean visible = true;
    final List<DropState> children = new ArrayList<>();
    Object proxy;

    DropState(CameraState camera, BitmapState bitmap, boolean front) {
        this.camera = camera;
        this.front = front;
        this.bitmap = bitmap;
        this.w = bitmap == null ? 0 : bitmap.width();
        this.h = bitmap == null ? 0 : bitmap.height();
    }

    int width() { return w > 0 ? w : (bitmap == null ? 0 : bitmap.width()); }
    int height() { return h > 0 ? h : (bitmap == null ? 0 : bitmap.height()); }
}

final class CameraState {
    String name;
    int viewX, viewY, viewW = 640, viewH = 480;
    boolean suspended;
    float ax, ay, az;
    float fov = 45;
    final Container3D container;
    Container3D lookAt;
    final List<DropState> drops = new ArrayList<>();
    /** Actors use addDrop(bitmap,true) and must draw over the maze art. */
    final List<DropState> frontDrops = new ArrayList<>();
    Object proxy;

    CameraState(String name) {
        this.name = name;
        this.container = new Container3D(name);
    }

    void remove(DropState drop) {
        if (drop == null) return;
        drops.remove(drop);
        frontDrops.remove(drop);
    }

}

final class StageState {
    final List<CameraState> cameras = new ArrayList<>();
    int bgR = 0, bgG = 0, bgB = 0;
    Object proxy;
}
