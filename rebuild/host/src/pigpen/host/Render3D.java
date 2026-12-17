package pigpen.host;

import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.util.IdentityHashMap;
import java.util.Map;

/**
 * Small software rasterizer for the flat PWT maze and the actor meshes.
 *
 * <p>WildTangent's material call is {@code setMaterial(diffuseR,G,B, power,
 * specularR,G,B)}: the first triple modulates the texture with 128 acting as
 * neutral, and the last triple is a specular colour, not an emissive lift.
 * Treating it as emissive washed the baked maze shading out to flat beige, so
 * only the diffuse term is applied here.
 *
 * <p>The renderer keeps its colour/depth surfaces and decoded textures between
 * frames; recreating them per paint was the main cost in the first pass.
 */
final class Render3D {
    private Render3D() {}

    private static final float NEAR = 0.15f;
    private static final int SUPERSAMPLE = 1;
    private static final Vec3 LIGHT_DIR = new Vec3(0.20f, -0.06f, -0.98f).normalize();
    /** Actors are drawn screen-aligned, like the original's camera-facing models. */
    private static final boolean BILLBOARD =
            Boolean.parseBoolean(System.getProperty("pigpen.billboard", "false"));
    /** Lift the dark border strip used by the extruded wall sides. */
    private static final float SIDE_BOOST =
            Float.parseFloat(System.getProperty("pigpen.sideboost", "1.0"));
    private static final boolean NOSIDES = Boolean.getBoolean("pigpen.nosides");
    private static final boolean ACTORCULL =
            Boolean.parseBoolean(System.getProperty("pigpen.actorcull", "true"));
    private static final boolean RAW_POSE = Boolean.getBoolean("pigpen.rawpose");
    /**
     * Actors use the original 2D creature sprites in 3D mode, like the period
     * footage, instead of the low-detail PWT meshes seen from above.
     */
    private static final boolean ACTOR_SPRITES =
            Boolean.parseBoolean(System.getProperty("pigpen.actorsprites", "true"));
    private static Assets ASSETS;
    private static final java.util.Map<String, java.awt.image.BufferedImage> SPRITES =
            new java.util.HashMap<>();
    private static final java.util.Map<String, java.awt.image.BufferedImage> TINTED =
            new java.util.HashMap<>();
    /** Maze UV offset in texture units (diagnostic; half a cell is ~0.024). */
    private static final float UV_DU = Float.parseFloat(System.getProperty("pigpen.uvdu", "0"));
    private static final float UV_DV = Float.parseFloat(System.getProperty("pigpen.uvdv", "0"));
    private static final float UV_SU = Float.parseFloat(System.getProperty("pigpen.uvsu", "1"));
    private static final float UV_SV = Float.parseFloat(System.getProperty("pigpen.uvsv", "1"));

    // Reused between frames (rendering happens on the EDT only).
    private static BufferedImage field;
    private static int[] fieldPixels;
    private static float[] fieldDepth;
    private static int fieldWidth, fieldHeight;
    // Static layer (maze + food overlay) is only re-rendered when something it
    // depends on changes; per frame it is memcpy'd and the actors are drawn.
    private static int[] staticColor;
    private static float[] staticDepth;
    private static int staticWidth, staticHeight;
    private static long cachedStamp;
    private static int staticRenders;
    private static float[] scratchX = new float[0];
    private static float[] scratchY = new float[0];
    private static float[] scratchZ = new float[0];
    private static long statStart;
    private static int statFrames;
    private static long lastFrameNanos;
    private static float frameDelta;
    private static final float FORCED_ANIM_TIME = forcedAnimTime();

    private static float forcedAnimTime() {
        try {
            return Float.parseFloat(System.getProperty("pigpen.animtime", "-1"));
        } catch (NumberFormatException e) {
            return -1f;
        }
    }

    private static final class Texture {
        final int[] pixels;
        final int w, h;
        final int version;
        Texture(BitmapState state) {
            BufferedImage image = state.image;
            w = image.getWidth();
            h = image.getHeight();
            pixels = image.getRGB(0, 0, w, h, null, 0, w);
            version = state.version;
        }

        int sample(float u, float v) {
            // Repeat, then bilinear. The maze texture is a full-board picture,
            // so point sampling produced heavy speckle at grazing angles.
            float fx = (u - (float) Math.floor(u)) * w - 0.5f;
            float fy = (v - (float) Math.floor(v)) * h - 0.5f;
            int x0 = (int) fx;
            int y0 = (int) fy;
            if (fx < 0) x0--;
            if (fy < 0) y0--;
            float tx = fx - x0, ty = fy - y0;
            int x1 = x0 + 1, y1 = y0 + 1;
            x0 = ((x0 % w) + w) % w;
            x1 = ((x1 % w) + w) % w;
            y0 = ((y0 % h) + h) % h;
            y1 = ((y1 % h) + h) % h;
            int c00 = pixels[y0 * w + x0], c10 = pixels[y0 * w + x1];
            int c01 = pixels[y1 * w + x0], c11 = pixels[y1 * w + x1];
            return blend(blend(c00, c10, tx), blend(c01, c11, tx), ty);
        }

        private static int blend(int a, int b, float t) {
            int aa = a >>> 24, ba = b >>> 24;
            int ar = (a >> 16) & 0xFF, br = (b >> 16) & 0xFF;
            int ag = (a >> 8) & 0xFF, bg = (b >> 8) & 0xFF;
            int ab = a & 0xFF, bb = b & 0xFF;
            int oa = (int) (aa + (ba - aa) * t);
            int or = (int) (ar + (br - ar) * t);
            int og = (int) (ag + (bg - ag) * t);
            int ob = (int) (ab + (bb - ab) * t);
            return (oa << 24) | (or << 16) | (og << 8) | ob;
        }
    }

    /** Decoded textures persist until the source bitmap is modified. */
    private static final Map<BitmapState, Texture> TEXTURES = new IdentityHashMap<>();

    private static Texture textureFor(BitmapState state) {
        if (TEXTURES.size() > 128) TEXTURES.clear();
        Texture texture = TEXTURES.get(state);
        if (texture == null || texture.version != state.version || texture.w != state.width()
                || texture.h != state.height()) {
            texture = new Texture(state);
            TEXTURES.put(state, texture);
        }
        return texture;
    }

    static void setAssets(Assets assets) {
        ASSETS = assets;
        SPRITES.clear();
        TINTED.clear();
    }

    /** Drops the decoded texture for a bitmap that the game destroyed. */
    static void forget(BitmapState state) {
        TEXTURES.remove(state);
    }

    /** The 2D sprite set that matches an actor model, or null. */
    private static String spriteFor(String textureName) {
        if (textureName == null) return null;
        String n = textureName.toLowerCase();
        if (n.contains("models/pig")) return "Creature/piggy";
        if (n.contains("models/horse")) return "Creature/horse";
        if (n.contains("models/cow")) return "Creature/cow";
        if (n.contains("models/chicken")) return "Creature/chicken";
        if (n.contains("models/sheep")) return "Creature/sheep";
        return null;
    }

    private static java.awt.image.BufferedImage spriteImage(String name) {
        java.awt.image.BufferedImage image = SPRITES.get(name);
        if (image == null && ASSETS != null) {
            image = ASSETS.load(name, 255, 0, 255);
            if (image != null) SPRITES.put(name, image);
        }
        return image;
    }

    /** Fear tint (blue then red) applied to the actor sprite, like the models. */
    private static java.awt.image.BufferedImage tintedSprite(String name, float[] tint) {
        float r = Math.min(1f, tint[0] * 2f);
        float g = Math.min(1f, tint[1] * 2f);
        float b = Math.min(1f, tint[2] * 2f);
        if (r > 0.99f && g > 0.99f && b > 0.99f) return spriteImage(name);
        String key = name + "|" + Math.round(r * 20) + "|" + Math.round(g * 20) + "|" + Math.round(b * 20);
        java.awt.image.BufferedImage image = TINTED.get(key);
        if (image != null) return image;
        java.awt.image.BufferedImage src = spriteImage(name);
        if (src == null) return null;
        image = new java.awt.image.BufferedImage(src.getWidth(), src.getHeight(),
            java.awt.image.BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < src.getHeight(); y++) {
            for (int x = 0; x < src.getWidth(); x++) {
                int argb = src.getRGB(x, y);
                int a = (argb >>> 24) & 0xFF;
                int cr = (int) (((argb >> 16) & 0xFF) * r);
                int cg = (int) (((argb >> 8) & 0xFF) * g);
                int cb = (int) ((argb & 0xFF) * b);
                image.setRGB(x, y, (a << 24) | (cr << 16) | (cg << 8) | cb);
            }
        }
        TINTED.put(key, image);
        return image;
    }

    static void render(Graphics2D out, Scene3D scene) {
        CameraState camera = scene.camera;
        if (camera == null || camera.lookAt == null) return;
        Vec3 eye = camera.container.position;
        Vec3 target = camera.lookAt.position;
        if (Boolean.getBoolean("pigpen.camdebug")) {
            System.out.println("eye=(" + eye.x + "," + eye.y + "," + eye.z + ") target=("
                + target.x + "," + target.y + "," + target.z + ")");
        }
        Vec3 forward = target.sub(eye);
        if (forward.length() < 0.001f) return;
        forward = forward.normalize();
        // WildTangent uses a left-handed frame: the maze lies in the XY plane
        // and -Z is up (camera positions are negative Z above the board).
        Vec3 worldUp = new Vec3(0, 0, -1);
        Vec3 right = worldUp.cross(forward);
        if (right.length() < 0.001f) right = new Vec3(1, 0, 0);
        right = right.normalize();
        Vec3 up = forward.cross(right).normalize();

        int viewW = camera.viewW;
        int viewH = camera.viewH;
        if (viewW <= 0 || viewH <= 0) return;
        long nowNanos = System.nanoTime();
        frameDelta = lastFrameNanos == 0 ? 0f
                : Math.min(0.1f, (nowNanos - lastFrameNanos) / 1.0e9f);
        lastFrameNanos = nowNanos;
        // The board texture is a picture viewed at a steep angle, so render at
        // 2x and let Java2D downsample: cheap 2x2 AA.
        int rw = viewW * SUPERSAMPLE;
        int rh = viewH * SUPERSAMPLE;
        float focal = (rh * 0.5f) / (float) Math.tan(Math.toRadians(camera.fov) * 0.5);

        ensureBuffers(rw, rh);
        long stamp = staticStamp(scene, eye, target, camera.fov, rw, rh);
        if (staticColor == null || staticWidth != rw || staticHeight != rh || stamp != cachedStamp) {
            staticRenders++;
            ensureStatic(rw, rh);
            java.util.Arrays.fill(staticColor, 0xFF000000);
            java.util.Arrays.fill(staticDepth, Float.MAX_VALUE);
            for (Container3D object : scene.objects) {
                drawContainer(object, Mat4.identity(), eye, forward, right, up, focal,
                    rw, rh, scene, staticColor, staticDepth, true);
            }
            cachedStamp = stamp;
        }
        System.arraycopy(staticColor, 0, fieldPixels, 0, rw * rh);
        System.arraycopy(staticDepth, 0, fieldDepth, 0, rw * rh);

        for (Container3D object : scene.objects) {
            drawContainer(object, Mat4.identity(), eye, forward, right, up, focal,
                rw, rh, scene, fieldPixels, fieldDepth, false);
        }

        // 1:1 blit; the panel transform handles any window scaling.
        out.setRenderingHint(RenderingHints.KEY_INTERPOLATION,
                RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR);
        out.drawImage(field, camera.viewX, camera.viewY, viewW, viewH, null);

        if (ACTOR_SPRITES) {
            drawActorSprites(out, scene, eye, forward, right, up, focal,
                camera.viewX, camera.viewY, viewW, viewH);
        }

        if (Boolean.getBoolean("pigpen.stats")) {
            if (statStart == 0) statStart = System.nanoTime();
            if (++statFrames % 60 == 0) {
                long now = System.nanoTime();
                System.out.println("3D fps=" + Math.round(60_000_000_000.0 / (now - statStart))
                        + " (" + (now - statStart) / 60_000_000 + "ms/frame)"
                        + " static=" + staticRenders + "/" + statFrames);
                staticRenders = 0;
                statStart = now;
            }
        }
    }

    private static void ensureStatic(int width, int height) {
        if (staticColor != null && staticWidth == width && staticHeight == height) return;
        staticColor = new int[width * height];
        staticDepth = new float[width * height];
        staticWidth = width;
        staticHeight = height;
        cachedStamp = 0;
    }

    private static boolean isStatic(Model3D model) {
        // Only the maze is cached; the food plane is one quad and is drawn
        // fresh every frame so an eaten pellet disappears immediately.
        return model.texture != null && model.texture.name.startsWith("Mazes/");
    }

    /** Cheap hash of everything the static layer depends on, quantised. */
    private static long staticStamp(Scene3D scene, Vec3 eye, Vec3 target,
                                    float fov, int width, int height) {
        long h = 17;
        h = h * 31 + Float.floatToIntBits(eye.x);
        h = h * 31 + Float.floatToIntBits(eye.y);
        h = h * 31 + Float.floatToIntBits(eye.z);
        h = h * 31 + Float.floatToIntBits(target.x);
        h = h * 31 + Float.floatToIntBits(target.y);
        h = h * 31 + Float.floatToIntBits(target.z);
        h = h * 31 + Float.floatToIntBits(fov);
        h = h * 31 + width;
        h = h * 31 + height;
        for (Container3D object : scene.objects) {
            h = stamp(object, Mat4.identity(), h);
        }
        return h;
    }

    private static long stamp(Container3D container, float[] parent, long h) {
        if (container == null || !container.visible) return h;
        float[] world = Mat4.multiply(parent, container.local());
        for (Object child : container.attached) {
            if (child instanceof Model3D model) {
                if (!isStatic(model) || !model.visible || model.texture == null) continue;
                h = h * 31 + System.identityHashCode(model);
                h = h * 31 + System.identityHashCode(model.texture);
                h = h * 31 + model.texture.version;
                h = h * 31 + Float.floatToIntBits(model.scale);
                h = h * 31 + model.opacity;
                h = h * 31 + Float.floatToIntBits(model.materialTint[0]);
                h = h * 31 + Float.floatToIntBits(model.materialTint[1]);
                h = h * 31 + Float.floatToIntBits(model.materialTint[2]);
                for (float f : world) h = h * 31 + Float.floatToIntBits(f);
            } else if (child instanceof Container3D nested) {
                h = stamp(nested, world, h);
            }
        }
        return h;
    }

    private static void drawActorSprites(Graphics2D out, Scene3D scene,
                                         Vec3 eye, Vec3 forward, Vec3 right, Vec3 up, float focal,
                                         int viewX, int viewY, int viewW, int viewH) {
        java.util.List<float[]> queue = new java.util.ArrayList<>();
        java.util.List<String> names = new java.util.ArrayList<>();
        java.util.List<Boolean> mirrors = new java.util.ArrayList<>();
        java.util.List<float[]> tints = new java.util.ArrayList<>();
        java.util.List<Integer> opacities = new java.util.ArrayList<>();
        for (Container3D object : scene.objects) {
            collectSprites(object, Mat4.identity(), eye, forward, right, up,
                focal, viewW, viewH, queue, names, mirrors, tints, opacities);
        }
        Integer[] order = new Integer[queue.size()];
        for (int i = 0; i < order.length; i++) order[i] = i;
        java.util.Arrays.sort(order, (a, b) -> Float.compare(queue.get(b)[2], queue.get(a)[2]));
        for (int index : order) {
            float[] item = queue.get(index);
            java.awt.image.BufferedImage image = tintedSprite(names.get(index), tints.get(index));
            if (image == null) continue;
            int size = 26;
            int x = Math.round(item[0]) + viewX;
            int y = Math.round(item[1]) + viewY;
            java.awt.Composite old = out.getComposite();
            int opacity = opacities.get(index);
            if (opacity < 255) {
                if (opacity < 0) opacity = 0;
                out.setComposite(java.awt.AlphaComposite.getInstance(
                    java.awt.AlphaComposite.SRC_OVER, opacity / 255f));
            }
            if (mirrors.get(index)) {
                out.drawImage(image, x + size / 2, y - size / 2, x - size / 2, y + size / 2,
                    0, 0, image.getWidth(), image.getHeight(), null);
            } else {
                out.drawImage(image, x - size / 2, y - size / 2, x + size / 2, y + size / 2,
                    0, 0, image.getWidth(), image.getHeight(), null);
            }
            out.setComposite(old);
        }
    }

    private static void collectSprites(Container3D container, float[] parent,
                                       Vec3 eye, Vec3 forward, Vec3 right, Vec3 up,
                                       float focal, int viewW, int viewH,
                                       java.util.List<float[]> queue,
                                       java.util.List<String> names,
                                       java.util.List<Boolean> mirrors,
                                       java.util.List<float[]> tints,
                                       java.util.List<Integer> opacities) {
        if (container == null || !container.visible) return;
        float[] world = Mat4.multiply(parent, container.local());
        for (Object child : container.attached) {
            if (child instanceof Model3D model) {
                String base = spriteFor(model.texture == null ? null : model.texture.name);
                if (base == null || !model.visible) continue;
                Vec3 p = new Vec3(world[3], world[7], world[11]);
                Vec3 d = p.sub(eye);
                float depth = d.dot(forward);
                if (depth <= NEAR) continue;
                float sx = viewW * 0.5f + d.dot(right) / depth * focal;
                float sy = viewH * 0.5f - d.dot(up) / depth * focal;
                Vec3 facing = Mat4.transformVector(container.rotation, new Vec3(0, 0, 1));
                boolean mirror = facing.dot(right) > 0.05f;

                float dx = p.x - model.spriteLastX;
                float dy = p.y - model.spriteLastY;
                model.spriteLastX = p.x;
                model.spriteLastY = p.y;
                if (dx * dx + dy * dy > 0.0004f) {
                    long now = System.nanoTime();
                    if (now - model.spriteFrameNanos > 120_000_000L) {
                        model.spriteFrame = (model.spriteFrame + 1) % 3;
                        model.spriteFrameNanos = now;
                    }
                } else {
                    model.spriteFrame = 0;
                }
                String sprite = base + "_0" + model.spriteFrame + ".png";

                queue.add(new float[] { sx, sy, depth });
                names.add(sprite);
                mirrors.add(mirror);
                tints.add(new float[] { model.materialTint[0], model.materialTint[1], model.materialTint[2] });
                opacities.add(model.opacity);
            } else if (child instanceof Container3D nested) {
                collectSprites(nested, world, eye, forward, right, up, focal, viewW, viewH,
                    queue, names, mirrors, tints, opacities);
            }
        }
    }

    private static void ensureBuffers(int width, int height) {
        if (field != null && fieldWidth == width && fieldHeight == height) return;
        field = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        fieldPixels = ((DataBufferInt) field.getRaster().getDataBuffer()).getData();
        fieldDepth = new float[width * height];
        fieldWidth = width;
        fieldHeight = height;
        // Texture bitmaps can be re-created between mazes; drop stale decodes.
        if (TEXTURES.size() > 64) TEXTURES.clear();
    }

    private static void drawContainer(Container3D container, float[] parent,
                                      Vec3 eye, Vec3 forward, Vec3 right, Vec3 up, float focal,
                                      int viewW, int viewH, Scene3D scene,
                                      int[] pixels, float[] depth, boolean staticPass) {
        if (container == null || !container.visible) return;
        float[] world = Mat4.multiply(parent, container.local());
        for (Object child : container.attached) {
            if (child instanceof Model3D model && model.visible && model.texture != null) {
                if (isStatic(model) != staticPass) continue;
                float[] modelWorld = world;
                if (BILLBOARD && !isStatic(model) && model.texture.name.startsWith("Models/")) {
                    // Screen-aligned actor: local +Y follows the movement
                    // direction on screen, local +Z is screen up.
                    Vec3 dir = Mat4.transformVector(container.rotation, new Vec3(0, 0, 1));
                    Vec3 flat = dir.sub(forward.mul(dir.dot(forward)));
                    if (flat.length() < 0.01f) flat = right;
                    flat = flat.normalize();
                    float[] billboard = Mat4.basis(flat, up);
                    float[] placed = Mat4.multiply(
                        Mat4.translation(container.position.x, container.position.y, container.position.z),
                        billboard);
                    modelWorld = Mat4.multiply(placed,
                        Mat4.scale(container.scale.x, container.scale.y, container.scale.z));
                }
                drawModel(model, modelWorld, eye, forward, right, up, focal,
                    viewW, viewH, pixels, depth);
            } else if (child instanceof Container3D nested) {
                drawContainer(nested, world, eye, forward, right, up, focal,
                    viewW, viewH, scene, pixels, depth, staticPass);
            }
        }
    }

    private static void drawModel(Model3D model, float[] containerWorld,
                                  Vec3 eye, Vec3 forward, Vec3 right, Vec3 up, float focal,
                                  int viewW, int viewH, int[] pixels, float[] depth) {
        if (ACTOR_SPRITES && spriteFor(model.texture.name) != null) return;
        Texture texture = textureFor(model.texture);
        boolean mazeLike = model.texture.name.startsWith("Mazes/");
        String dumpFood = System.getProperty("pigpen.dumpfood");
        if (dumpFood != null && model.texture.name.startsWith("blank:")) {
            java.io.File file = new java.io.File(dumpFood + model.texture.version + ".png");
            if (!file.exists()) {
                try {
                    javax.imageio.ImageIO.write(model.texture.image, "png", file);
                    System.out.println("wrote " + file);
                } catch (Exception ignored) { }
            }
        }
        // The Y flip is for the actor meshes only. The food overlay is also a
        // non-maze model, and flipping it mirrored the pellet grid against the
        // player and the maze (food appeared to be eaten on the opposite side).
        boolean foodPlane = model.zBias > 0 || model.texture.name.startsWith("blank:");
        boolean flipActorY = Boolean.parseBoolean(System.getProperty("pigpen.flipactory", "true"));
        float flipY = (!mazeLike && !foodPlane && flipActorY) ? -model.scale : model.scale;
        float[] modelWorld = Mat4.multiply(containerWorld,
            Mat4.scale(model.scale, flipY, model.scale));
        MeshData.Frame[] frames = model.mesh.frames;
        float[][] world;
        if (RAW_POSE && !mazeLike) {
            if (model.rawWorld == null || model.rawWorld.length != frames.length) {
                model.rawWorld = new float[frames.length][];
                for (int i = 0; i < frames.length; i++) model.rawWorld[i] = Mat4.identity();
            }
            world = model.rawWorld;
            float extra = model.mesh.extent > 0.0001f ? 1f / model.mesh.extent : 1f;
            modelWorld = Mat4.multiply(modelWorld, Mat4.scale(extra, extra, extra));
        } else if (model.animating) {
            if (model.animWorld == null || model.animWorld.length != frames.length) {
                model.animWorld = new float[frames.length][];
            }
            world = model.animWorld;
            if (FORCED_ANIM_TIME >= 0f) {
                model.animTime = FORCED_ANIM_TIME;
            } else {
                model.animTime += frameDelta * model.animSpeed;
                float length = model.animLength;
                if (model.animTime > model.animStop) {
                    if (model.animLoop && length > 0.001f) {
                        model.animTime = model.animStart
                                + (model.animTime - model.animStart) % length;
                    } else {
                        model.animTime = model.animStop;
                    }
                }
            }
            for (int i = 0; i < frames.length; i++) {
                MeshData.Frame frame = frames[i];
                float[] parent = frame.parent < 0 ? Mat4.identity() : world[frame.parent];
                world[i] = Mat4.multiply(parent, frame.matrixAt(model.animTime));
            }
        } else {
            world = model.frameCache;
            if (world == null) {
                world = new float[frames.length][];
                for (int i = 0; i < frames.length; i++) {
                    MeshData.Frame frame = frames[i];
                    float[] parent = frame.parent < 0 ? Mat4.identity() : world[frame.parent];
                    world[i] = Mat4.multiply(parent, frame.matrix);
                }
                model.frameCache = world;
            }
        }
        boolean keyBlack = model.zBias > 0;
        if (mazeLike && model.sideColor == 0) {
            // The side quads' authored UVs point at the texture's dark border
            // strip. The period footage shows sides in the wall's own cream,
            // so use the average colour of the painted wall tops instead.
            long cr = 0, cg = 0, cb = 0;
            int count = 0;
            for (int f = 0; f < frames.length; f++) {
                MeshData.Frame frame = frames[f];
                for (int face = 0; face < frame.faces.length / 6; face++) {
                    int o = face * 6;
                    int ni = frame.faces[o + 3];
                    if (frame.normals.length < (ni + 1) * 3
                            || Math.abs(frame.normals[ni * 3 + 1]) < 0.5f) continue;
                    int i0 = frame.faces[o], i1 = frame.faces[o + 1], i2 = frame.faces[o + 2];
                    if (frame.uv.length < Math.max(i0, Math.max(i1, i2)) * 2 + 2) continue;
                    float u = (frame.uv[i0 * 2] + frame.uv[i1 * 2] + frame.uv[i2 * 2]) / 3f;
                    float v = 1.010f - (frame.uv[i0 * 2 + 1] + frame.uv[i1 * 2 + 1]
                            + frame.uv[i2 * 2 + 1]) / 3f;
                    int c = texture.sample(u, v);
                    cr += (c >> 16) & 0xFF; cg += (c >> 8) & 0xFF; cb += c & 0xFF;
                    count++;
                }
            }
            if (count > 0) {
                model.sideColor = 0xFF000000
                        | ((int) (cr / count) << 16) | ((int) (cg / count) << 8) | (int) (cb / count);
            }
        }
        for (int i = 0; i < frames.length; i++) {
            MeshData.Frame frame = frames[i];
            if (frame.faces.length == 0) continue;
            float[] frameWorld = Mat4.multiply(modelWorld, world[i]);
            int vc = frame.vertices.length / 3;
            if (scratchX.length < vc) {
                scratchX = new float[vc * 2];
                scratchY = new float[vc * 2];
                scratchZ = new float[vc * 2];
            }
            float[] sx = scratchX;
            float[] sy = scratchY;
            float[] sz = scratchZ;
            for (int v = 0; v < vc; v++) {
                Vec3 p = Mat4.transform(frameWorld, new Vec3(
                    frame.vertices[v * 3], frame.vertices[v * 3 + 1], frame.vertices[v * 3 + 2]));
                Vec3 d = p.sub(eye);
                float zv = d.dot(forward);
                sz[v] = zv;
                if (zv > NEAR) {
                    sx[v] = viewW * 0.5f + d.dot(right) / zv * focal;
                    sy[v] = viewH * 0.5f - d.dot(up) / zv * focal;
                }
            }
            for (int f = 0; f < frame.faces.length / 6; f++) {
                int o = f * 6;
                int i0 = frame.faces[o], i1 = frame.faces[o + 1], i2 = frame.faces[o + 2];
                boolean clipped = sz[i0] <= NEAR || sz[i1] <= NEAR || sz[i2] <= NEAR;
                if (clipped && sz[i0] <= NEAR && sz[i1] <= NEAR && sz[i2] <= NEAR) continue;
                float area = 0f;
                if (!clipped) {
                    area = (sx[i1] - sx[i0]) * (sy[i2] - sy[i0])
                         - (sx[i2] - sx[i0]) * (sy[i1] - sy[i0]);
                    if (Math.abs(area) < 0.0001f) continue;
                }
                if (NOSIDES && mazeLike) {
                    int ni = frame.faces[o + 3];
                    if (frame.normals.length >= (ni + 1) * 3
                            && Math.abs(frame.normals[ni * 3 + 1]) < 0.5f) continue;
                }
                if (ACTORCULL && !mazeLike && !foodPlane) {
                    int ni = frame.faces[o + 3];
                    if (frame.normals.length >= (ni + 1) * 3) {
                        float nx = frame.normals[ni * 3], ny = frame.normals[ni * 3 + 1], nz = frame.normals[ni * 3 + 2];
                        float wx = frameWorld[0] * nx + frameWorld[1] * ny + frameWorld[2] * nz;
                        float wy = frameWorld[4] * nx + frameWorld[5] * ny + frameWorld[6] * nz;
                        float wz = frameWorld[8] * nx + frameWorld[9] * ny + frameWorld[10] * nz;
                        Vec3 p0 = Mat4.transform(frameWorld, vertex(frame, i0));
                        if (wx * (eye.x - p0.x) + wy * (eye.y - p0.y) + wz * (eye.z - p0.z) <= 0) continue;
                    }
                }
                MeshData.Material material = f < frame.materials.length
                    ? frame.materials[f] : null;
                float tr = 1, tg = 1, tb = 1;
                if (material != null) {
                    tr = ((material.color >> 16) & 0xFF) / 255f;
                    tg = ((material.color >> 8) & 0xFF) / 255f;
                    tb = (material.color & 0xFF) / 255f;
                }
                // 128 is neutral in the original material call.
                float mr = Math.min(1f, model.materialTint[0] * 2f);
                float mg = Math.min(1f, model.materialTint[1] * 2f);
                float mb = Math.min(1f, model.materialTint[2] * 2f);

                // Gouraud shading: one lit/specular colour per triangle
                // corner, interpolated across the face. Per-face specular on
                // the pig produced a hard white polygon.
                Vec3 p0 = Mat4.transform(frameWorld, vertex(frame, i0));
                Vec3 p1 = Mat4.transform(frameWorld, vertex(frame, i1));
                Vec3 p2 = Mat4.transform(frameWorld, vertex(frame, i2));
                float cx = (p0.x + p1.x + p2.x) / 3f;
                float cy = (p0.y + p1.y + p2.y) / 3f;
                float cz = (p0.z + p1.z + p2.z) / 3f;
                float hx = LIGHT_DIR.x, hy = LIGHT_DIR.y, hz = LIGHT_DIR.z;
                if (model.specularPower > 0.5f) {
                    float vx = eye.x - cx, vy = eye.y - cy, vz = eye.z - cz;
                    float vlen = (float) Math.sqrt(vx * vx + vy * vy + vz * vz);
                    if (vlen > 0.0001f) {
                        vx /= vlen; vy /= vlen; vz /= vlen;
                        float sxh = vx + LIGHT_DIR.x, syh = vy + LIGHT_DIR.y, szh = vz + LIGHT_DIR.z;
                        float hlen = (float) Math.sqrt(sxh * sxh + syh * syh + szh * szh);
                        if (hlen > 0.0001f) {
                            hx = sxh / hlen; hy = syh / hlen; hz = szh / hlen;
                        }
                    }
                }
                for (int k = 0; k < 3; k++) {
                    int ni = frame.faces[o + 3 + k];
                    float nx = 0, ny = 0, nz = -1;
                    if (frame.normals.length >= (ni + 1) * 3) {
                        nx = frame.normals[ni * 3];
                        ny = frame.normals[ni * 3 + 1];
                        nz = frame.normals[ni * 3 + 2];
                        float tx = frameWorld[0] * nx + frameWorld[1] * ny + frameWorld[2] * nz;
                        float ty = frameWorld[4] * nx + frameWorld[5] * ny + frameWorld[6] * nz;
                        float tz = frameWorld[8] * nx + frameWorld[9] * ny + frameWorld[10] * nz;
                        float len = (float) Math.sqrt(tx * tx + ty * ty + tz * tz);
                        if (len > 0.0001f) {
                            nx = tx / len; ny = ty / len; nz = tz / len;
                        }
                    }
                    // The geometry sides sample a dark border strip; the
                    // original art uses a lighter bevel there, so lift them.
                    float sideBoost = mazeLike && Math.abs(ny) < 0.5f ? SIDE_BOOST : 1f;
                    float ndl = nx * LIGHT_DIR.x + ny * LIGHT_DIR.y + nz * LIGHT_DIR.z;
                    if (ndl < 0) ndl = 0;
                    float lit = (0.90f + 0.10f * ndl) * sideBoost;
                    float spec = 0f;
                    if (model.specularPower > 0.5f) {
                        float ndh = nx * hx + ny * hy + nz * hz;
                        if (ndh > 0f) {
                            spec = (float) Math.pow(ndh, model.specularPower);
                        }
                    }
                    cornerR[k] = tr * lit * mr + spec * 0.3f * model.specular[0];
                    cornerG[k] = tg * lit * mg + spec * 0.3f * model.specular[1];
                    cornerB[k] = tb * lit * mb + spec * 0.3f * model.specular[2];
                }

                float u0 = frame.uv.length > i0 * 2 ? frame.uv[i0 * 2] : 0;
                float v0 = frame.uv.length > i0 * 2 + 1 ? frame.uv[i0 * 2 + 1] : 0;
                float u1 = frame.uv.length > i1 * 2 ? frame.uv[i1 * 2] : 0;
                float v1 = frame.uv.length > i1 * 2 + 1 ? frame.uv[i1 * 2 + 1] : 0;
                float u2 = frame.uv.length > i2 * 2 ? frame.uv[i2 * 2] : 0;
                float v2 = frame.uv.length > i2 * 2 + 1 ? frame.uv[i2 * 2 + 1] : 0;
                if (mazeLike) {
                    // The maze mesh's rows are stored flipped relative to the
                    // collision map, so mirror only the texture's v: the
                    // geometry is already placed correctly (2D and 3D agree).
                    v0 = 1.010f - v0; v1 = 1.010f - v1; v2 = 1.010f - v2;
                }
                if (mazeLike && (UV_DU != 0 || UV_DV != 0 || UV_SU != 1 || UV_SV != 1)) {
                    u0 = UV_DU + u0 * UV_SU; u1 = UV_DU + u1 * UV_SU; u2 = UV_DU + u2 * UV_SU;
                    v0 = UV_DV + v0 * UV_SV; v1 = UV_DV + v1 * UV_SV; v2 = UV_DV + v2 * UV_SV;
                }
                int faceNormal = frame.faces[f * 6 + 3];
                boolean mazeSide = mazeLike && frame.normals.length >= (faceNormal + 1) * 3
                        && Math.abs(frame.normals[faceNormal * 3 + 1]) < 0.5f;
                if (sz[i0] <= NEAR || sz[i1] <= NEAR || sz[i2] <= NEAR) {
                    // Clip against the near plane instead of dropping the whole
                    // triangle; the food plane is only two triangles and used
                    // to vanish entirely in the close cameras (keys 6/7).
                    drawClippedTriangle(new Vec3[] { p0, p1, p2 },
                        new float[] { u0, u1, u2 }, new float[] { v0, v1, v2 },
                        cornerR, cornerG, cornerB,
                        eye, forward, right, up, focal, viewW, viewH,
                        texture, model.opacity, model.zBias, keyBlack,
                        mazeSide ? model.sideColor : 0, pixels, depth);
                    continue;
                }
                raster(pixels, depth, viewW, viewH, sx, sy, sz,
                    i0, i1, i2, area, texture, u0, v0, u1, v1, u2, v2,
                    cornerR[0], cornerR[1], cornerR[2],
                    cornerG[0], cornerG[1], cornerG[2],
                    cornerB[0], cornerB[1], cornerB[2],
                    model.opacity, model.zBias, keyBlack,
                    mazeSide ? model.sideColor : 0);
            }
        }
    }

    private static Vec3 vertex(MeshData.Frame frame, int index) {
        return new Vec3(frame.vertices[index * 3], frame.vertices[index * 3 + 1],
                frame.vertices[index * 3 + 2]);
    }

    private static final float[] cornerR = new float[3];
    private static final float[] cornerG = new float[3];
    private static final float[] cornerB = new float[3];

    /** Clips a view-space triangle against the near plane and rasterizes the result. */
    private static void drawClippedTriangle(Vec3[] p, float[] u, float[] v,
                                            float[] r, float[] g, float[] b,
                                            Vec3 eye, Vec3 forward, Vec3 right, Vec3 up,
                                            float focal, int viewW, int viewH,
                                            Texture tex, int opacity, float zBias,
                                            boolean keyBlack, int flatColor,
                                            int[] pixels, float[] depth) {
        float[] z = new float[3];
        for (int i = 0; i < 3; i++) z[i] = p[i].sub(eye).dot(forward);

        Vec3[] cp = new Vec3[5];
        float[] cu = new float[5], cv = new float[5];
        float[] cr = new float[5], cg = new float[5], cb = new float[5], cz = new float[5];
        int count = 0;
        for (int i = 0; i < 3 && count < 5; i++) {
            int j = (i + 1) % 3;
            boolean inI = z[i] >= NEAR;
            boolean inJ = z[j] >= NEAR;
            if (inI) {
                cp[count] = p[i]; cu[count] = u[i]; cv[count] = v[i];
                cr[count] = r[i]; cg[count] = g[i]; cb[count] = b[i];
                cz[count] = z[i];
                count++;
            }
            if (inI != inJ) {
                float t = (NEAR - z[i]) / (z[j] - z[i]);
                t = Math.max(0f, Math.min(1f, t));
                cp[count] = p[i].add(p[j].sub(p[i]).mul(t));
                cu[count] = u[i] + (u[j] - u[i]) * t;
                cv[count] = v[i] + (v[j] - v[i]) * t;
                cr[count] = r[i] + (r[j] - r[i]) * t;
                cg[count] = g[i] + (g[j] - g[i]) * t;
                cb[count] = b[i] + (b[j] - b[i]) * t;
                cz[count] = NEAR + 0.001f;
                count++;
            }
        }
        if (count < 3) return;

        for (int k = 1; k < count - 1; k++) {
            int a = 0, bb = k, c = k + 1;
            float[] sx = new float[3], sy = new float[3], sz = new float[3];
            if (!projectClipped(cp[a], eye, forward, right, up, focal, viewW, viewH, sx, sy, sz, 0)
                || !projectClipped(cp[bb], eye, forward, right, up, focal, viewW, viewH, sx, sy, sz, 1)
                || !projectClipped(cp[c], eye, forward, right, up, focal, viewW, viewH, sx, sy, sz, 2)) {
                continue;
            }
            float area = (sx[1] - sx[0]) * (sy[2] - sy[0])
                       - (sx[2] - sx[0]) * (sy[1] - sy[0]);
            if (Math.abs(area) < 0.0001f) continue;
            raster(pixels, depth, viewW, viewH, sx, sy, sz, 0, 1, 2, area, tex,
                cu[a], cv[a], cu[bb], cv[bb], cu[c], cv[c],
                cr[a], cr[bb], cr[c], cg[a], cg[bb], cg[c], cb[a], cb[bb], cb[c],
                opacity, zBias, keyBlack, flatColor);
        }
    }

    private static boolean projectClipped(Vec3 p, Vec3 eye, Vec3 forward, Vec3 right, Vec3 up,
                                          float focal, int viewW, int viewH,
                                          float[] sx, float[] sy, float[] sz, int index) {
        Vec3 d = p.sub(eye);
        float zv = d.dot(forward);
        sz[index] = zv;
        if (zv <= NEAR * 0.5f) return false;
        sx[index] = viewW * 0.5f + d.dot(right) / zv * focal;
        sy[index] = viewH * 0.5f - d.dot(up) / zv * focal;
        return true;
    }

    private static void raster(int[] pixels, float[] depth, int w, int h,
                               float[] sx, float[] sy, float[] sz,
                               int i0, int i1, int i2, float area,
                               Texture tex,
                               float u0, float v0, float u1, float v1, float u2, float v2,
                               float r0, float r1, float r2,
                               float g0, float g1, float g2,
                               float b0, float b1, float b2,
                               int opacity, float zBias, boolean keyBlack, int flatColor) {
        int minX = Math.max(0, (int) Math.floor(Math.min(sx[i0], Math.min(sx[i1], sx[i2]))));
        int maxX = Math.min(w - 1, (int) Math.ceil(Math.max(sx[i0], Math.max(sx[i1], sx[i2]))));
        int minY = Math.max(0, (int) Math.floor(Math.min(sy[i0], Math.min(sy[i1], sy[i2]))));
        int maxY = Math.min(h - 1, (int) Math.ceil(Math.max(sy[i0], Math.max(sy[i1], sy[i2]))));
        if (minX > maxX || minY > maxY) return;
        float norm = 1f / area;
        float z0 = 1f / sz[i0], z1 = 1f / sz[i1], z2 = 1f / sz[i2];

        float x1 = sx[i1], y1 = sy[i1], x2 = sx[i2], y2 = sy[i2];
        float x0 = sx[i0], y0 = sy[i0];
        // Edge functions for the two barycentric weights, advanced per pixel.
        float px = minX + 0.5f, py = minY + 0.5f;
        float w0 = ((x1 - px) * (y2 - py) - (x2 - px) * (y1 - py)) * norm;
        float w1 = ((x2 - px) * (y0 - py) - (x0 - px) * (y2 - py)) * norm;
        float d0x = (y1 - y2) * norm;
        float d1x = (y2 - y0) * norm;
        float d0y = (x2 - x1) * norm;
        float d1y = (x0 - x2) * norm;

        int keyMask = (keyBlack && tex.w == (tex.w & -tex.w)) ? tex.w - 1 : -1;
        for (int y = minY; y <= maxY; y++) {
            int row = y * w;
            float a0 = w0, a1 = w1;
            for (int x = minX; x <= maxX; x++) {
                float c0 = a0, c1 = a1;
                a0 += d0x;
                a1 += d1x;
                float c2 = 1f - c0 - c1;
                if (c0 < -0.002f || c1 < -0.002f || c2 < -0.002f) continue;
                float invZ = c0 * z0 + c1 * z1 + c2 * z2;
                if (invZ <= 0) continue;
                float z = 1f / invZ;
                // Positive bias pulls decal planes slightly towards the camera.
                float zTest = z - zBias;
                int idx = row + x;
                if (zTest >= depth[idx]) continue;
                float u = (c0 * u0 * z0 + c1 * u1 * z1 + c2 * u2 * z2) * z;
                float v = (c0 * v0 * z0 + c1 * v1 * z1 + c2 * v2 * z2) * z;
                if (keyMask >= 0) {
                    // Most of the food overlay is empty: reject it with one tap.
                    int nx = (int) ((u - (float) Math.floor(u)) * tex.w) & keyMask;
                    int ny = (int) ((v - (float) Math.floor(v)) * tex.h) & keyMask;
                    if ((tex.pixels[ny * tex.w + nx] & 0x00FFFFFF) == 0) continue;
                }
                int c = flatColor != 0 ? flatColor : tex.sample(u, v);
                if ((c >>> 24) < 16) continue;
                float lr = (c0 * r0 * z0 + c1 * r1 * z1 + c2 * r2 * z2) * z;
                float lg = (c0 * g0 * z0 + c1 * g1 * z1 + c2 * g2 * z2) * z;
                float lb = (c0 * b0 * z0 + c1 * b1 * z1 + c2 * b2 * z2) * z;
                int r = (int) (((c >> 16) & 0xFF) * lr);
                int g = (int) (((c >> 8) & 0xFF) * lg);
                int b = (int) ((c & 0xFF) * lb);
                int a = (c >>> 24) * opacity / 255;
                if (a < 16) continue;
                pixels[idx] = (a << 24) | (clamp(r) << 16) | (clamp(g) << 8) | clamp(b);
                depth[idx] = zTest;
            }
            w0 += d0y;
            w1 += d1y;
        }
    }

    private static int clamp(int v) { return v < 0 ? 0 : (v > 255 ? 255 : v); }
}
