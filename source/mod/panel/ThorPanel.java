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
    private static volatile int aim = 40, sensX = 100, sensY = 100, mapZoom = 100, dotSize = 100, markSize = 100, markStyle = 0, markColor = 0;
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

    public static void attach(final Object presentation) {
        ui.post(new Runnable() {
            public void run() {
                if (presentation == screen) return;
                try { build((Presentation) presentation); }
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
        mapZoom = saved.getInt("mapZoom", 100);
        dotSize = saved.getInt("dotSize", 100);
        markSize = saved.getInt("markSize", 100);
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
        slider(pages[1], "MAP ZOOM", "mapZoom", mapZoom, 50, 200);
        slider(pages[1], "ENEMY DOT SIZE", "dotSize", dotSize, 50, 200);
        slider(pages[2], "MARKER SIZE", "markSize", markSize, 50, 200);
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

        p.addContentView(panel, new FrameLayout.LayoutParams(-1, -2, Gravity.CENTER));
        p.addContentView(button, new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL));
        ui.removeCallbacks(tick);
        ui.post(tick);
    }

    private static void slider(LinearLayout page, final String title, final String key, int value, final int low, int high) {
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
            }
            public void onStartTrackingTouch(SeekBar b) { }
            public void onStopTrackingTouch(SeekBar b) { }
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
    private static void update() throws Exception {
        ViewGroup host = (ViewGroup) field(screen, "host");
        boolean away = host.getVisibility() != View.VISIBLE && !covered;
        button.setVisibility(away ? View.VISIBLE : View.GONE);
        if (!away) panel.setVisibility(View.GONE);
        if (covered) return; // leave the touch flag as it is

        Window window = screen.getWindow();
        boolean ignoring = (window.getAttributes().flags & WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE) != 0;
        if (away && ignoring) window.clearFlags(WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE);
        if (!away && !ignoring) window.addFlags(WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE);
    }
}
