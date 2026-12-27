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
    private static volatile int aim = 40, sensX = 100, sensY = 100, mapZoom = 100, dotSize = 100;
    private static final Handler ui = new Handler(Looper.getMainLooper());
    private static Presentation screen;
    private static TextView button;
    private static LinearLayout panel;
    private static SharedPreferences saved;
    private static Typeface font = Typeface.MONOSPACE;

    public static int aim() { return aim; }
    public static int sensX() { return sensX; }
    public static int sensY() { return sensY; }
    public static int mapZoom() { return mapZoom; }
    public static int dotSize() { return dotSize; }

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
        try { font = Typeface.createFromAsset(context.getAssets(), "vcr_osd_mono.ttf"); }
        catch (RuntimeException e) { font = Typeface.MONOSPACE; }

        panel = new LinearLayout(context);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setBackground(slab());
        panel.setPadding(dp(18), dp(12), dp(18), dp(12));
        panel.setClickable(true);
        slider("AIM ASSIST", "aim", aim, 0, 100);
        slider("LOOK SPEED  LEFT / RIGHT", "sensX", sensX, 25, 250);
        slider("LOOK SPEED  UP / DOWN", "sensY", sensY, 25, 250);
        slider("MAP ZOOM", "mapZoom", mapZoom, 50, 200);
        slider("ENEMY DOT SIZE", "dotSize", dotSize, 50, 200);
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

    private static void slider(final String title, final String key, int value, final int low, int high) {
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
                else dotSize = now;
                saved.edit().putInt(key, now).apply();
            }
            public void onStartTrackingTouch(SeekBar b) { }
            public void onStopTrackingTouch(SeekBar b) { }
        });
        android.content.res.ColorStateList orange = android.content.res.ColorStateList.valueOf(0xFFFF6A1A);
        bar.setProgressTintList(orange);
        bar.setThumbTintList(orange);
        panel.addView(label);
        panel.addView(bar, new LinearLayout.LayoutParams(-1, -2));
    }

    private static void update() throws Exception {
        ViewGroup host = (ViewGroup) field(screen, "host");
        boolean away = host.getVisibility() != View.VISIBLE;
        button.setVisibility(away ? View.VISIBLE : View.GONE);
        if (!away) panel.setVisibility(View.GONE);

        Window window = screen.getWindow();
        boolean ignoring = (window.getAttributes().flags & WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE) != 0;
        if (away && ignoring) window.clearFlags(WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE);
        if (!away && !ignoring) window.addFlags(WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE);
    }
}
