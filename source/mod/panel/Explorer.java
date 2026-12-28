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
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.View;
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

    // ---------------------------------------------------------------- called by the mod

    public static synchronized void forget() {
        explored.clear();
        icons.clear();
        full = seen = null;
    }

    public static synchronized void explore(float x, float z, float radius) {
        float[] spot = { x, z, radius };
        explored.add(spot);
        if (seen != null) reveal(new Canvas(seen), spot);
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
        seen = Bitmap.createBitmap(whole.getWidth(), whole.getHeight(), Bitmap.Config.ARGB_8888);
        seen.setPixel(0, 0, whole.getPixel(0, 0)); // the "styled" mark
        Canvas canvas = new Canvas(seen);
        for (float[] spot : explored) reveal(canvas, spot);
        return seen;
    }

    private static float number(Object owner, String name) throws Exception {
        Field f = owner.getClass().getDeclaredField(name);
        f.setAccessible(true);
        return f.getFloat(owner);
    }

    private static final Paint copy = new Paint();
    static { copy.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.SRC)); }

    private static void reveal(Canvas canvas, float[] spot) {
        Path circle = new Path();
        circle.addCircle((spot[0] - minX) * ppu, (spot[1] - minZ) * ppu, spot[2] * ppu, Path.Direction.CW);
        canvas.save();
        canvas.clipPath(circle);
        canvas.drawBitmap(full, 0, 0, copy);
        canvas.restore();
    }

    // ---------------------------------------------------------------- icons

    // 0 start, 1 exit, 2 secret, 3 terminal, 4 checkpoint, 5 weapon, 6 item
    private static final String[] ART = {
        "##.......|#####....|#######..|#########|#######..|#####....|##.......|##.......|##.......",
        "##.....##|###...###|.###.###.|..#####..|...###...|..#####..|.###.###.|###...###|##.....##",
        "....#....|...###...|...###...|#########|.#######.|..#####..|..##.##..|.##...##.|.#.....#.",
        "#########|#.......#|#.##....#|#.......#|#.####..#|#########|...###...|...###...|.#######.",
        "....#....|...###...|..##.##..|.##...##.|##..#..##|.##...##.|..##.##..|...###...|....#....",
        ".........|#########|#########|######.#.|.###.....|.###.....|###......|###......|.........",
        "...###...|..#...#..|.#.###.#.|#.#####.#|#.#####.#|#.#####.#|.#.###.#.|..#...#..|...###...",
    };
    private static final int[] COLOURS = { 0xFF40FF60, 0xFFFF3030, 0xFFFF4AD0, 0xFFFFE640, 0xFF4A9CFF, 0xFFFFFFFF, 0xFF7CFFB0 };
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

    private static View zone, overview, note, info;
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
            public void onClick(View v) { unfold(false); }
        });
        screen.addContentView(overview, new FrameLayout.LayoutParams(-1, -1));

        TextView i = new TextView(context);
        i.setText("i");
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
                + "The map starts dark. You reveal it by moving: everything inside the pentagram's ring is remembered. "
                + "The ring is your reveal radius, and it grows and shrinks with MAP ZOOM so it always shows the true range.\n\n"
                + "The start (green flag) and the exit (red X) are marked from the beginning.\n\n"
                + "Secret places stay off the map until you find them. A secret you take is marked with a pink star. "
                + "Terminals, checkpoints, weapons and items are marked once you have been near.\n\n"
                + "Tap the middle of the map to unfold the whole of what you have explored. Tap again to fold it.\n\n"
                + "TAP TO CLOSE");
        text.setTypeface(font);
        text.setTextSize(17);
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
        if (covered || !inLevel) {
            overview.setVisibility(View.GONE);
            if (covered) note.setVisibility(View.GONE);
        }
    }

    private static void unfold(boolean open) {
        if (open) {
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

        private void include(float x, float z, float r) {
            x0 = Math.min(x0, x - r); x1 = Math.max(x1, x + r);
            z0 = Math.min(z0, z - r); z1 = Math.max(z1, z + r);
        }

        protected void onDraw(Canvas c) {
            int w = getWidth(), h = getHeight();
            c.drawColor(0xFC0B0504);
            synchronized (Explorer.class) {
                x0 = x1 = playerX; z0 = z1 = playerZ;
                for (float[] spot : explored) include(spot[0], spot[1], spot[2]);
                for (float[] icon : icons) include(icon[1], icon[2], 6f);
                float scale = 0.9f * Math.min(w / Math.max(x1 - x0, 220f), (h - 120) / Math.max(z1 - z0, 190f));
                float cx = w / 2f, cy = h / 2f, mx = (x0 + x1) / 2f, mz = (z0 + z1) / 2f;
                if (seen != null) {
                    matrix.setScale(scale / ppu, -scale / ppu);
                    matrix.postTranslate(cx + (minX - mx) * scale, cy - (minZ - mz) * scale);
                    c.drawBitmap(seen, matrix, pixels);
                }
                for (float[] spot : icons) {
                    Bitmap b = icon((int) spot[0]);
                    matrix.setTranslate(-b.getWidth() / 2f, -b.getHeight() / 2f);
                    matrix.postScale(1f, -1f);
                    matrix.postTranslate(cx + (spot[1] - mx) * scale, cy - (spot[2] - mz) * scale);
                    c.drawBitmap(b, matrix, pixels);
                }
                Path me = new Path();
                me.moveTo(0, -24); me.lineTo(17, 18); me.lineTo(0, 9); me.lineTo(-17, 18); me.close();
                c.save();
                c.translate(cx + (playerX - mx) * scale, cy - (playerZ - mz) * scale);
                c.rotate(playerYaw);
                c.drawPath(me, arrow);
                c.restore();
            }
            c.drawText("EXPLORED MAP", w / 2f, 54, words);
            c.drawText("TAP TO FOLD", w / 2f, h - 26, words);
            postInvalidateDelayed(50);
        }
    }
}
