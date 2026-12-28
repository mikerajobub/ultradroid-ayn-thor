// What the player has seen of the level: the fog over the minimap, the full overview that unfolds from it, and the
// note explaining both. The mod (MapMemory.cs) says where the player is and what has been found.
package thorpanel;

import android.app.Presentation;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.widget.FrameLayout;
import android.widget.TextView;

import java.lang.reflect.Field;
import java.util.ArrayList;

public final class Explorer {
    private static final ArrayList<float[]> explored = new ArrayList<>(); // x, z, radius in world units
    private static final ArrayList<float[]> icons = new ArrayList<>();    // kind, x, z
    private static Bitmap full, seen;                                     // the whole styled map, and what shows
    private static float minX, minZ, ppu = 1f;
    private static volatile float playerX, playerZ, playerYaw;
    private static volatile long playerAt;
    private static final ArrayList<float[]> doors = new ArrayList<>();    // closed ones: x0, z0, x1, z1
    private static final int FLOOR = 0xFF190303, DILATE = 36, WALL = 0xFFFF6A1A;            // floor colour; reach into walls, pixels
    private static int[] fullPx, seenPx;
    private static byte[] shown;                                          // pixels the player has seen
    private static int width, height, left, top, right, bottom;           // and the box round them
    private static String geometry = "";
    // One layer per height. The one stood on is drawn sharp; the floors of the others show through out of focus.
    private static final ArrayList<float[]> pits = new ArrayList<>();     // as layers: floor that is a pit
    private static boolean[] pit, sill;
    private static final ArrayList<int[]> fluids = new ArrayList<>();      // layer, kind, x0, z0, x1, z1, ...
    private static byte[] fluid;                                          // of the layer stood on
    private static final ArrayList<int[]> structs = new ArrayList<>();    // layer, x0, z0, x1, z1, ...
    private static byte[] struct;
    private static final ArrayList<int[]> walls = new ArrayList<>();      // layer, x0, z0, x1, z1, ...
    private static byte[] wall;                                           // those that part rooms and halls
    private static final ArrayList<float[]> sills = new ArrayList<>();    // doorways never yet opened
    private static volatile boolean open;                                 // the overview is unfolded
    private static final ArrayList<float[]> layers = new ArrayList<>();   // floor rectangles x0, z0, x1, z1, ...
    private static final java.util.HashMap<Integer, byte[]> masks = new java.util.HashMap<>();
    private static final java.util.HashMap<Integer, Integer> applied = new java.util.HashMap<>();
    private static int layer, gw, gh;
    private static float[] cover;                                         // other layers' floor, per coarse cell
    private static boolean[] lit;                                         // coarse cells that have been in range
    private static final float CELL = 4f;                                 // coarse cell, world units
    private static final int GHOST = 0x8A3A22;

    // ---------------------------------------------------------------- called by the mod

    public static synchronized void forget() {
        explored.clear();
        icons.clear();
        doors.clear();
        full = seen = null;
        fullPx = seenPx = null;
        shown = null;
        geometry = "";
        layers.clear();
        pits.clear();
        pit = sill = null;
        fluid = null;
        fluids.clear();
        struct = null;
        structs.clear();
        wall = null;
        walls.clear();
        sills.clear();
        masks.clear();
        applied.clear();
        layer = 0;
        lit = null;
        secretsFound = secretsTotal = 0;
    }

    // One line per layer: lowest height, highest, then rectangles.
    public static synchronized void setLayers(String text) {
        layers.clear();
        for (String line : text.split("\n")) {
            String[] v = line.trim().split(" ");
            if (v.length < 6) continue;
            float[] rects = new float[v.length - 2];
            for (int i = 2; i < v.length; i++) rects[i - 2] = Float.parseFloat(v[i]);
            layers.add(rects);
        }
    }

    public static synchronized void setLayer(int index) { layer = index; }

    static synchronized boolean hasLayout() { return !layers.isEmpty(); }

    // One line per layer, as setLayers takes them: the parts of its floor that are really pits.
    public static synchronized void setPits(String text) {
        pits.clear();
        for (String line : text.split("\n")) {
            String[] v = line.trim().split(" ");
            float[] rects = new float[Math.max(v.length - 2, 0)];
            for (int i = 2; i < v.length; i++) rects[i - 2] = Float.parseFloat(v[i]);
            pits.add(rects);
        }
    }

    private static void markPits() {
        pit = new boolean[width * height];
        if (layer >= pits.size()) return;
        float[] r = pits.get(layer);
        for (int i = 0; i + 3 < r.length; i += 4) {
            int x0 = Math.max((int) ((r[i] - minX) * ppu), 0), x1 = Math.min((int) Math.ceil((r[i + 2] - minX) * ppu), width);
            int y0 = Math.max((int) ((r[i + 1] - minZ) * ppu), 0), y1 = Math.min((int) Math.ceil((r[i + 3] - minZ) * ppu), height);
            for (int y = y0; y < y1; y++)
                for (int x = x0; x < x1; x++) pit[y * width + x] = true;
        }
    }

    // One line per layer and fluid: layer, kind (water, blood, lava, acid, hot sand), then rectangles.
    public static synchronized void setFluids(String text) {
        fluids.clear();
        for (String line : text.split("\n")) {
            String[] v = line.trim().split(" ");
            if (v.length < 6) continue;
            int[] row = new int[v.length];
            for (int i = 0; i < v.length; i++) row[i] = (int) Float.parseFloat(v[i]);
            fluids.add(row);
        }
    }

    private static void markFluids() {
        fluid = new byte[width * height];
        for (int[] r : fluids) {
            if (r[0] != layer) continue;
            for (int i = 2; i + 3 < r.length; i += 4) fill(fluid, r[i], r[i + 1], r[i + 2], r[i + 3], (byte) r[1]);
        }
    }

    private static void fill(byte[] into, float wx0, float wz0, float wx1, float wz1, byte kind) {
        int x0 = Math.max((int) ((wx0 - minX) * ppu), 0), x1 = Math.min((int) Math.ceil((wx1 - minX) * ppu), width);
        int y0 = Math.max((int) ((wz0 - minZ) * ppu), 0), y1 = Math.min((int) Math.ceil((wz1 - minZ) * ppu), height);
        for (int y = y0; y < y1; y++)
            for (int x = x0; x < x1; x++) into[y * width + x] = kind;
    }

    // One line per layer: layer, then the floor taken by things standing in rooms.
    public static synchronized void setStructs(String text) {
        structs.clear();
        for (String line : text.split("\n")) {
            String[] v = line.trim().split(" ");
            if (v.length < 5) continue;
            int[] row = new int[v.length];
            for (int i = 0; i < v.length; i++) row[i] = (int) Float.parseFloat(v[i]);
            structs.add(row);
        }
        if (seen == null) return; // the picture is not built yet; fog() marks them
        markStructs();
        repaint();             // a structure may have gone from, or come back to, what is already on show
    }

    private static void markStructs() {
        struct = new byte[width * height];
        for (int[] r : structs) {
            if (r[0] != layer) continue;
            for (int i = 1; i + 3 < r.length; i += 4) fill(struct, r[i], r[i + 1], r[i + 2], r[i + 3], (byte) 1);
        }
    }

    // One line per layer: layer, then the walls standing inside it.
    public static synchronized void setWalls(String text) {
        walls.clear();
        for (String line : text.split("\n")) {
            String[] v = line.trim().split(" ");
            if (v.length < 5) continue;
            int[] row = new int[v.length];
            for (int i = 0; i < v.length; i++) row[i] = (int) Float.parseFloat(v[i]);
            walls.add(row);
        }
    }

    private static void markWalls() {
        wall = new byte[width * height];
        for (int[] r : walls) {
            if (r[0] != layer) continue;
            for (int i = 1; i + 3 < r.length; i += 4) fill(wall, r[i], r[i + 1], r[i + 2], r[i + 3], (byte) 1);
        }
    }

    public static synchronized void clearSills() { sills.clear(); }
    public static synchronized void addSill(float x0, float z0, float x1, float z1) { sills.add(new float[] { x0, z0, x1, z1 }); }

    // Repaints what has been seen once the list of unopened doorways has changed.
    public static synchronized void showSills() {
        if (seen == null) return;
        markSills();
        repaint();
    }

    private static void repaint() {
        if (seen == null || right < left) return;
        for (int y = top; y <= bottom; y++)
            for (int x = left; x <= right; x++) {
                int at = y * width + x;
                if (shown[at] != 0) seenPx[at] = paint(x, y, at);
            }
        seenPx[0] = fullPx[0];
        seen.setPixels(seenPx, top * width + left, width, left, top, right - left + 1, bottom - top + 1);
    }

    private static void markSills() {
        sill = new boolean[width * height];
        for (float[] d : sills) {
            int x0 = Math.max((int) ((d[0] - minX) * ppu), 0), x1 = Math.min((int) Math.ceil((d[2] - minX) * ppu), width);
            int y0 = Math.max((int) ((d[1] - minZ) * ppu), 0), y1 = Math.min((int) Math.ceil((d[3] - minZ) * ppu), height);
            for (int y = y0; y < y1; y++)
                for (int x = x0; x < x1; x++) sill[y * width + x] = true;
        }
    }

    // The two or three shades of each fluid: body, glint, deep.
    private static final int[][] SHADES = {
        { 0xFF2260A8, 0xFF5AA5E1, 0xFF1A4A86 }, // water
        { 0xFF70060E, 0xFFAA181E, 0xFF4A0308 }, // blood
        { 0xFFE25408, 0xFFFFBE28, 0xFFA02A04 }, // lava
        { 0xFF428C14, 0xFF9EE83C, 0xFF2C6008 }, // acid
        { 0xFF96703A, 0xFFC4A060, 0xFF7A5A2E }, // hot sand
    };

    // Chunky texels, so that it reads as pixel art; water has ripple lines, the others clots and glints.
    private static int texel(int kind, int x, int y) {
        int size = Math.max(3, Math.round(ppu * 1.2f)), bx = x / size, by = y / size;
        int h = ((bx * 73856093) ^ (by * 19349663)) >>> 7 & 15;
        int[] c = SHADES[kind - 1];
        if (kind == 1) return Math.floorMod(bx + by * 3, 9) < 3 && by % 2 == 0 ? c[1] : h < 3 ? c[2] : c[0];
        return h < 3 ? c[1] : h > 12 ? c[2] : c[0];
    }

    // What shows of a seen floor pixel: an unopened doorway, a fluid, or a pit striped like a hazard.
    // (The reveal still reads all of them as floor.)
    private static int paint(int x, int y, int at) {
        if (fullPx[at] != FLOOR) return fullPx[at];
        if (sill != null && sill[at]) return 0xFFD8D8E8;
        if (wall != null && wall[at] != 0) return 0xFFC0561E; // a little under the outline's orange
        if (fluid != null && fluid[at] > 0 && fluid[at] <= SHADES.length) return texel(fluid[at], x, y);
        if (pit != null && pit[at]) return Math.floorMod(x + y, 12) < 6 ? 0xFFC8901A : 0xFF140A04;
        if (struct != null && struct[at] != 0) return 0xFF45211A; // a muted shade, no outline
        return fullPx[at];
    }

    public static synchronized void explore(float x, float z, float radius) {
        float[] spot = { x, z, radius };
        explored.add(spot);
        if (lit != null) light(spot);
        if (seen != null) {
            reveal(spot, true);
            applied.put(layer, explored.size());
        }
    }

    public static synchronized void clearDoors() { doors.clear(); }
    public static synchronized void addDoor(float x0, float z0, float x1, float z1) { doors.add(new float[] { x0, z0, x1, z1 }); }

    public static synchronized boolean isSeen(float x, float z) {
        if (shown == null) return false;
        int px = (int) ((x - minX) * ppu), py = (int) ((z - minZ) * ppu);
        if (px < 0 || py < 0 || px >= width || py >= height) return false;
        for (byte[] mask : masks.values()) if (mask[py * width + px] != 0) return true;
        return false;
    }
    public static void player(float x, float z, float yaw) {
        playerX = x; playerZ = z; playerYaw = yaw;
        playerAt = SystemClock.uptimeMillis();
    }

    public static synchronized void clearIcons() { icons.clear(); }
    public static synchronized void addIcon(int kind, float x, float z) { icons.add(new float[] { kind, x, z }); }

    // ---------------------------------------------------------------- fog

    // Takes the whole styled map and returns the picture to show: only what has been explored.
    static synchronized Bitmap fog(Object view, Bitmap whole) throws Exception {
        full = whole;
        minX = number(view, "mapMinX");
        minZ = number(view, "mapMinZ");
        ppu = number(view, "ppu");
        width = whole.getWidth();
        height = whole.getHeight();
        fullPx = new int[width * height];
        whole.getPixels(fullPx, 0, width, 0, 0, width, height);
        seenPx = new int[width * height];
        String now = width + " " + height + " " + minX + " " + minZ + " " + ppu;
        if (!now.equals(geometry)) {
            geometry = now;
            masks.clear();
            applied.clear();
            left = width; top = height; right = bottom = 0;
            gw = (int) (width / ppu / CELL) + 2;
            gh = (int) (height / ppu / CELL) + 2;
            lit = new boolean[gw * gh];
            for (float[] spot : explored) light(spot);
        }
        cover = others();
        markPits();
        markFluids();
        markStructs();
        markWalls();
        markSills();
        shown = masks.get(layer);
        if (shown == null) masks.put(layer, shown = new byte[width * height]);
        // landing on a layer brings into focus what had been in range of it from elsewhere
        Integer done = applied.get(layer);
        for (int i = done == null ? 0 : done; i < explored.size(); i += 3) reveal(explored.get(i), false);
        if (!explored.isEmpty()) reveal(explored.get(explored.size() - 1), false); // a secret place may be new
        applied.put(layer, explored.size());
        for (int y = 0, i = 0; y < height; y++)
            for (int x = 0; x < width; x++, i++) seenPx[i] = shown[i] != 0 || pit[i] && anywhere(i) ? paint(x, y, i) : ghost(x, y);
        seenPx[0] = fullPx[0]; // the "styled" mark
        seen = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        seen.setPixels(seenPx, 0, width, 0, 0, width, height);
        return seen;
    }

    private static boolean anywhere(int at) {
        for (byte[] mask : masks.values()) if (mask[at] != 0) return true;
        return false;
    }

    private static float number(Object owner, String name) throws Exception {
        Field f = owner.getClass().getDeclaredField(name);
        f.setAccessible(true);
        return f.getFloat(owner);
    }

    // How much of each coarse cell is floor on a layer other than the one stood on.
    private static float[] others() {
        float[] out = new float[gw * gh], own = new float[gw * gh];
        for (int n = 0; n < layers.size(); n++) {
            float[] r = layers.get(n), into = n == layer ? own : out;
            float[] one = new float[gw * gh];
            for (int i = 0; i + 3 < r.length; i += 4)
                for (float z = r[i + 1]; z < r[i + 3]; z += 2f)
                    for (float x = r[i]; x < r[i + 2]; x += 2f) {
                        int cx = (int) ((x - minX) / CELL), cz = (int) ((z - minZ) / CELL);
                        if (cx >= 0 && cz >= 0 && cx < gw && cz < gh) one[cz * gw + cx] += 4f / (CELL * CELL);
                    }
            for (int i = 0; i < one.length; i++) into[i] = Math.max(into[i], Math.min(one[i], 1f));
        }
        for (int i = 0; i < out.length; i++) out[i] = Math.max(0f, out[i] - own[i]);
        return out;
    }

    // Puts the cells inside a spot's ring in range, unless a closed door is in the way.
    private static void light(float[] spot) {
        float r = spot[2];
        int x0 = Math.max((int) ((spot[0] - r - minX) / CELL), 0), x1 = Math.min((int) ((spot[0] + r - minX) / CELL), gw - 1);
        int z0 = Math.max((int) ((spot[1] - r - minZ) / CELL), 0), z1 = Math.min((int) ((spot[1] + r - minZ) / CELL), gh - 1);
        for (int cz = z0; cz <= z1; cz++)
            for (int cx = x0; cx <= x1; cx++) {
                float x = minX + (cx + 0.5f) * CELL, z = minZ + (cz + 0.5f) * CELL;
                if (lit[cz * gw + cx] || (x - spot[0]) * (x - spot[0]) + (z - spot[1]) * (z - spot[1]) > r * r) continue;
                if (!barred(spot[0], spot[1], x, z)) lit[cz * gw + cx] = true;
            }
    }

    private static boolean barred(float x0, float z0, float x1, float z1) {
        for (float[] d : doors) {
            if (x0 > d[0] && x0 < d[2] && z0 > d[1] && z0 < d[3]) continue; // standing in it
            float from = 0f, to = 1f, dx = x1 - x0, dz = z1 - z0;
            for (int side = 0; side < 4 && from <= to; side++) {
                float p = side == 0 ? -dx : side == 1 ? dx : side == 2 ? -dz : dz;
                float q = side == 0 ? x0 - d[0] : side == 1 ? d[2] - x0 : side == 2 ? z0 - d[1] : d[3] - z0;
                if (p == 0f) { if (q < 0f) from = 2f; }
                else if (p < 0f) from = Math.max(from, q / p);
                else to = Math.min(to, q / p);
            }
            if (from <= to) return true;
        }
        return false;
    }

    // The out-of-focus picture of the other layers at a pixel: coarse cells, blended into each other.
    private static int ghost(int px, int py) {
        if (lit == null || layers.size() < 2) return 0;
        float fx = px / ppu / CELL - 0.5f, fy = py / ppu / CELL - 0.5f;
        int cx = (int) Math.floor(fx), cy = (int) Math.floor(fy);
        float ax = fx - cx, ay = fy - cy, sum = 0f;
        for (int k = 0; k < 4; k++) {
            int x = cx + (k & 1), y = cy + (k >> 1);
            if (x < 0 || y < 0 || x >= gw || y >= gh || !lit[y * gw + x]) continue;
            sum += cover[y * gw + x] * ((k & 1) == 0 ? 1f - ax : ax) * ((k >> 1) == 0 ? 1f - ay : ay);
        }
        int alpha = (int) (sum * 170f);
        return alpha <= 0 ? 0 : alpha << 24 | GHOST;
    }

    // The doorway often shows wider on the map than the door that bars it, so a shut door also casts a shadow:
    // nothing is revealed along a line that crosses it, or the SHADE units of wall on either side of it.
    private static final float SHADE = 15f;

    // Those lines for the doors near a spot, in map pixels. (A door at an angle is a chain of squares: no line.)
    private static ArrayList<float[]> shades(float[] spot) {
        ArrayList<float[]> out = new ArrayList<>();
        for (float[] d : doors) {
            float w = d[2] - d[0], h = d[3] - d[1], mx = (d[0] + d[2]) / 2f, mz = (d[1] + d[3]) / 2f;
            if (Math.abs(w - h) < 2f || Math.hypot(mx - spot[0], mz - spot[1]) > spot[2] + Math.max(w, h)) continue;
            out.add(w > h
                    ? new float[] { (d[0] - SHADE - minX) * ppu, (mz - minZ) * ppu, (d[2] + SHADE - minX) * ppu, (mz - minZ) * ppu }
                    : new float[] { (mx - minX) * ppu, (d[1] - SHADE - minZ) * ppu, (mx - minX) * ppu, (d[3] + SHADE - minZ) * ppu });
        }
        return out;
    }

    private static boolean shaded(ArrayList<float[]> shades, float x0, float y0, float x1, float y1) {
        for (float[] s : shades)
            if (side(s[0], s[1], s[2], s[3], x0, y0) * side(s[0], s[1], s[2], s[3], x1, y1) < 0f
                    && side(x0, y0, x1, y1, s[0], s[1]) * side(x0, y0, x1, y1, s[2], s[3]) < 0f) return true;
        return false;
    }

    private static float side(float ax, float ay, float bx, float by, float px, float py) {
        return (bx - ax) * (py - ay) - (by - ay) * (px - ax);
    }

    // Marks what can be seen from a spot: the floor reachable inside the ring without crossing a closed door, and
    // the walls (and their haze) round that floor.
    private static void reveal(float[] spot, boolean draw) {
        int cx = (int) ((spot[0] - minX) * ppu), cy = (int) ((spot[1] - minZ) * ppu), r = (int) (spot[2] * ppu);
        int x0 = Math.max(cx - r, 0), x1 = Math.min(cx + r, width - 1), y0 = Math.max(cy - r, 0), y1 = Math.min(cy + r, height - 1);
        if (x0 > x1 || y0 > y1) return;
        if (draw) {
            for (int y = y0; y <= y1; y++)
                for (int x = x0; x <= x1; x++) if (shown[y * width + x] == 0) seenPx[y * width + x] = ghost(x, y);
            seen.setPixels(seenPx, y0 * width + x0, width, x0, y0, x1 - x0 + 1, y1 - y0 + 1);
        }
        int w = x1 - x0 + 1, h = y1 - y0 + 1;
        byte[] state = new byte[w * h]; // 1 door, 2 reached, 3 its walls, 4 belongs to floor not reached
        // a shut door bars even from right beside it: the start pixel is the nearest one clear of it
        for (float[] d : doors) {
            for (int y = Math.max((int) ((d[1] - minZ) * ppu), y0); y <= Math.min((int) ((d[3] - minZ) * ppu), y1); y++)
                for (int x = Math.max((int) ((d[0] - minX) * ppu), x0); x <= Math.min((int) ((d[2] - minX) * ppu), x1); x++)
                    state[(y - y0) * w + x - x0] = 1;
        }

        // the floor pixel to start from: the player may be on an outline
        int start = -1, best = 101;
        for (int y = Math.max(cy - 10, y0); y <= Math.min(cy + 10, y1); y++)
            for (int x = Math.max(cx - 10, x0); x <= Math.min(cx + 10, x1); x++) {
                int far = (x - cx) * (x - cx) + (y - cy) * (y - cy);
                if (far < best && fullPx[y * width + x] == FLOOR && state[(y - y0) * w + x - x0] == 0) { best = far; start = (y - y0) * w + x - x0; }
            }
        if (start < 0) return; // in the air over nothing

        ArrayList<float[]> shades = shades(spot);
        int[] queue = new int[w * h];
        int head = 0, tail = 0;
        queue[tail++] = start;
        state[start] = 2;
        while (head < tail) {
            int i = queue[head++], x = i % w, y = i / w;
            for (int k = 0; k < 4; k++) {
                int nx = x + (k == 0 ? 1 : k == 1 ? -1 : 0), ny = y + (k == 2 ? 1 : k == 3 ? -1 : 0);
                if (nx < 0 || ny < 0 || nx >= w || ny >= h) continue;
                int n = ny * w + nx, dx = nx + x0 - cx, dy = ny + y0 - cy;
                if (state[n] != 0 || dx * dx + dy * dy > r * r || fullPx[(ny + y0) * width + nx + x0] != FLOOR) continue;
                if (shaded(shades, cx, cy, nx + x0, ny + y0)) continue;
                state[n] = 2;
                queue[tail++] = n;
            }
        }
        // Out from that floor into whatever is not floor, a few pixels. Floor not reached (behind a door, say) claims
        // what is nearer to itself at the same pace, so that nothing of its walls or their glow is given away.
        int[] hidden = new int[w * h];
        int far = 0, next = 0;
        for (int y = 0, i = 0; y < h; y++)
            for (int x = 0; x < w; x++, i++) {
                int at = (y + y0) * width + x + x0;
                if (state[i] == 0 && shown[at] == 0 && fullPx[at] == FLOOR) { state[i] = 4; hidden[far++] = i; }
            }
        int ring = 0;
        for (int step = 0; step < DILATE && ring < tail; step++) {
            int end = tail;
            for (; ring < end; ring++) {
                int i = queue[ring], x = i % w, y = i / w;
                for (int k = 0; k < 8; k++) {
                    int nx = x + (k == 0 || k == 4 || k == 5 ? 1 : k == 1 || k == 6 || k == 7 ? -1 : 0);
                    int ny = y + (k == 2 || k == 4 || k == 6 ? 1 : k == 3 || k == 5 || k == 7 ? -1 : 0);
                    if (nx < 0 || ny < 0 || nx >= w || ny >= h) continue;
                    int n = ny * w + nx;
                    if (state[n] == 2 || state[n] == 3 || state[n] == 4 || fullPx[(ny + y0) * width + nx + x0] == FLOOR && state[n] != 1) continue;
                    // from the haze, never on into a wall line: that one belongs to another room
                    if (fullPx[(ny + y0) * width + nx + x0] == WALL && state[i] == 3 && fullPx[(y + y0) * width + x + x0] != WALL) continue;
                    if (state[n] == 0) queue[tail++] = n; // a door shows its near side and goes no further
                    state[n] = 3;
                }
            }
            for (int end2 = far; next < end2; next++) {
                int i = hidden[next], x = i % w, y = i / w;
                for (int k = 0; k < 8; k++) {
                    int nx = x + (k == 0 || k == 4 || k == 5 ? 1 : k == 1 || k == 6 || k == 7 ? -1 : 0);
                    int ny = y + (k == 2 || k == 4 || k == 6 ? 1 : k == 3 || k == 5 || k == 7 ? -1 : 0);
                    if (nx < 0 || ny < 0 || nx >= w || ny >= h) continue;
                    int n = ny * w + nx;
                    if (state[n] != 0 || fullPx[(ny + y0) * width + nx + x0] == FLOOR) continue;
                    state[n] = 4;
                    hidden[far++] = n;
                }
            }
        }
        // a doorway that shows at all shows whole
        for (float[] d : sills) {
            int ax = Math.max((int) ((d[0] - minX) * ppu), x0), bx = Math.min((int) ((d[2] - minX) * ppu), x1);
            int ay = Math.max((int) ((d[1] - minZ) * ppu), y0), by = Math.min((int) ((d[3] - minZ) * ppu), y1);
            boolean touched = false;
            for (int y = ay; y <= by && !touched; y++)
                for (int x = ax; x <= bx && !touched; x++) touched = state[(y - y0) * w + x - x0] == 2 || state[(y - y0) * w + x - x0] == 3;
            if (!touched) continue;
            for (int y = ay; y <= by; y++)
                for (int x = ax; x <= bx; x++) {
                    int n = (y - y0) * w + x - x0;
                    if (state[n] == 2 || state[n] == 3 || fullPx[y * width + x] != FLOOR) continue;
                    state[n] = 3;
                    queue[tail++] = n;
                }
        }
        for (int i = 0; i < tail; i++) {
            int x = queue[i] % w + x0, y = queue[i] / w + y0, at = y * width + x;
            shown[at] = 1;
            if (draw) seenPx[at] = paint(x, y, at);
            left = Math.min(left, x); right = Math.max(right, x);
            top = Math.min(top, y); bottom = Math.max(bottom, y);
        }
        if (draw) seen.setPixels(seenPx, y0 * width + x0, width, x0, y0, w, h);
    }
    // ---------------------------------------------------------------- icons

    // 0 start, 1 exit, 2 secret, 3 terminal, 4 checkpoint, 5 weapon, 6 item, 7 jump pad, 8 elevator, 9 moving platform
    private static final String[] ART = {
        "...###...|...###...|...###...|...###...|...###...|#########|#########|...###...|...###...",
        "#.......#|##.....##|.#######.|#########|#..###..#|#..###..#|####.####|.#######.|..#.#.#..",
        "##.....##|.##...##.|#########|.##...##.|..#...#..|..##.##..|...###...|...###...|....#....",
        "#########|#.......#|#.##....#|#.......#|#.####..#|#########|...###...|...###...|.#######.",
        "....#....|...###...|..##.##..|.##...##.|##..#..##|.##...##.|..##.##..|...###...|....#....",
        ".........|#########|#########|######.#.|.###.....|.###.....|###......|###......|.........",
        "...###...|..#...#..|.#.###.#.|#.#####.#|#.#####.#|#.#####.#|.#.###.#.|..#...#..|...###...",
        "....#....|...###...|..#.#.#..|....#....|...###...|..#.#.#..|.........|#########|#########",
        "....#....|...###...|..#####..|.#######.|.........|.#######.|..#####..|...###...|....#....",
        "..#...#..|.##...##.|#########|.##...##.|..#...#..|.........|#########|#########|.........",
    };
    private static final int[] COLOURS = { 0xFFFF9A20, 0xFFFF3030, 0xFFFF4AD0, 0xFFFFE640, 0xFF4A9CFF, 0xFFFFFFFF, 0xFF7CFFB0, 0xFF40E0FF, 0xFFB080FF, 0xFFFFB060 };
    private static final Bitmap[] made = new Bitmap[ART.length];
    private static final int DOT = 4; // picture pixels per art pixel, as the enemy markers have it

    // Upside down, because the map's picture is flipped onto the screen.
    public static Bitmap icon(int kind) {
        if (made[kind] != null) return made[kind];
        String[] art = ART[kind].split("\\|");
        int size = (art.length + 2) * DOT;
        Bitmap b = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        Paint p = new Paint();
        for (int pass = 0; pass < 2; pass++) {
            p.setColor(pass == 0 ? 0xFF0B0504 : COLOURS[kind]);
            int grow = pass == 0 ? DOT : 0;
            for (int row = 0; row < art.length; row++)
                for (int col = 0; col < art.length; col++) {
                    if (art[row].charAt(col) != '#') continue;
                    int left = (col + 1) * DOT, top = (art.length - row) * DOT;
                    c.drawRect(left - grow, top - grow, left + DOT + grow, top + DOT + grow, p);
                }
        }
        return made[kind] = b;
    }

    // ---------------------------------------------------------------- overview and note

    private static View zone, note, info;
    private static Overview overview;
    private static boolean atTop = true; // where the "i" sits: the corner in menus, under the weapon box in a level

    static void attach(Presentation screen, Typeface font) {
        Context context = screen.getContext();

        zone = new View(context); // the middle of the minimap: tap to unfold
        zone.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { unfold(true); }
        });
        zone.setVisibility(View.GONE);
        screen.addContentView(zone, new FrameLayout.LayoutParams(420, 420, Gravity.CENTER));

        overview = new Overview(context, font);
        overview.setVisibility(View.GONE);
        overview.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { if (!ThorPanel.closeSettings()) unfold(false); }
        });
        screen.addContentView(overview, new FrameLayout.LayoutParams(-1, -1));

        TextView i = new TextView(context);
        i.setText("I"); // the game's font: its capitals are what the rest of the screen wears
        i.setTypeface(font);
        i.setTextSize(20);
        i.setTextColor(0xFFF2E6D0);
        i.setGravity(Gravity.CENTER);
        GradientDrawable round = new GradientDrawable();
        round.setShape(GradientDrawable.OVAL);
        round.setColor(0xE00B0504);
        round.setStroke(4, 0xFFFF6A1A);
        i.setBackground(round);
        i.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { note.setVisibility(View.VISIBLE); }
        });
        info = i;
        atTop = true;
        screen.addContentView(info, place(true));

        TextView text = new TextView(context);
        text.setText("MAP MEMORY\n\n"
                + "Move to clear the fog. The ring shows how far you see.\n\n"
                + "Pale bars are doors you have not opened. Stripes are deadly pits.\n\n"
                + "Tap the map to enlarge it and pause.\n\n"
                + "TAP TO CLOSE");
        text.setTypeface(font);
        text.setTextSize(25);
        text.setTextColor(0xFFF2E6D0);
        text.setGravity(Gravity.CENTER);
        text.setPadding(70, 40, 70, 40);
        text.setBackgroundColor(0xF80B0504);
        text.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { v.setVisibility(View.GONE); }
        });
        text.setVisibility(View.GONE);
        note = text;
        screen.addContentView(note, new FrameLayout.LayoutParams(-1, -1));
    }

    private static FrameLayout.LayoutParams place(boolean corner) {
        FrameLayout.LayoutParams p = new FrameLayout.LayoutParams(72, 72, Gravity.TOP | Gravity.RIGHT);
        p.setMargins(0, corner ? 24 : 292, 28, 0);
        return p;
    }

    // Called a few times a second by the panel: what may show right now.
    static void update(boolean covered, boolean menuOpen) {
        if (info == null) return;
        boolean inLevel = SystemClock.uptimeMillis() - playerAt < 600;
        if (atTop == inLevel) {
            atTop = !inLevel;
            info.setLayoutParams(place(atTop));
        }
        info.setVisibility(covered || overview.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE);
        zone.setVisibility(inLevel && !covered && !menuOpen ? View.VISIBLE : View.GONE);
        // the settings, opened over the enlarged map, leave it (and the pause) as it is
        if (covered || !inLevel) {
            overview.setVisibility(View.GONE);
            open = false;
            if (covered) note.setVisibility(View.GONE);
        }
    }

    private static volatile int secretsFound, secretsTotal;               // the level's own count
    public static void setSecrets(int found, int total) { secretsFound = found; secretsTotal = total; }
    static String tally() { return secretsTotal > 0 ? "   SECRETS " + secretsFound + "/" + secretsTotal : ""; }

    public static int isOpen() { return open ? 1 : 0; }
    public static void deploy() { ThorPanel.deploy(); }
    public static void loading(int on) { ThorPanel.loading = on != 0; }
    public static int holds() { return open || ThorPanel.settingsOpen() ? 1 : 0; } // the game waits for either // the mod holds the game still meanwhile

    public static void fold() {
        if (overview != null) overview.post(new Runnable() {
            public void run() {
                ThorPanel.closeSettings();
                if (open) unfold(false);
            }
        });
    }

    private static void unfold(boolean wanted) {
        open = wanted;
        if (wanted) {
            overview.panX = overview.panY = 0f; // it opens showing everything
            overview.zoom = 1f;
            overview.setVisibility(View.VISIBLE);
            overview.setScaleX(0.3f);
            overview.setScaleY(0.3f);
            overview.setAlpha(0f);
            overview.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(220).withEndAction(null).start();
            info.setVisibility(View.GONE);
        } else {
            overview.animate().scaleX(0.3f).scaleY(0.3f).alpha(0f).setDuration(180).withEndAction(new Runnable() {
                public void run() { overview.setVisibility(View.GONE); }
            }).start();
        }
    }

    // North up, fitted to everything explored (and the start and exit), never closer than a few minimaps across.
    private static final class Overview extends View {
        private final Paint pixels = new Paint(), words = new Paint(), arrow = new Paint();
        private final Matrix matrix = new Matrix();
        private final Paint fog = new Paint(), dark = new Paint();
        private int darkened; // the size the black circle was made for

        Overview(Context context, Typeface font) {
            super(context);
            pixels.setFilterBitmap(false);
            words.setTypeface(font);
            words.setTextSize(34);
            words.setTextAlign(Paint.Align.CENTER);
            words.setColor(0xFFFF6A1A);
            arrow.setColor(0xFFF2E6D0);
        }

        private float x0, x1, z0, z1;
        private float panX, panY, reachX, reachY; // how far it has been dragged, and may be
        private float downX, downY, lastX, lastY, meX, meY; // me: where the player was last drawn
        private boolean dragging, pinched;
        private float zoom = 1f, gap;      // how far it is zoomed in; the distance between two fingers
        private int press;                 // 1 the + button, -1 the - button
        private final Paint button = new Paint();

        // Zooms about the middle of the screen, keeping what is there in place.
        private void zoomBy(float by) {
            float next = Math.max(1f, Math.min(6f, zoom * by)), k = next / zoom;
            float mex = meX - getWidth() / 2f, mey = meY - getHeight() / 2f;
            panX = mex - (mex - panX) * k;
            panY = mey - (mey - panY) * k;
            zoom = next;
            invalidate();
        }

        // Which of the two buttons, bottom right, is under a point of this view.
        private int buttonAt(float x, float y) {
            if (x < getWidth() - 150f) return 0;
            if (y > getHeight() - 170f && y < getHeight() - 40f) return -1;
            if (y > getHeight() - 310f && y <= getHeight() - 180f) return 1;
            return 0;
        }

        // A finger that moves drags the map; one that stays put folds it.
        @Override public boolean onTouchEvent(MotionEvent e) {
            float x = e.getRawX(), y = e.getRawY();
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downX = lastX = x;
                    downY = lastY = y;
                    dragging = pinched = false;
                    press = buttonAt(e.getX(), e.getY());
                    return true;
                case MotionEvent.ACTION_POINTER_DOWN:
                    pinched = true;
                    press = 0;
                    gap = spread(e);
                    return true;
                case MotionEvent.ACTION_MOVE:
                    if (e.getPointerCount() > 1) {
                        float apart = spread(e);
                        if (gap > 10f && apart > 10f) zoomBy(apart / gap);
                        gap = apart;
                        return true;
                    }
                    if (pinched || press != 0) return true; // a lifted pinch or a button does not drag
                    if (!dragging && Math.hypot(x - downX, y - downY) > ViewConfiguration.get(getContext()).getScaledTouchSlop())
                        dragging = true;
                    if (dragging) {
                        panX = Math.max(-reachX, Math.min(reachX, panX + x - lastX));
                        panY = Math.max(-reachY, Math.min(reachY, panY + y - lastY));
                        invalidate();
                    }
                    lastX = x;
                    lastY = y;
                    return true;
                case MotionEvent.ACTION_UP:
                    if (press != 0) { if (buttonAt(e.getX(), e.getY()) == press) zoomBy(press > 0 ? 1.5f : 1f / 1.5f); }
                    else if (!dragging && !pinched) performClick();
                    return true;
                default:
                    return true;
            }
        }

        private static float spread(MotionEvent e) {
            return (float) Math.hypot(e.getX(0) - e.getX(1), e.getY(0) - e.getY(1));
        }

        private void include(float x, float z, float r) {
            x0 = Math.min(x0, x - r); x1 = Math.max(x1, x + r);
            z0 = Math.min(z0, z - r); z1 = Math.max(z1, z + r);
        }

        protected void onDraw(Canvas c) {
            int w = getWidth(), h = getHeight();
            float radius = Math.min(w, h) / 2f;
            if (darkened != w * 10000 + h) {
                darkened = w * 10000 + h;
                dark.setShader(Fog.circle(w / 2f, h / 2f, radius));
            }
            Fog.update(); // the fog of war
            Fog.place(panX, panY); // the fog moves with the ground
            fog.setShader(Fog.shader);
            c.drawRect(0f, 0f, w, h, fog);
            synchronized (Explorer.class) {
                x0 = x1 = playerX; z0 = z1 = playerZ;
                if (right > left && ppu > 0) {
                    include(minX + left / ppu, minZ + top / ppu, 0f);
                    include(minX + right / ppu, minZ + bottom / ppu, 0f);
                }
                for (float[] icon : icons) include(icon[1], icon[2], 6f);
                // all of it inside the circle
                float scale = 1.7f * radius / (float) Math.hypot(Math.max(x1 - x0, 220f), Math.max(z1 - z0, 190f)) * zoom;
                // far enough to bring any edge of the map to the middle
                reachX = Math.max((x1 - x0) * scale / 2f, 200f);
                reachY = Math.max((z1 - z0) * scale / 2f, 200f);
                float cx = w / 2f + panX, cy = h / 2f + panY, mx = (x0 + x1) / 2f, mz = (z0 + z1) / 2f;
                if (seen != null) {
                    matrix.setScale(scale / ppu, -scale / ppu);
                    matrix.postTranslate(cx + (minX - mx) * scale, cy - (minZ - mz) * scale);
                    c.drawBitmap(seen, matrix, pixels);
                }
                c.drawRect(0f, 0f, w, h, dark);
                for (float[] spot : icons) {
                    Bitmap b = icon((int) spot[0]);
                    matrix.setTranslate(-b.getWidth() / 2f, -b.getHeight() / 2f);
                    matrix.postScale(1f, -1f);
                    matrix.postTranslate(cx + (spot[1] - mx) * scale, cy - (spot[2] - mz) * scale);
                    c.drawBitmap(b, matrix, pixels);
                }
                meX = cx + (playerX - mx) * scale;
                meY = cy - (playerZ - mz) * scale;
                Path me = new Path();
                me.moveTo(0, -24); me.lineTo(17, 18); me.lineTo(0, 9); me.lineTo(-17, 18); me.close();
                c.save();
                c.translate(cx + (playerX - mx) * scale, cy - (playerZ - mz) * scale);
                c.rotate(playerYaw);
                c.drawPath(me, arrow);
                c.restore();
            }
            c.drawText("EXPLORED MAP", w / 2f, 54, words);
            for (int sign = 1; sign >= -1; sign -= 2) { // the zoom buttons, where buttonAt looks for them
                float bx = w - 85f, by = sign > 0 ? h - 245f : h - 105f;
                button.setColor(0xE00B0504);
                c.drawCircle(bx, by, 56f, button);
                button.setColor(press == sign ? 0xFFF2E6D0 : 0xFFFF6A1A);
                c.drawRect(bx - 28f, by - 6f, bx + 28f, by + 6f, button);
                if (sign > 0) c.drawRect(bx - 6f, by - 28f, bx + 6f, by + 28f, button);
            }
            postInvalidateDelayed(50);
        }
    }
}
