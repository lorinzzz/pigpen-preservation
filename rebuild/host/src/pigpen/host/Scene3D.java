package pigpen.host;

import java.util.ArrayList;
import java.util.List;

/** Minimal scene graph and matrix helpers for the PWT renderer. */
final class Vec3 {
    float x, y, z;
    Vec3() {}
    Vec3(float x, float y, float z) { this.x = x; this.y = y; this.z = z; }
    Vec3 copy() { return new Vec3(x, y, z); }
    Vec3 add(Vec3 o) { return new Vec3(x + o.x, y + o.y, z + o.z); }
    Vec3 sub(Vec3 o) { return new Vec3(x - o.x, y - o.y, z - o.z); }
    Vec3 mul(float s) { return new Vec3(x * s, y * s, z * s); }
    float dot(Vec3 o) { return x * o.x + y * o.y + z * o.z; }
    Vec3 cross(Vec3 o) {
        return new Vec3(y * o.z - z * o.y, z * o.x - x * o.z, x * o.y - y * o.x);
    }
    float length() { return (float) Math.sqrt(x * x + y * y + z * z); }
    Vec3 normalize() {
        float l = length();
        return l == 0 ? new Vec3(0, 0, 0) : new Vec3(x / l, y / l, z / l);
    }
}

final class Mat4 {
    final float[] m;
    Mat4() { m = new float[] { 1,0,0,0, 0,1,0,0, 0,0,1,0, 0,0,0,1 }; }
    Mat4(float[] m) { this.m = m; }

    static float[] identity() { return new Mat4().m; }

    static float[] multiply(float[] a, float[] b) {
        float[] r = new float[16];
        for (int row = 0; row < 4; row++) {
            for (int col = 0; col < 4; col++) {
                float v = 0;
                for (int k = 0; k < 4; k++) v += a[row * 4 + k] * b[k * 4 + col];
                r[row * 4 + col] = v;
            }
        }
        return r;
    }

    static float[] translation(float x, float y, float z) {
        return new float[] { 1,0,0,x, 0,1,0,y, 0,0,1,z, 0,0,0,1 };
    }

    static float[] scale(float x, float y, float z) {
        return new float[] { x,0,0,0, 0,y,0,0, 0,0,z,0, 0,0,0,1 };
    }

    static float[] axisAngle(float x, float y, float z, float degrees) {
        Vec3 axis = new Vec3(x, y, z).normalize();
        double a = Math.toRadians(degrees);
        float c = (float) Math.cos(a), s = (float) Math.sin(a), t = 1 - c;
        return new float[] {
            t*axis.x*axis.x + c,        t*axis.x*axis.y - s*axis.z, t*axis.x*axis.z + s*axis.y, 0,
            t*axis.x*axis.y + s*axis.z, t*axis.y*axis.y + c,        t*axis.y*axis.z - s*axis.x, 0,
            t*axis.x*axis.z - s*axis.y, t*axis.y*axis.z + s*axis.x, t*axis.z*axis.z + c,        0,
            0, 0, 0, 1
        };
    }

    static float[] basis(Vec3 up, Vec3 forward) {
        Vec3 f = forward.normalize();
        Vec3 u = up.normalize();
        Vec3 r = u.cross(f).normalize();
        if (r.length() == 0) r = new Vec3(1, 0, 0);
        Vec3 uu = f.cross(r).normalize();
        return new float[] {
            r.x, uu.x, f.x, 0,
            r.y, uu.y, f.y, 0,
            r.z, uu.z, f.z, 0,
            0, 0, 0, 1
        };
    }

    static Vec3 transform(float[] m, Vec3 p) {
        return new Vec3(
            m[0] * p.x + m[1] * p.y + m[2] * p.z + m[3],
            m[4] * p.x + m[5] * p.y + m[6] * p.z + m[7],
            m[8] * p.x + m[9] * p.y + m[10] * p.z + m[11]);
    }

    static Vec3 transformVector(float[] m, Vec3 p) {
        return new Vec3(
            m[0] * p.x + m[1] * p.y + m[2] * p.z,
            m[4] * p.x + m[5] * p.y + m[6] * p.z,
            m[8] * p.x + m[9] * p.y + m[10] * p.z);
    }
}

class Container3D {
    String name;
    boolean visible = true;
    Vec3 position = new Vec3();
    Vec3 scale = new Vec3(1, 1, 1);
    float[] rotation = Mat4.identity();
    final List<Object> attached = new ArrayList<>();
    Container3D lookAt;
    Object proxy;
    private Vec3 lastDir = new Vec3(0, 1, 0);

    Container3D(String name) { this.name = name; }

    void setOrientationVector(float ax, float ay, float az, float bx, float by, float bz) {
        // WT signature is (direction, up): the first vector is the world image
        // of the object's local +Z, the second of its local +Y. Actors pass a
        // zero direction while idle; keep the last heading instead of building
        // a degenerate basis (which flattens the model).
        Vec3 dir = new Vec3(ax, ay, az);
        if (dir.length() > 0.0001f) {
            lastDir = dir;
        }
        Vec3 up = new Vec3(bx, by, bz);
        if (up.length() < 0.0001f) {
            up = new Vec3(0, 0, -1);
        }
        // Actors are authored with forward +Z; the maze needs a separate
        // mirror because its rows are stored flipped (see Render3D).
        rotation = Mat4.basis(up, lastDir);
    }

    void setOrientation(float x, float y, float z, float angle) {
        rotation = Mat4.axisAngle(x, y, z, angle);
    }

    void setRotation(float x, float y, float z, float angle) {
        rotation = Mat4.multiply(Mat4.axisAngle(x, y, z, angle), rotation);
    }

    float[] local() {
        float[] s = Mat4.scale(scale.x, scale.y, scale.z);
        float[] r = Mat4.multiply(rotation, s);
        return Mat4.multiply(Mat4.translation(position.x, position.y, position.z), r);
    }

    void attach(Object object) {
        if (object != null && !attached.contains(object)) attached.add(object);
    }

    void detach() {
        attached.clear();
    }
}

final class Model3D {
    final MeshData mesh;
    BitmapState texture;
    boolean visible = true;
    float scale = 1;
    /** Composed mesh-local frame matrices; frames do not animate yet. */
    float[][] frameCache;
    /** Decal planes (food overlay) sit on the floor and need a small bias. */
    float zBias;
    int opacity = 255;
    /** PWT frame animation (playDxAnimation). */
    boolean animating;
    boolean animLoop = true;
    float animTime;
    /** playDxAnimation(start, stop, loop) is a time range in seconds. */
    float animStart;
    float animStop;
    float animSpeed = 1f;
    float animLength = 1f;
    float[][] animWorld;
    float[][] rawWorld;
    int tint = 0xFFFFFFFF;
    float[] materialTint = { 1, 1, 1 };
    /** Flat colour used by the maze's extruded sides (sampled from the tops). */
    int sideColor = 0;
    /** Sprite overlay walk frame and movement tracking. */
    int spriteFrame;
    long spriteFrameNanos;
    float spriteLastX, spriteLastY;
    final long createdNanos = System.nanoTime();
    float specularPower;
    float[] specular = { 0, 0, 0 };
    Object proxy;

    Model3D(MeshData mesh) { this.mesh = mesh; }
}

final class Light3D extends Container3D {
    Vec3 color = new Vec3(1, 1, 1);
    float range = 1000;
    Light3D(String name) { super(name); }
}

final class Scene3D {
    final List<Container3D> objects = new ArrayList<>();
    final List<Light3D> lights = new ArrayList<>();
    CameraState camera;

    void addObject(Container3D object) {
        if (object != null && !objects.contains(object)) {
            objects.add(object);
            if (object instanceof Light3D light && !lights.contains(light)) lights.add(light);
        }
    }

    void removeObject(Container3D object) {
        objects.remove(object);
        lights.remove(object);
    }

    boolean hasVisibleModel() {
        for (Container3D c : objects) {
            if (visibleModel(c)) return true;
        }
        return false;
    }

    private boolean visibleModel(Container3D c) {
        if (c == null || !c.visible) return false;
        for (Object child : c.attached) {
            if (child instanceof Model3D m && m.visible && m.texture != null) return true;
            if (child instanceof Container3D cc && visibleModel(cc)) return true;
        }
        return false;
    }
}
