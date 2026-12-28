// The fog of war: a coarse gray mass of tortured souls pressed against each other. All of them moan and writhe;
// some bubble up out of the mass and fold away again. It is one repeating tile, shared by the minimap and the unfolded map, and a black circle closes in around both.
package thorpanel;

import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.ComposeShader;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.os.SystemClock;
import android.view.View;

import java.lang.reflect.Field;

final class Fog {
    private static final int SIZE = 128, ACROSS = 12, DOWN = 10, PIXEL = 12; // tile side, faces each way, screen px per fog px
    private static final int[] ground = new int[SIZE * SIZE], frame = new int[SIZE * SIZE];
    private static final Bitmap tile = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888);
    private static final Matrix matrix = new Matrix();
    static final BitmapShader shader = new BitmapShader(tile, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT);
    private static long drawn;

    static {
        for (int y = 0; y < SIZE; y++)
            for (int x = 0; x < SIZE; x++)
                ground[y * SIZE + x] = (int) (36 + 26 * noise(x, y, 16) + 20 * noise(x, y, 5) + 20 * random(x, y * 131));
    }

    // Black outside a circle, fading in over its rim.
    static RadialGradient circle(float cx, float cy, float radius) {
        return new RadialGradient(cx, cy, radius, new int[] { 0x00000000, 0x00000000, 0xB4030101, 0xFF030101 },
                new float[] { 0f, 0.6f, 0.84f, 1f }, Shader.TileMode.CLAMP);
    }

    // ---------------------------------------------------------------- the minimap

    private static View ringed; // the map whose edge shading has been swapped for the circle
    private static RadialGradient edge, fade;
    private static float faded; // the radius the fog's fade was made for
    private static View walkedFrom; // the map the last position was read from
    private static float lastX, lastZ, slidX, slidY;

    // The app draws its range rings under the map, filled out to the whole screen (RadarStyle.cs), so their paint
    // is the ground the unexplored map shows. Its edge shading lies over the map and becomes the black circle.
    static void minimap(View map) throws Exception {
        int w = map.getWidth(), h = map.getHeight();
        if (w <= 0 || h <= 0 || !map.isShown()) return;
        update();

        Paint vignette = (Paint) field(map, "vignette");
        // The pentagram is drawn onto whatever shading it finds, so it picks the circle up from here.
        if (map != ringed || vignette.getShader() instanceof RadialGradient && vignette.getShader() != edge) {
            ringed = map;
            edge = circle(w / 2f, h / 2f, Math.min(w, h) * 0.53f);
            vignette.setShader(edge);
        }

        // Faces stay upright and slide with the ground as the player walks. Only the steps walked move them, each
        // turned to the screen as it is taken, so turning on the spot leaves them where they are.
        float scale = Math.min(w, h) * number(map, "zoom") / 80f;
        float atX = number(map, "dx"), atZ = number(map, "dz");
        float x = (walkedFrom == map ? lastX - atX : 0f) * scale, y = (walkedFrom == map ? atZ - lastZ : 0f) * scale;
        walkedFrom = map;
        lastX = atX;
        lastZ = atZ;
        Field turning = map.getClass().getDeclaredField("rotateWithPlayer");
        turning.setAccessible(true);
        double turn = turning.getBoolean(map) ? Math.toRadians(-number(map, "dyaw")) : 0;
        slidX = (slidX + (float) (x * Math.cos(turn) - y * Math.sin(turn))) % (SIZE * PIXEL);
        slidY = (slidY + (float) (x * Math.sin(turn) + y * Math.cos(turn))) % (SIZE * PIXEL);
        place(slidX, slidY);
        // The ground reaches as far as the app's widest ring, 40 units; the gray dies away into black inside that.
        float disc = 40f * scale;
        if (disc != faded) {
            faded = disc;
            fade = new RadialGradient(w / 2f, h / 2f, disc, new int[] { 0x000B0504, 0x000B0504, 0xFF0B0504 },
                    new float[] { 0f, 0.5f, 0.98f }, Shader.TileMode.CLAMP);
        }
        // made anew each frame: the pair does not follow the tile as it moves
        ((Paint) field(map, "ringPaint")).setShader(new ComposeShader(shader, fade, PorterDuff.Mode.SRC_OVER));
    }

    static void place(float x, float y) {
        matrix.setScale(PIXEL, PIXEL);
        matrix.postTranslate(x, y);
        shader.setLocalMatrix(matrix);
    }

    private static Object field(Object owner, String name) throws Exception {
        Field f = owner.getClass().getDeclaredField(name);
        f.setAccessible(true);
        return f.get(owner);
    }

    private static float number(Object owner, String name) throws Exception {
        return (Float) field(owner, name);
    }

    // ---------------------------------------------------------------- the faces

    // Redraws the tile, at most about 15 times a second.
    static void update() {
        long now = SystemClock.uptimeMillis();
        if (now - drawn < 66) return;
        drawn = now;
        System.arraycopy(ground, 0, frame, 0, frame.length); // brightness, until the end
        float seconds = (now % 3600000L) / 1000f;
        float across = SIZE / (float) ACROSS, down = SIZE / (float) DOWN;
        // the mass: a face in every place, each lapping over its neighbours, every other row shifted half a face
        for (int n = 0; n < ACROSS * DOWN; n++)
            face((n % ACROSS + (n / ACROSS % 2) * 0.5f + 0.3f * (random(n, 3) - 0.5f)) * across,
                 (n / ACROSS + 0.3f * (random(n, 4) - 0.5f)) * down,
                 6.2f + 1.2f * random(n, 5), -1f, seconds + 7f * random(n, 2));
        // and the ones coming up out of it
        for (int n = 0; n < 24; n++) {
            float period = 4f + 3f * random(n, 11), at = seconds / period + random(n, 12);
            int seed = n * 977 + (int) at;
            float t = (at - (int) at) / 0.88f; // the rest of the turn it stays under
            if (t < 1f) face(SIZE * random(seed, 13), SIZE * random(seed, 14), 6.5f + 1.5f * random(seed, 15),
                             t, seconds + seed);
        }
        for (int i = 0; i < frame.length; i++) frame[i] = gray((frame[i] + 5) / 11 * 11); // a few flat shades
        tile.setPixels(frame, 0, SIZE, 0, 0, SIZE, SIZE);
    }

    // One soul. At a point of its life t (0 to 1) it swells out of the mass, moans, then folds over itself; with t
    // below 0 it is one of those that stay. phase sets its moaning and writhing apart from the others'.
    private static void face(float cx, float cy, float half, float t, float phase) {
        boolean stays = t < 0f;
        float rise = stays ? 1f : Math.min(t / 0.22f, 1f), fold = stays ? 0f : Math.max((t - 0.76f) / 0.24f, 0f);
        rise = rise * rise * (3f - 2f * rise);
        float moan = rise * (0.6f + 0.4f * (float) Math.sin(phase * 2.5f));
        float wide = half * (0.5f + 0.5f * rise), tall = wide * 1.3f;
        float strength = Math.min(rise * 1.4f, 1f) * (1f - fold * fold * fold);
        float crease = -1f + 2f * fold; // everything above this line has been folded down over the rest
        int reach = (int) (tall * 1.15f) + 1, left = Math.round(cx), top = Math.round(cy);
        for (int dy = -reach; dy <= reach; dy++)
            for (int dx = -reach; dx <= reach; dx++) {
                float a = dx / wide, b = dy / tall;
                a += 0.08f * (float) Math.sin(b * 4f + phase * 3f); // it writhes
                float r = a * a + b * b;
                int at = ((top + dy) & (SIZE - 1)) * SIZE + ((left + dx) & (SIZE - 1));
                float flap = 2f * crease - b; // where the flap's back came from
                if (fold > 0f && b >= crease && flap >= -1f && a * a + flap * flap <= 1f) {
                    float back = ground[at] + (b - crease < 0.18f ? 32f : -6f);
                    frame[at] += (int) ((back - frame[at]) * (1f - fold * fold));
                    continue;
                }
                if (r > 1f || b < crease) continue;
                float shade = ground[at] + relief(a, b, r, moan) + (stays ? 0f : 14f);
                frame[at] += (int) ((shade - frame[at]) * strength); // it covers what is under it
            }
    }

    // How much lighter or darker than the sand a soul is, at a point in its own space: -1 to 1 across and down.
    private static float relief(float a, float b, float r, float moan) {
        float side = Math.abs(a);
        // the mouth, drawn long in a moan
        float mx = a / (0.34f - 0.06f * moan), my = (b - 0.5f) / (0.2f + 0.2f * moan);
        float mouth = mx * mx + my * my;
        if (mouth < 1f) return mouth < 0.4f ? -52f : -40f;
        // sunken eyes, their outer corners dragged down
        float ex = side - 0.4f, ey = b + 0.14f - ex * 0.5f;
        float eye = ex * ex / 0.08f + ey * ey / 0.04f;
        if (eye < 1f) return eye < 0.4f ? -52f : -38f;
        if (r > 0.7f) return -24f;                                            // the crease where it meets the next
        float light = 26f - 10f * a - 16f * b;
        if (mouth < 2f || eye < 2.4f) light += 14f;                          // the rims of the hollows
        if (Math.abs(b + 0.48f + side * 0.3f - 0.14f) < 0.1f && side < 0.7f) light += 16f; // brows pulled up
        return light;
    }

    private static int gray(int v) {
        v = v < 0 ? 0 : v > 235 ? 235 : v;
        return 0xFF000000 | v << 16 | v << 8 | (v + v / 9);
    }

    private static int mix(int under, int over, float amount) {
        if (amount >= 1f) return over;
        if (amount <= 0f) return under;
        int k = (int) (amount * 256f);
        int rb = ((under & 0xFF00FF) * (256 - k) + (over & 0xFF00FF) * k) >>> 8 & 0xFF00FF;
        int g = ((under & 0x00FF00) * (256 - k) + (over & 0x00FF00) * k) >>> 8 & 0x00FF00;
        return 0xFF000000 | rb | g;
    }

    private static float random(int a, int b) {
        int h = a * 0x27d4eb2d ^ b * 0x165667b1;
        h = (h ^ (h >>> 15)) * 0x2c1b3c6d;
        return ((h ^ (h >>> 13)) >>> 8 & 0xFFFF) / 65536f;
    }

    // Smooth noise that wraps at the tile's edges.
    private static float noise(int x, int y, int grain) {
        int n = SIZE / grain + (SIZE % grain == 0 ? 0 : 1);
        float step = SIZE / (float) n, fx = x / step, fy = y / step;
        int ix = (int) fx, iy = (int) fy;
        float ax = fx - ix, ay = fy - iy;
        float top = random(ix % n, iy % n * 31 + grain) * (1 - ax) + random((ix + 1) % n, iy % n * 31 + grain) * ax;
        float low = random(ix % n, (iy + 1) % n * 31 + grain) * (1 - ax) + random((ix + 1) % n, (iy + 1) % n * 31 + grain) * ax;
        return top * (1 - ay) + low * ay;
    }
}
