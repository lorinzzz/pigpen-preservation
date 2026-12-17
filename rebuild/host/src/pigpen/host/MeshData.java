package pigpen.host;

import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;

/** Big-endian PWT mesh stream produced by rebuild/scripts/convert_pwt_bin.py. */
final class MeshData {
    final Frame[] frames;
    /** Largest side of the model's bind-pose bounds (for normalisation). */
    final float extent;

    private MeshData(Frame[] frames) {
        this.frames = frames;
        float minX = Float.MAX_VALUE, minY = Float.MAX_VALUE, minZ = Float.MAX_VALUE;
        float maxX = -Float.MAX_VALUE, maxY = -Float.MAX_VALUE, maxZ = -Float.MAX_VALUE;
        for (Frame frame : frames) {
            for (int i = 0; i + 2 < frame.vertices.length; i += 3) {
                float x = frame.vertices[i], y = frame.vertices[i + 1], z = frame.vertices[i + 2];
                minX = Math.min(minX, x); maxX = Math.max(maxX, x);
                minY = Math.min(minY, y); maxY = Math.max(maxY, y);
                minZ = Math.min(minZ, z); maxZ = Math.max(maxZ, z);
            }
        }
        float sx = maxX - minX, sy = maxY - minY, sz = maxZ - minZ;
        this.extent = Math.max(sx, Math.max(sy, sz));
    }

    static MeshData load(Assets assets, String logicalName) {
        String path = assets.resolve(logicalName).toString();
        if (path.endsWith(".pwt")) path = path.substring(0, path.length() - 4) + ".mesh.bin";
        else if (!path.endsWith(".mesh.bin")) path = path + ".mesh.bin";
        Path file = Path.of(path);
        if (!Files.isRegularFile(file)) return plane(1f, 1f);
        try (InputStream in = Files.newInputStream(file);
             DataInputStream data = new DataInputStream(in)) {
            byte[] magic = new byte[4];
            data.readFully(magic);
            if (magic[0] != 'P' || magic[1] != 'W' || magic[2] != 'M'
                    || (magic[3] != '1' && magic[3] != '2')) {
                return plane(1f, 1f);
            }
            boolean hasTracks = magic[3] == '2';
            int count = data.readInt();
            Frame[] frames = new Frame[count];
            for (int i = 0; i < count; i++) frames[i] = Frame.read(data, hasTracks);
            return new MeshData(frames);
        } catch (IOException e) {
            return plane(1f, 1f);
        }
    }

    static MeshData plane(float w, float h) {
        // WildTangent planes are centred in the XY plane facing +Z, which is
        // what Food.createPlane(138.6, 112.2) expects for the food overlay.
        float x = w * 0.5f, y = h * 0.5f;
        Frame f = new Frame();
        f.vertices = new float[] {
            -x, -y, 0, x, -y, 0, x, y, 0, -x, y, 0 };
        f.normals = new float[] { 0, 0, 1 };
        f.faces = new int[] { 0, 1, 2, 0, 0, 0, 0, 2, 3, 0, 0, 0 };
        f.uv = new float[] { 1, 1, 0, 1, 0, 0, 1, 0 };
        f.materials = new Material[] { new Material(), new Material() };
        return new MeshData(new Frame[] { f });
    }

    static final class Frame {
        String name = "";
        int parent = -1;
        float[] matrix = identity();
        float[] vertices = new float[0];
        float[] normals = new float[0];
        int[] faces = new int[0];
        float[] uv = new float[0];
        Material[] materials = new Material[0];
        Track[] tracks = new Track[0];
        float[] center = { 0, 0, 0 };

        static Frame read(DataInputStream in, boolean hasTracks) throws IOException {
            Frame f = new Frame();
            int nameLen = in.readInt();
            byte[] name = new byte[nameLen];
            in.readFully(name);
            f.name = new String(name, java.nio.charset.StandardCharsets.UTF_8);
            f.parent = in.readInt();
            f.matrix = new float[16];
            for (int i = 0; i < 16; i++) f.matrix[i] = in.readFloat();
            int vc = in.readInt();
            f.vertices = new float[vc * 3];
            for (int i = 0; i < f.vertices.length; i++) f.vertices[i] = in.readFloat();
            int nc = in.readInt();
            f.normals = new float[nc * 3];
            for (int i = 0; i < f.normals.length; i++) f.normals[i] = in.readFloat();
            int fc = in.readInt();
            f.faces = new int[fc * 6];
            for (int i = 0; i < f.faces.length; i++) f.faces[i] = in.readInt();
            int uc = in.readInt();
            f.uv = new float[uc * 2];
            for (int i = 0; i < f.uv.length; i++) f.uv[i] = in.readFloat();
            f.materials = new Material[fc];
            for (int i = 0; i < fc; i++) {
                Material m = new Material();
                m.color = in.readInt();
                m.power = in.readFloat();
                m.emissive = new float[] { in.readFloat(), in.readFloat(), in.readFloat() };
                m.specular = new float[] { in.readFloat(), in.readFloat(), in.readFloat() };
                f.materials[i] = m;
            }
            if (hasTracks) {
                int tc = in.readInt();
                f.tracks = new Track[tc];
                for (int i = 0; i < tc; i++) {
                    int type = in.readInt();
                    int keys = in.readInt();
                    float[] times = new float[keys];
                    float[] values = new float[keys * 4];
                    for (int k = 0; k < keys; k++) {
                        times[k] = in.readFloat();
                        for (int v = 0; v < 4; v++) values[k * 4 + v] = in.readFloat();
                    }
                    f.tracks[i] = new Track(type, times, values);
                }
            }
            f.center = centroid(f.vertices);
            return f;
        }

        private static float[] centroid(float[] vertices) {
            int count = vertices.length / 3;
            if (count == 0) return new float[] { 0, 0, 0 };
            float x = 0, y = 0, z = 0;
            for (int i = 0; i < vertices.length; i += 3) {
                x += vertices[i];
                y += vertices[i + 1];
                z += vertices[i + 2];
            }
            return new float[] { x / count, y / count, z / count };
        }

        /** Local transform at {@code time} seconds (T * R * S), or the rest pose. */
        float[] matrixAt(float time) {
            if (tracks.length == 0) return matrix;
            float tx = 0, ty = 0, tz = 0;
            float sx = 1, sy = 1, sz = 1;
            float qx = 0, qy = 0, qz = 0, qw = 1;
            for (Track track : tracks) {
                switch (track.type) {
                    case 3 -> {
                        tx = track.vec(time, 0);
                        ty = track.vec(time, 1);
                        tz = track.vec(time, 2);
                    }
                    case 2 -> {
                        sx = track.vec(time, 0);
                        sy = track.vec(time, 1);
                        sz = track.vec(time, 2);
                    }
                    case 1 -> {
                        float[] q = track.quat(time);
                        qx = q[0]; qy = q[1]; qz = q[2]; qw = q[3];
                    }
                    default -> { }
                }
            }
            float xx = qx * qx, yy = qy * qy, zz = qz * qz;
            float xy = qx * qy, xz = qx * qz, yz = qy * qz;
            float wx = qw * qx, wy = qw * qy, wz = qw * qz;
            float r00 = 1 - 2 * (yy + zz), r01 = 2 * (xy - wz), r02 = 2 * (xz + wy);
            float r10 = 2 * (xy + wz), r11 = 1 - 2 * (xx + zz), r12 = 2 * (yz - wx);
            float r20 = 2 * (xz - wy), r21 = 2 * (yz + wx), r22 = 1 - 2 * (xx + yy);
            // The stored vertices are model-space geometry. Scaling/rotating
            // them around the origin tears the parts apart, so pivot around
            // the part's own bind centre instead.
            float cx = center[0], cy = center[1], cz = center[2];
            float ox = r00 * sx * cx + r01 * sy * cy + r02 * sz * cz;
            float oy = r10 * sx * cx + r11 * sy * cy + r12 * sz * cz;
            float oz = r20 * sx * cx + r21 * sy * cy + r22 * sz * cz;
            if ("bind".equals(PIVOT_MODE)) {
                // Keep each part at its bind centroid (shrunk with the model)
                // and add the key translation as an offset.
                return new float[] {
                    r00 * sx, r01 * sy, r02 * sz, tx + sx * cx - ox,
                    r10 * sx, r11 * sy, r12 * sz, ty + sy * cy - oy,
                    r20 * sx, r21 * sy, r22 * sz, tz + sz * cz - oz,
                    0, 0, 0, 1
                };
            }
            if (!"origin".equals(PIVOT_MODE)) {
                // The key translation is in the same scaled space as the
                // geometry, so the part scale must apply to it too; otherwise
                // each primitive lands ~1 unit from the origin while its
                // geometry has shrunk to a fraction of that and the parts come
                // apart at the joints.
                return new float[] {
                    r00 * sx, r01 * sy, r02 * sz, (PIVOT_T ? sx * tx : tx) - ox,
                    r10 * sx, r11 * sy, r12 * sz, (PIVOT_T ? sy * ty : ty) - oy,
                    r20 * sx, r21 * sy, r22 * sz, (PIVOT_T ? sz * tz : tz) - oz,
                    0, 0, 0, 1
                };
            }
            return new float[] {
                r00 * sx, r01 * sy, r02 * sz, tx,
                r10 * sx, r11 * sy, r12 * sz, ty,
                r20 * sx, r21 * sy, r22 * sz, tz,
                0, 0, 0, 1
            };
        }
    }

    static final class Track {
        final int type;
        final float[] times;
        final float[] values;

        Track(int type, float[] times, float[] values) {
            this.type = type;
            this.times = times;
            this.values = values;
        }

        private int segment(float time) {
            int last = times.length - 1;
            if (last <= 0 || time <= times[0]) return 0;
            if (time >= times[last]) return last;
            int i = 0;
            while (i < last && times[i + 1] < time) i++;
            return i;
        }

        float vec(float time, int component) {
            int i = segment(time);
            int j = Math.min(i + 1, times.length - 1);
            if (j == i) return values[i * 4 + component];
            float span = times[j] - times[i];
            float f = span <= 0 ? 0 : (time - times[i]) / span;
            float a = values[i * 4 + component];
            float b = values[j * 4 + component];
            return a + (b - a) * f;
        }

        /** Shortest-path slerp of the stored quaternions. */
        float[] quat(float time) {
            int i = segment(time);
            int j = Math.min(i + 1, times.length - 1);
            float ax = values[i * 4], ay = values[i * 4 + 1], az = values[i * 4 + 2], aw = values[i * 4 + 3];
            if (QUAT_WXYZ) {
                float t = ax; ax = ay; ay = az; az = aw; aw = t;
            }
            if (j == i) {
                return normalize(ax, ay, az, aw);
            }
            float bx = values[j * 4], by = values[j * 4 + 1], bz = values[j * 4 + 2], bw = values[j * 4 + 3];
            if (QUAT_WXYZ) {
                float t = bx; bx = by; by = bz; bz = bw; bw = t;
            }
            float span = times[j] - times[i];
            float f = span <= 0 ? 0 : (time - times[i]) / span;
            float dot = ax * bx + ay * by + az * bz + aw * bw;
            if (dot < 0) {
                bx = -bx; by = -by; bz = -bz; bw = -bw;
                dot = -dot;
            }
            if (dot > 0.9995f) {
                return normalize(ax + (bx - ax) * f, ay + (by - ay) * f,
                        az + (bz - az) * f, aw + (bw - aw) * f);
            }
            float theta = (float) Math.acos(dot);
            float sin = (float) Math.sin(theta);
            float wa = (float) Math.sin((1 - f) * theta) / sin;
            float wb = (float) Math.sin(f * theta) / sin;
            return normalize(ax * wa + bx * wb, ay * wa + by * wb,
                    az * wa + bz * wb, aw * wa + bw * wb);
        }

        private static float[] normalize(float x, float y, float z, float w) {
            float n = (float) Math.sqrt(x * x + y * y + z * z + w * w);
            if (n == 0) return new float[] { 0, 0, 0, 1 };
            return new float[] { x / n, y / n, z / n, w / n };
        }
    }

    /** PWT animation rotations store (w,x,y,z), confirmed against the pig. */
    private static final boolean QUAT_WXYZ =
            Boolean.parseBoolean(System.getProperty("pigpen.quatwxyz", "true"));
    /** How the per-part animation transform is anchored: centroid, bind or origin. */
    private static final String PIVOT_MODE =
            System.getProperty("pigpen.pivotmode", "bind");
    /** Scale the key translation into the same space as the geometry. */
    private static final boolean PIVOT_T =
            Boolean.parseBoolean(System.getProperty("pigpen.pivott", "true"));

    static final class Material {
        int color = 0xFFFFFFFF;
        float power;
        float[] emissive = new float[3];
        float[] specular = new float[3];
    }

    private static float[] identity() {
        return new float[] { 1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1 };
    }
}
