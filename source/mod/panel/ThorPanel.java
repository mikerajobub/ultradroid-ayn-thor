package thorpanel;

import android.app.Presentation;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;
import java.lang.reflect.Field;

/**
 * Settings sliders on the bottom screen. Loaded by the mod at run time, so the
 * installed game does not have to be rebuilt. The sliders are offered only while the map is away (menus and
 * pause); during play the screen ignores touch, as before.
 */
public final class ThorPanel {
    private static volatile int aim = 40, sensX = 100, sensY = 100, mapZoom = 85, dotSize = 100, markSize = 100, markStyle = 0, markColor = 0, mapRotate = 1;
    private static final int[] COLORS = { 0xFFFFAA00, 0xFFFF3030, 0xFFFFE640, 0xFF40FF60, 0xFF00F6FF, 0xFFFF4AD0, 0xFFFFFFFF };
    private static final int STYLES = 4, PIXELS = 48;
    private static final android.widget.ImageView[] styleViews = new android.widget.ImageView[STYLES];
    private static final View[] colorViews = new View[COLORS.length];
    private static final Handler ui = new Handler(Looper.getMainLooper());
    private static Presentation screen;
    private static TextView button;
    private static LinearLayout panel;
    private static SharedPreferences saved;
    private static Typeface font = Typeface.MONOSPACE;

    private static volatile boolean covered; // a splash or loading picture is up
    public static void cover(int on) { covered = on != 0; }
    public static int aim() { return aim; }
    public static int sensX() { return sensX; }
    public static int sensY() { return sensY; }
    public static int mapZoom() { return mapZoom; }
    public static int dotSize() { return dotSize; }
    public static int markSize() { return markSize; }
    public static int markStyle() { return markStyle; }
    public static int markColor() { return COLORS[markColor]; }
    public static int mapRotate() { return mapRotate; }

    public static void attach(final Object presentation) {
        ui.post(new Runnable() {
            public void run() {
                if (presentation == screen) return;
                try {
                    build((Presentation) presentation);
                    android.view.Choreographer.getInstance().removeFrameCallback(restyle);
                    android.view.Choreographer.getInstance().postFrameCallback(restyle);
                }
                catch (Exception e) { android.util.Log.w("ThorPanel", "build", e); }
            }
        });
    }

    private static final Runnable tick = new Runnable() {
        public void run() {
            try { update(); }
            catch (Exception e) { android.util.Log.w("ThorPanel", "update", e); }
            ui.postDelayed(this, 300);
        }
    };

    private static Object field(Object owner, String name) throws Exception {
        Field f = owner.getClass().getDeclaredField(name);
        f.setAccessible(true);
        return f.get(owner);
    }

    private static int dp(float value) {
        return Math.round(value * screen.getContext().getResources().getDisplayMetrics().density);
    }

    private static TextView text(String value, float size) {
        TextView t = new TextView(screen.getContext());
        t.setText(value);
        t.setTypeface(font);
        t.setTextColor(0xFFF2E6D0);
        t.setTextSize(size);
        return t;
    }

    private static GradientDrawable slab() {
        GradientDrawable d = new GradientDrawable();
        d.setColor(0xF20B0504);
        d.setStroke(5, 0xFFFF6A1A);
        return d;
    }

    private static void build(Presentation p) throws Exception {
        screen = p;
        Context context = p.getContext();
        saved = context.getSharedPreferences("thorpanel", Context.MODE_PRIVATE);
        aim = saved.getInt("aim", 40);
        sensX = saved.getInt("sensX", 100);
        sensY = saved.getInt("sensY", 100);
        if (!saved.getBoolean("zoom85", false))
            saved.edit().putBoolean("zoom85", true).putInt("mapZoom", 85).apply();
        mapZoom = saved.getInt("mapZoom", 85);
        dotSize = saved.getInt("dotSize", 100);
        markSize = saved.getInt("markSize", 100);
        mapRotate = saved.getInt("mapRotate", 1);
        markStyle = Math.max(0, Math.min(STYLES - 1, saved.getInt("markStyle", 0)));
        markColor = Math.max(0, Math.min(COLORS.length - 1, saved.getInt("markColor", 0)));
        try { font = Typeface.createFromAsset(context.getAssets(), "vcr_osd_mono.ttf"); }
        catch (RuntimeException e) { font = Typeface.MONOSPACE; }

        panel = new LinearLayout(context);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setBackground(slab());
        panel.setPadding(dp(18), dp(12), dp(18), dp(12));
        panel.setClickable(true);
        // Three pages behind tabs, stacked so the panel keeps one height.
        LinearLayout tabs = row(context);
        tabRow = tabs;
        FrameLayout stack = new FrameLayout(context);
        final String[] names = { "AIM", "MAP", "TARGET" };
        final LinearLayout[] pages = new LinearLayout[names.length];
        final TextView[] heads = new TextView[names.length];
        for (int i = 0; i < names.length; i++) {
            final int index = i;
            pages[i] = new LinearLayout(context);
            pages[i].setOrientation(LinearLayout.VERTICAL);
            stack.addView(pages[i], new FrameLayout.LayoutParams(-1, -2));
            heads[i] = text(names[i], 17);
            heads[i].setGravity(Gravity.CENTER);
            heads[i].setPadding(0, dp(8), 0, dp(8));
            heads[i].setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) { show(pages, heads, index); }
            });
            tabs.addView(heads[i], cell());
        }
        panel.addView(tabs);
        panel.addView(stack, new LinearLayout.LayoutParams(-1, -2));
        show(pages, heads, 0);

        slider(pages[0], "AIM ASSIST", "aim", aim, 0, 100);
        slider(pages[0], "LOOK SPEED  LEFT / RIGHT", "sensX", sensX, 25, 250);
        slider(pages[0], "LOOK SPEED  UP / DOWN", "sensY", sensY, 25, 250);
        slider(pages[1], "MAP ZOOM", "mapZoom", mapZoom, 25, 200);
        slider(pages[1], "ENEMY DOT SIZE", "dotSize", dotSize, 25, 200);
        slider(pages[2], "MARKER SIZE", "markSize", markSize, 25, 200);
        rotateSwitch(pages[1]);
        styleRow(pages[2]);
        colorRow(pages[2]);
        paintChoices();
        panel.setVisibility(View.GONE);

        button = text("SETTINGS", 18);
        button.setBackground(slab());
        button.setPadding(dp(18), dp(10), dp(18), dp(10));
        button.setVisibility(View.GONE);
        button.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                panel.setVisibility(panel.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE);
            }
        });

        preview = new Sample(context);
        preview.setVisibility(View.GONE);
        p.addContentView(preview, new FrameLayout.LayoutParams(-1, -1)); // behind the panel
        p.addContentView(panel, new FrameLayout.LayoutParams(-1, -2, Gravity.CENTER));
        p.addContentView(button, new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL));
        Explorer.attach(p, font);
        button.bringToFront();
        panel.bringToFront();
        ui.removeCallbacks(tick);
        ui.post(tick);
    }

    private static void slider(final LinearLayout page, final String title, final String key, int value, final int low, int high) {
        final TextView label = text(title + "   " + value + "%", 17);
        SeekBar bar = new SeekBar(screen.getContext());
        bar.setMax((high - low) / 5);
        bar.setProgress((value - low) / 5);
        bar.setPadding(dp(16), dp(14), dp(16), dp(18));
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar b, int progress, boolean fromUser) {
                int now = low + progress * 5;
                label.setText(title + "   " + now + "%");
                if (key.equals("aim")) aim = now;
                else if (key.equals("sensX")) sensX = now;
                else if (key.equals("sensY")) sensY = now;
                else if (key.equals("mapZoom")) mapZoom = now;
                else if (key.equals("dotSize")) dotSize = now;
                else markSize = now;
                saved.edit().putInt(key, now).apply();
                preview.invalidate();
            }
            public void onStartTrackingTouch(SeekBar b) { if (key.equals("mapZoom") || key.equals("dotSize") || key.equals("markSize")) { aiming = key.equals("markSize"); sample(true, page, label, b); } }
            public void onStopTrackingTouch(SeekBar b) { if (key.equals("mapZoom") || key.equals("dotSize") || key.equals("markSize")) { aiming = key.equals("markSize"); sample(false, page, label, b); } }
        });
        android.content.res.ColorStateList orange = android.content.res.ColorStateList.valueOf(0xFFFF6A1A);
        bar.setProgressTintList(orange);
        bar.setThumbTintList(orange);
        page.addView(label);
        page.addView(bar, new LinearLayout.LayoutParams(-1, -2));
    }

    private static LinearLayout row(Context context) {
        LinearLayout r = new LinearLayout(context);
        r.setOrientation(LinearLayout.HORIZONTAL);
        return r;
    }

    private static LinearLayout.LayoutParams cell() {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, -2, 1f);
        p.setMargins(dp(4), dp(4), dp(4), dp(10));
        return p;
    }

    private static GradientDrawable frame(int fill, int edge) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setStroke(5, edge);
        return d;
    }

    private static void show(LinearLayout[] pages, TextView[] heads, int which) {
        for (int i = 0; i < pages.length; i++) {
            pages[i].setVisibility(i == which ? View.VISIBLE : View.INVISIBLE);
            heads[i].setBackground(frame(i == which ? 0xFF5A2408 : 0x00000000, i == which ? 0xFFFF6A1A : 0xFF4A2A18));
        }
    }

    private static void rotateSwitch(LinearLayout page) {
        final TextView t = text("", 17);
        t.setGravity(Gravity.CENTER);
        t.setPadding(0, dp(12), 0, dp(12));
        final Runnable show = new Runnable() {
            public void run() {
                t.setText("MAP ROTATION   " + (mapRotate != 0 ? "ON" : "OFF"));
                t.setBackground(frame(mapRotate != 0 ? 0xFF5A2408 : 0x00000000, 0xFFFF6A1A));
            }
        };
        t.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                mapRotate = mapRotate != 0 ? 0 : 1;
                saved.edit().putInt("mapRotate", mapRotate).apply();
                show.run();
            }
        });
        show.run();
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
        p.setMargins(dp(4), dp(4), dp(4), dp(4));
        page.addView(t, p);
    }

    private static void styleRow(LinearLayout page) {
        page.addView(text("STYLE", 17));
        LinearLayout r = row(screen.getContext());
        for (int i = 0; i < STYLES; i++) {
            final int index = i;
            styleViews[i] = new android.widget.ImageView(screen.getContext());
            styleViews[i].setPadding(dp(8), dp(8), dp(8), dp(8));
            styleViews[i].setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    markStyle = index;
                    saved.edit().putInt("markStyle", index).apply();
                    paintChoices();
                }
            });
            LinearLayout.LayoutParams p = cell();
            p.height = dp(84);
            r.addView(styleViews[i], p);
        }
        page.addView(r);
    }

    private static void colorRow(LinearLayout page) {
        page.addView(text("COLOR", 17));
        LinearLayout r = row(screen.getContext());
        for (int i = 0; i < COLORS.length; i++) {
            final int index = i;
            colorViews[i] = new View(screen.getContext());
            colorViews[i].setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    markColor = index;
                    saved.edit().putInt("markColor", index).apply();
                    paintChoices();
                }
            });
            LinearLayout.LayoutParams p = cell();
            p.height = dp(48);
            r.addView(colorViews[i], p);
        }
        page.addView(r);
    }

    private static void paintChoices() {
        for (int i = 0; i < COLORS.length; i++)
            colorViews[i].setBackground(frame(COLORS[i], i == markColor ? 0xFFFFFFFF : 0xFF0B0504));
        for (int i = 0; i < COLORS.length; i++) {
            float s = i == markColor ? 1f : 0.65f;
            colorViews[i].setScaleX(s);
            colorViews[i].setScaleY(s);
        }
        for (int i = 0; i < STYLES; i++) {
            android.graphics.drawable.BitmapDrawable d =
                new android.graphics.drawable.BitmapDrawable(screen.getContext().getResources(), shape(i, COLORS[markColor]));
            d.setFilterBitmap(false);
            styleViews[i].setImageDrawable(d);
            styleViews[i].setBackground(frame(0x00000000, i == markStyle ? 0xFFFF6A1A : 0xFF4A2A18));
        }
    }

    // The same shapes the mod draws in game (TargetMarker.cs): keep the two in step.
    private static boolean filled(int style, float x, float y) {
        float ax = Math.abs(x), ay = Math.abs(y);
        if (style == 1)
            return ax <= 0.86f && ay <= 0.86f && ((ax >= 0.64f && ay >= 0.34f) || (ay >= 0.64f && ax >= 0.34f));
        if (style == 2) {
            double d = Math.sqrt(x * x + y * y);
            return (d >= 0.58 && d <= 0.74 && Math.min(ax, ay) > 0.18f)
                || (Math.min(ax, ay) < 0.07f && Math.max(ax, ay) >= 0.52f && Math.max(ax, ay) <= 0.92f);
        }
        if (style == 3) return ax + ay >= 0.70f && ax + ay <= 0.90f;
        for (int k = 0; k < 3; k++) {
            double angle = Math.toRadians(90 + 120 * k);
            double along = x * Math.cos(angle) + y * Math.sin(angle);
            double across = Math.abs(y * Math.cos(angle) - x * Math.sin(angle));
            if (along > 0.5 && along < 0.94 && across < (along - 0.45) * 0.6 - 0.03) return true;
        }
        return false;
    }

    private static android.graphics.Bitmap shape(int style, int colour) {
        boolean[][] in = new boolean[PIXELS][PIXELS];
        for (int y = 0; y < PIXELS; y++)
            for (int x = 0; x < PIXELS; x++)
                in[x][y] = filled(style, (x + 0.5f) / PIXELS * 2f - 1f, 1f - (y + 0.5f) / PIXELS * 2f);
        android.graphics.Bitmap bmp = android.graphics.Bitmap.createBitmap(PIXELS, PIXELS, android.graphics.Bitmap.Config.ARGB_8888);
        for (int y = 0; y < PIXELS; y++)
            for (int x = 0; x < PIXELS; x++) {
                boolean edge = false;
                for (int dy = -2; dy <= 2 && !edge; dy++)
                    for (int dx = -2; dx <= 2; dx++) {
                        int a = x + dx, b = y + dy;
                        if (Math.abs(dx) + Math.abs(dy) <= 2 && a >= 0 && b >= 0 && a < PIXELS && b < PIXELS && in[a][b]) { edge = true; break; }
                    }
                if (in[x][y]) bmp.setPixel(x, y, colour);
                else if (edge) bmp.setPixel(x, y, 0xFF000000);
            }
        return bmp;
    }
    // The "Made with Unity" card: the game cannot draw for us while the engine shows it, so the bottom screen
    // copies the top screen's picture as it fades. Only frames on the card's own background are taken.
    private static final int CARD = 0xFF231F20;
    private static View card;
    private static android.view.SurfaceView source;
    private static android.graphics.Bitmap taken, spare;
    private static boolean copying;
    private static volatile int copies;
    public static int cardFrames() { return copies; }

    public static void cardStart(final Object presentation) {
        ui.post(new Runnable() {
            public void run() {
                try {
                    final Presentation p = (Presentation) presentation;
                    card = new View(p.getContext()) {
                        protected void onDraw(android.graphics.Canvas c) {
                            c.drawColor(CARD);
                            if (taken == null) return;
                            float s = getHeight() / (float) taken.getHeight(); // same size as the top, sides cut off
                            c.translate((getWidth() - taken.getWidth() * s) / 2f, 0f);
                            c.scale(s, s);
                            c.drawBitmap(taken, 0f, 0f, null);
                        }
                    };
                    p.addContentView(card, new FrameLayout.LayoutParams(-1, -1));
                    Class<?> player = Class.forName("com.unity3d.player.UnityPlayer", false, p.getContext().getClassLoader());
                    Field f = player.getDeclaredField("currentActivity");
                    f.setAccessible(true);
                    source = surface(((android.app.Activity) f.get(null)).getWindow().getDecorView());
                    ui.post(copy);
                    ui.postDelayed(end, 60000); // never leave the screen covered
                } catch (Exception e) { android.util.Log.w("ThorPanel", "card", e); }
            }
        });
    }

    // The app's level picture is restyled before it is ever drawn: bold orange walls, a dark black-red floor and
    // a red haze outside the walls that fades into black. Frame callbacks run ahead of drawing in the same frame,
    // so a freshly redrawn map is never seen in the app's own style. MARK, in the corner pixel, says it is done
    // (the mod's copies keep it, and the mod waits for it before painting markers).
    private static final int MARK = 0xFF010203, HAZE = 24; // haze width in bitmap pixels
    private static final android.view.Choreographer.FrameCallback restyle = new android.view.Choreographer.FrameCallback() {
        public void doFrame(long time) {
            android.view.Choreographer.getInstance().postFrameCallback(this);
            try {
                Object view = field(screen, "map");
                Feed.guard(view.getClass().getClassLoader());
                Fog.minimap((View) view);
                Field brush = view.getClass().getDeclaredField("bmpPaint");
                brush.setAccessible(true);
                if (!(brush.get(view) instanceof SteadyPaint)) brush.set(view, new SteadyPaint());
                Field f = view.getClass().getDeclaredField("mapBmp");
                f.setAccessible(true);
                android.graphics.Bitmap map = (android.graphics.Bitmap) f.get(view);
                if (map == null || map.getPixel(0, 0) == MARK) return;
                long start = android.os.SystemClock.uptimeMillis();
                f.set(view, Explorer.fog(view, styled(map)));
                android.util.Log.i("ThorPanel", "map restyled " + map.getWidth() + "x" + map.getHeight() + " in "
                        + (android.os.SystemClock.uptimeMillis() - start) + " ms");
            } catch (Exception e) { android.util.Log.w("ThorPanel", "restyle", e); }
        }
    };

    // The app pulses its map's opacity; over the gray fog that would flicker, so the paint ignores it.
    private static final class SteadyPaint extends android.graphics.Paint {
        SteadyPaint() { setFilterBitmap(false); }
        @Override public void setAlpha(int alpha) { }
    }

    private static android.graphics.Bitmap styled(android.graphics.Bitmap map) {
        int w = map.getWidth(), h = map.getHeight();
        int[] in = new int[w * h], out = new int[w * h];
        map.getPixels(in, 0, w, 0, 0, w, h);

        // distance from the level's shapes, in thirds of a pixel (two sweeps)
        int far = HAZE * 3;
        int[] d = new int[w * h];
        for (int i = 0; i < d.length; i++) d[i] = (in[i] >>> 24) != 0 ? 0 : far;
        for (int y = 0; y < h; y++)
            for (int x = 0, i = y * w; x < w; x++, i++) {
                int v = d[i];
                if (v == 0) continue;
                if (x > 0) v = Math.min(v, d[i - 1] + 3);
                if (y > 0) {
                    v = Math.min(v, d[i - w] + 3);
                    if (x > 0) v = Math.min(v, d[i - w - 1] + 4);
                    if (x < w - 1) v = Math.min(v, d[i - w + 1] + 4);
                }
                d[i] = v;
            }
        for (int y = h - 1; y >= 0; y--)
            for (int x = w - 1, i = y * w + x; x >= 0; x--, i--) {
                int v = d[i];
                if (v == 0) continue;
                if (x < w - 1) v = Math.min(v, d[i + 1] + 3);
                if (y < h - 1) {
                    v = Math.min(v, d[i + w] + 3);
                    if (x < w - 1) v = Math.min(v, d[i + w + 1] + 4);
                    if (x > 0) v = Math.min(v, d[i + w - 1] + 4);
                }
                d[i] = v;
            }

        int[] haze = new int[far + 1];
        for (int v = 0; v < far; v++) haze[v] = (int) (220 * Math.pow(1.0 - v / (double) far, 1.6)) << 24 | 0xB00C06;
        for (int i = 0; i < in.length; i++) {
            if ((in[i] >>> 24) != 0) { out[i] = 0xFF190303; continue; }
            int a = haze[d[i]] >>> 24;    // the haze over the black void, opaque: only unseen ground is see-through
            out[i] = 0xFF000000 | (11 + (176 - 11) * a / 255) << 16 | (5 + (12 - 5) * a / 255) << 8 | (4 + (6 - 4) * a / 255);
        }
        for (int y = 0; y < h; y++)
            for (int x = 0, i = y * w; x < w; x++, i++) {
                if ((in[i] >>> 24) == 0 || ((in[i] >> 16) & 255) <= 150) continue; // not a wall outline
                for (int yy = Math.max(y - 1, 0); yy <= Math.min(y + 1, h - 1); yy++)
                    for (int xx = Math.max(x - 1, 0); xx <= Math.min(x + 1, w - 1); xx++) out[yy * w + xx] = 0xFFFF6A1A;
            }
        out[0] = MARK;
        android.graphics.Bitmap made = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888);
        made.setPixels(out, 0, w, 0, 0, w, h);
        return made;
    }

    public static void cardEnd() { ui.post(end); }

    private static final Runnable end = new Runnable() {
        public void run() {
            ui.removeCallbacks(copy);
            if (card != null && card.getParent() != null) ((ViewGroup) card.getParent()).removeView(card);
            card = null;
            source = null;
        }
    };

    private static android.view.SurfaceView surface(View view) {
        if (view instanceof android.view.SurfaceView) return (android.view.SurfaceView) view;
        if (view instanceof ViewGroup)
            for (int i = 0; i < ((ViewGroup) view).getChildCount(); i++) {
                android.view.SurfaceView found = surface(((ViewGroup) view).getChildAt(i));
                if (found != null) return found;
            }
        return null;
    }

    private static boolean onCard(int c) {
        return Math.abs(((c >> 16) & 255) - 35) < 8 && Math.abs(((c >> 8) & 255) - 31) < 8 && Math.abs((c & 255) - 32) < 8;
    }

    private static final Runnable copy = new Runnable() {
        public void run() {
            if (card == null) return;
            ui.postDelayed(this, 16);
            if (copying || source == null || !source.getHolder().getSurface().isValid()) return;
            if (spare == null) spare = android.graphics.Bitmap.createBitmap(1920, 1080, android.graphics.Bitmap.Config.ARGB_8888);
            copying = true;
            try {
                android.view.PixelCopy.request(source, spare, new android.view.PixelCopy.OnPixelCopyFinishedListener() {
                    public void onPixelCopyFinished(int result) {
                        copying = false;
                        if (card == null || result != android.view.PixelCopy.SUCCESS || !onCard(spare.getPixel(8, 8))) return;
                        android.graphics.Bitmap was = taken;
                        taken = spare;
                        spare = was;
                        copies++;
                        card.invalidate();
                    }
                }, ui);
            } catch (IllegalArgumentException e) { copying = false; }
        }
    };

    // A sample map shown behind the slider while map zoom or dot size is dragged, drawn to the live map's
    // scale so the change can be judged from the menu.
    private static View preview;
    private static LinearLayout tabRow;
    private static volatile float base = 0.75f; // the map's zoom before the slider, told by the mod
    public static void mapBase(float zoom) { base = zoom; }

    // Enemy markers as the mod paints them (EnemySprites.cs, EnemyMarkers.cs): art, world units per art pixel,
    // then where each sample stands, in world units from the player.
    private static final Object[][] SAMPLES = {
        { "###|###|###", 1.0f, -9f, 12f }, { "###|###|###", 1.0f, -4f, 16f }, { "###|###|###", 1.0f, -12f, 19f },
        { ".###.|#...#|#.#.#|#...#|.###.", 0.75f, 10f, 15f },
        { "..###..|.#####.|##.#.##|#######|##...##|.##.##.|..###..", 0.65f, 17f, -6f },
        { "#.......#|##.....##|.##.#.##.|..#####..|...#.#...|..#####..|.##.#.##.|##.....##|#.......#", 0.6f, -17f, -10f },
        { "..#####..|.#######.|#########|#..###..#|#..###..#|####.####|.#######.|..#.#.#..|..#.#.#..", 0.8f, 6f, -19f },
    };
    // rooms and halls: left, far, right, near
    private static final float[][] ROOMS = {
        { -22f, -26f, 24f, 8f }, { -6f, 6f, 6f, 30f }, { -20f, 26f, 20f, 52f }, { 22f, -12f, 46f, -2f },
        { 44f, -30f, 70f, 14f }, { -44f, -6f, -20f, 4f }, { -66f, -24f, -42f, 26f },
    };

    private static final class Sample extends View {
        private android.graphics.Bitmap low;
        private final android.graphics.Paint paint = new android.graphics.Paint();
        Sample(Context context) { super(context); }

        protected void onDraw(android.graphics.Canvas out) {
            int w = getWidth(), h = getHeight(), pix = 3;
            if (w <= 0 || h <= 0) return;
            if (aiming) { target(out, w, h); return; }
            if (low == null) low = android.graphics.Bitmap.createBitmap(w / pix, h / pix, android.graphics.Bitmap.Config.ARGB_8888);
            android.graphics.Canvas c = new android.graphics.Canvas(low);
            c.drawColor(0xFF0B0504);
            c.scale(low.getWidth() / (float) w, low.getHeight() / (float) h);
            float u = Math.min(w, h), cx = w / 2f, cy = h / 2f;
            float zoom = base * mapZoom / 100f;
            float sc = u * zoom / 80f;                // screen px per world unit, as MapView has it
            float edge = sc;                            // the bold walls
            paint.setAntiAlias(false);
            paint.setStyle(android.graphics.Paint.Style.FILL);
            paint.setColor(0x2CB00C06);               // the red haze outside the walls
            for (int k = 5; k > 0; k--)
                for (float[] r : ROOMS)
                    c.drawRect(cx + r[0] * sc - edge - k * sc * 1.6f, cy - r[3] * sc - edge - k * sc * 1.6f,
                               cx + r[2] * sc + edge + k * sc * 1.6f, cy - r[1] * sc + edge + k * sc * 1.6f, paint);
            for (int pass = 0; pass < 2; pass++) {
                paint.setColor(pass == 0 ? 0xFFFF6A1A : 0xFF190303);
                float grow = pass == 0 ? edge : 0f;   // outlines first, so joined rooms share one outline
                for (float[] r : ROOMS)
                    c.drawRect(cx + r[0] * sc - grow, cy - r[3] * sc - grow, cx + r[2] * sc + grow, cy - r[1] * sc + grow, paint);
            }
            // view cone and player: fixed on screen
            paint.setStrokeWidth(pix * 3); // as thick as the live map's lines
            paint.setColor(0x6A30FF60);
            float ring = u * zoom * 38.08f / 80f;  // the reveal radius at this zoom (MapMemory.cs)
            c.drawLine(cx, cy, cx - ring * 0.805f, cy - ring * 0.593f, paint);
            c.drawLine(cx, cy, cx + ring * 0.805f, cy - ring * 0.593f, paint);
            paint.setStyle(android.graphics.Paint.Style.STROKE);
            c.drawArc(cx - ring, cy - ring, cx + ring, cy + ring, -143.6f, 107.2f, false, paint);
            paint.setStyle(android.graphics.Paint.Style.FILL);
            float a = u * 0.02f;
            android.graphics.Path arrow = new android.graphics.Path();
            arrow.moveTo(cx, cy - a * 1.5f); arrow.lineTo(cx + a, cy + a); arrow.lineTo(cx, cy + a * 0.45f);
            arrow.lineTo(cx - a, cy + a); arrow.close();
            paint.setColor(0xFFF2E6D0);
            c.drawPath(arrow, paint);

            for (Object[] e : SAMPLES) {
                String[] art = ((String) e[0]).split("\\|");
                // the mod keeps markers the same size on screen whatever the zoom slider says
                float cell = (Float) e[1] * dotSize / 100f * u * base / 80f;
                float left = cx + (Float) e[2] * sc - art.length * cell / 2f;
                float top = cy - (Float) e[3] * sc - art.length * cell / 2f;
                for (int pass = 0; pass < 2; pass++) {
                    paint.setColor(pass == 0 ? 0xFF0B0504 : 0xFF00F6FF);
                    float grow = pass == 0 ? cell : 0f;
                    for (int row = 0; row < art.length; row++)
                        for (int col = 0; col < art.length; col++)
                            if (art[row].charAt(col) == '#')
                                c.drawRect(left + col * cell - grow, top + row * cell - grow,
                                           left + (col + 1) * cell + grow, top + (row + 1) * cell + grow, paint);
                }
            }
            android.graphics.Paint blit = new android.graphics.Paint();
            blit.setFilterBitmap(false);
            out.drawBitmap(low, null, new android.graphics.Rect(0, 0, w, h), blit);
        }
    }

    private static boolean aiming; // the sample shows the target marker instead of the map

    // A stand-in enemy with the chosen marker on it, at the pixel size it has on the top screen for an enemy at
    // middle distance (TargetMarker.cs: screen height x 1.6 / distance, here about 15 units).
    private static void target(android.graphics.Canvas c, int w, int h) {
        android.graphics.Paint paint = new android.graphics.Paint();
        c.drawColor(0xFF1A1012);
        float cx = w / 2f, cy = h * 0.68f, size = 1080f * 0.107f * markSize / 100f;
        float k = 1080f * 0.107f / 8f; // the figure keeps its size while the marker changes
        float[][] body = { { -1.5f, -6f, 1.5f, -3.2f }, { -2.6f, -3f, 2.6f, 2f }, { -4f, -2.6f, -2.8f, 2.4f },
                           { 2.8f, -2.6f, 4f, 2.4f }, { -2.2f, 2.2f, -0.6f, 7f }, { 0.6f, 2.2f, 2.2f, 7f } };
        paint.setColor(0xFF7A5C50);
        for (float[] r : body) c.drawRect(cx + r[0] * k, cy + r[1] * k, cx + r[2] * k, cy + r[3] * k, paint);
        paint.setFilterBitmap(false);
        c.drawBitmap(shape(markStyle, COLORS[markColor]), null,
            new android.graphics.RectF(cx - size / 2f, cy - size / 2f, cx + size / 2f, cy + size / 2f), paint);
    }

    // While dragging, only the slider being moved stays on top of the sample map.
    private static void sample(boolean on, LinearLayout page, View label, View bar) {
        preview.setVisibility(on ? View.VISIBLE : View.GONE);
        preview.invalidate();
        panel.setBackground(on ? null : slab());
        tabRow.setAlpha(on ? 0f : 1f);
        button.setAlpha(on ? 0f : 1f);
        for (int i = 0; i < page.getChildCount(); i++) {
            View child = page.getChildAt(i);
            child.setAlpha(on && child != label && child != bar ? 0f : 1f);
        }
        label.setBackground(on ? slab() : null);
        label.setPadding(on ? dp(10) : 0, on ? dp(6) : 0, on ? dp(10) : 0, on ? dp(6) : 0);
    }

    private static void update() throws Exception {
        ViewGroup host = (ViewGroup) field(screen, "host");
        boolean away = host.getVisibility() != View.VISIBLE && !covered;
        button.setVisibility(away ? View.VISIBLE : View.GONE);
        if (!away) {
            panel.setVisibility(View.GONE);
            preview.setVisibility(View.GONE);
        }
        Explorer.update(covered, panel.getVisibility() == View.VISIBLE);
        if (covered) return; // leave the touch flag as it is

        Window window = screen.getWindow();
        boolean ignoring = (window.getAttributes().flags & WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE) != 0;
        // Touchable in a level too, for the map and the "i", but never focusable: a tap must not take the
        // controller away from the game.
        if ((window.getAttributes().flags & WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE) == 0)
            window.addFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE);
        if (ignoring) window.clearFlags(WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE);
    }
}
