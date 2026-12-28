// Until the game can be interacted with, the bottom screen follows what the game itself is showing: the
// Unity card, the boot video, the content warning and the loading screen. Then it opens onto the pentagram.
// The pentagram view draws an edge-shading rectangle over itself last, so that paint is the cover: filled with
// our picture while closed, and a shrinking frame of it while opening.
using System;
using System.IO;
using Il2Cpp;
using JNISharp.NativeInterface;
using MelonLoader;
using UnityEngine;
using UnityEngine.SceneManagement;

namespace ThorCompanion
{
    static class ScreenCurtain
    {
        const float Delay = 0.35f;     // let the main menu draw its first elements
        const float Opening = 0.9f;    // seconds
        const int Black = unchecked((int)0xFF000000);
        const int CardColour = unchecked((int)0xFF231F20); // the game's splash background
        public static bool NorthUp => !Settings.MapRotate;

        static readonly Java java = new Java();
        // Kept between passes: the view's own shading, and our picture with the shader that shows it.
        static JObject shading, picture, shader, warning, warningRed, scratch;
        static float openedAt = -1f, nextCheck, arrivedAt = -1f;
        static bool closed, failed, hadControl, booted;
        static string scene = "", drawn = "";
        static IntroViolenceScreen intro;
        static bool card;              // the top screen's Unity card is being copied

        // Level start: the pentagram winds up while the telemetry is held back, then the minimap assembles.
        const float WindUp = 1f;       // seconds of spinning faster
        const float MapWait = 4f;      // how much longer to keep spinning if the level map is not ready
        public const float Idle = 14f;       // degrees per second
        const float Fast = 900f;
        const float SlowDown = 0.8f;  // seconds to settle after the menu's wind-up
        static float nextSpin;
        public static bool Covered => closed;
        static float deployAt = -1f, nextFrame;
        static bool inLevel;
        public static bool Holding => deployAt >= 0f;

        // While a level is coming in, and again on its scoreboard, the pentagram spins in place of the map.
        const float Waiting = 260f;   // degrees per second
        static float waitingSince = -1f, finishedSince = -1f;
        public static bool HideMap => Holding || waitingSince >= 0f || finishedSince >= 0f;
        static bool toldLoading;

        // True while there is nothing to interact with.
        static bool Busy()
        {
            var current = SceneHelper.CurrentScene;
            inLevel = false;
            if (!string.IsNullOrEmpty(SceneHelper.PendingScene) || string.IsNullOrEmpty(current))
            {
                hadControl = false; // restarting a level deploys the minimap again
                deployAt = -1f;
                return true;
            }
            if (current != scene) { scene = current; hadControl = false; }
            if (current == "Intro" || current.Contains("Bootstrap")) return true;
            if (current.Contains("Menu")) { booted = true; return false; }
            // In a level, stay dark until the player is first handed control; pausing also counts as usable.
            inLevel = true;
            var nm = NewMovement.Instance;
            if (nm != null && nm.activated && !nm.dead && !hadControl)
            {
                hadControl = true;
                deployAt = Time.unscaledTime;
            }
            var options = OptionsManager.Instance;
            return !hadControl && !(options != null && options.paused);
        }

        // Called as the mod loads, long before the first frame update, to go dark for the rest of startup.
        public static void Close(MelonLogger.Instance log)
        {
            try { Splash(true); } // the Unity card
            catch (Exception e) { log.Warning("Could not cover the bottom screen yet: " + e.Message); }
            finally { java.Release(); }
            Settings.Card(true, log);
            card = true;
        }

        public static void Update(MelonLogger.Instance log, bool mapReady)
        {
            if (failed) return;
            try
            {
                float now = Time.unscaledTime;
                bool busy = Busy();
                // The level is loaded but the player cannot move yet: show the spin rather than a blank screen.
                bool waiting = busy && inLevel;
                if (!waiting) waitingSince = -1f;
                else { busy = false; if (waitingSince < 0f) waitingSince = now; }
                var stats = inLevel && !waiting ? StatsManager.Instance : null;
                if (stats == null || !stats.infoSent) finishedSince = -1f;
                else if (finishedSince < 0f) { finishedSince = now; log.Msg("Scoreboard: spinning the pentagram"); }
                if (card && (booted || Stage() != "unity")) { card = false; Settings.Card(false, log); }
                // While covered, redraw as soon as what the game shows changes.
                var want = busy ? Stage() : drawn;
                if (busy && want != drawn) nextCheck = 0f;
                if (busy) openedAt = arrivedAt = -1f;
                else if (closed && openedAt < 0f)
                {
                    openedAt = now + (inLevel ? 0f : Delay);
                    arrivedAt = inLevel ? -1f : openedAt; // the menu gets the same wind-up as a level
                }

                if (Holding && now - deployAt >= WindUp && (mapReady || now - deployAt >= WindUp + MapWait))
                {
                    Deploy.Assemble(log);
                    deployAt = -1f; // the telemetry starts again and the app switches to the map
                }

                if (busy || closed && now < openedAt)
                {
                    // Act at once on a change; otherwise only catch a rebuilt screen.
                    if (busy == closed && now < nextCheck) return;
                    nextCheck = now + 0.25f;
                    Splash(busy);
                    return;
                }

                bool loading = HideMap; // no Settings button over the spin: level load and scoreboard
                if (loading != toldLoading) { toldLoading = loading; Settings.MapLoading(loading); }

                var nm = NewMovement.Instance;
                bool mapShowing = inLevel && !HideMap && !closed && nm != null && !nm.dead && (MapPause.Active || nm.activated && Time.timeScale > 0.01f);
                if (mapShowing)
                {
                    if (now >= nextSpin) { nextSpin = now + 1f / (NorthUp ? 30f : 20f); RadarStyle.Spin(log); } // the faded one behind the map
                    return;
                }
                if (now < nextFrame) return;
                nextFrame = now + 1f / 30f;
                Star(now);
            }
            catch (Exception e) { failed = true; log.Warning("Could not draw the bottom screen: " + e); }
            finally { java.Release(); }
        }

        // What the game is showing right now, as a short code.
        static string Stage()
        {
            if (booted) return "load";
            var name = SceneManager.GetActiveScene().name ?? "";
            if (name.Length == 0 || name == "Bootstrap") return "unity";
            if (!string.IsNullOrEmpty(SceneHelper.PendingScene)) return "load"; // the game's own loading screen is up
            if (name != "Intro") return "black";
            if (intro == null) intro = UnityEngine.Object.FindObjectOfType<IntroViolenceScreen>();
            if (intro == null) return "black";
            var loading = intro.loadingScreen;

            // The loading screen appears and stalls the game in one frame, so go by the final fade that leads to it.
            // The fade counts whether the video played out or was skipped.
            bool leaving = intro.fade && intro.targetAlpha < 0.5f;
            float warned = intro.img != null && intro.img.enabled ? intro.img.color.a : 0f;
            float reddened = intro.red != null && intro.red.gameObject.activeInHierarchy ? intro.red.color.a : 0f;
            if (loading != null && loading.activeInHierarchy || leaving && warned < 0.05f && reddened < 0.05f) return "load";
            var video = intro.vp;
            if (video != null && video.isPlaying)
                return "v" + Math.Min(BootVideo.Frames - 1, (int)(video.time * BootVideo.Rate));
            return $"w{(int)(warned * 20f)}:{(int)(reddened * 20f)}";
        }

        // Finds the pentagram view's edge-shading paint and hands it to "draw" with the view's size.
        static void OnCover(Action<JObject, JClass, JObject, int, int> draw)
        {
            var refs = new System.Collections.Generic.List<JObject>();
            try
            {
                var screen = RadarStyle.Screen(refs);
                if (screen == null) return;
                var view = RadarStyle.Field(refs, screen, "placeholder", "Ldev/thorcompanion/PentagramView;");
                var paint = RadarStyle.Field(refs, view, "vignette", "Landroid/graphics/Paint;");
                var type = java.Keep(JNI.GetObjectClass(paint));
                var current = java.Keep(JNI.CallObjectMethod<JObject>(paint,
                    JNI.GetMethodID(type, "getShader", "()Landroid/graphics/Shader;")));
                // Anything that is not one of our pictures is the view's own shading: remember it.
                if (!RadarStyle.Missing(current) && (shader == null || !JNI.IsSameObject(current, shader)) && !PixelStar.Owns(current))
                {
                    if (shading != null) JNI.DeleteGlobalRef(shading);
                    shading = JNI.NewGlobalRef<JObject>(current);
                }

                var viewType = java.Keep(JNI.GetObjectClass(view));
                int width = JNI.CallMethod<int>(view, JNI.GetMethodID(viewType, "getWidth", "()I"));
                int height = JNI.CallMethod<int>(view, JNI.GetMethodID(viewType, "getHeight", "()I"));
                if (width > 0 && height > 0) draw(paint, type, current, width, height);
            }
            finally { RadarStyle.Release(refs); }
        }

        // The startup and loading pictures.
        static void Splash(bool busy) => OnCover((paint, type, current, width, height) =>
        {
            var stage = busy ? Stage() : drawn;
            if (picture == null) MakePicture(width, height);
            if (stage != drawn) { Compose(stage, width, height); drawn = stage; }
            Cover(paint, type, "FILL", 1f, shader, current);
            closed = true;
        });

        // One frame of the pixel pentagram, with the dark frame of the opening still on it if that is running.
        static void Star(float now) => OnCover((paint, type, current, width, height) =>
        {
            float cover = 0f;
            if (closed)
            {
                float progress = Math.Clamp((now - openedAt) / (inLevel ? 0.35f : Opening), 0f, 1f);
                float eased = 1f - MathF.Pow(1f - progress, 3f);
                cover = Math.Min(width, height) * (1f - eased);
                if (progress >= 1f) { closed = false; openedAt = -1f; cover = 0f; }
            }
            float heat = Holding ? Math.Clamp((now - deployAt) / WindUp, 0f, 1f) : 0f;
            float since = waitingSince >= 0f ? waitingSince : finishedSince;
            float speed = since >= 0f ? Idle + (Waiting - Idle) * Math.Clamp((now - since) / 0.6f, 0f, 1f)
                        : Holding ? Waiting + (Fast - Waiting) * heat * heat : Idle;
            if (arrivedAt >= 0f && since < 0f && !Holding)
            {
                float t = now - arrivedAt;
                if (t < WindUp) { heat = t / WindUp; speed = Waiting + (Fast - Waiting) * heat * heat; }
                else if (t < WindUp + SlowDown)
                {
                    float left = 1f - (t - WindUp) / SlowDown;
                    heat = left;
                    speed = Idle + (Fast - Idle) * left * left;
                }
                else arrivedAt = -1f;
            }
            var frame = PixelStar.Frame(width, height, now, speed, heat, shading, cover);
            Cover(paint, type, "FILL", 1f, frame, current);
        });

        static void Cover(JObject paint, JClass type, string style, float width, JObject wanted, JObject current)
        {
            JNI.CallVoidMethod(paint, JNI.GetMethodID(type, "setStyle", "(Landroid/graphics/Paint$Style;)V"),
                new JValue(java.Constant("android/graphics/Paint$Style", style)));
            JNI.CallVoidMethod(paint, JNI.GetMethodID(type, "setStrokeWidth", "(F)V"), new JValue(width));
            JNI.CallVoidMethod(paint, JNI.GetMethodID(type, "setColor", "(I)V"), new JValue(Black));
            if (wanted != null && (RadarStyle.Missing(current) || !JNI.IsSameObject(current, wanted)))
                java.Keep(JNI.CallObjectMethod<JObject>(paint,
                    JNI.GetMethodID(type, "setShader", "(Landroid/graphics/Shader;)Landroid/graphics/Shader;"), new JValue(wanted)));
        }

        // One bitmap the size of the screen, shown through one shader; redrawing the bitmap changes the screen.
        static void MakePicture(int w, int h)
        {
            var bitmap = java.Bitmap(w, h);
            var clamp = java.Constant("android/graphics/Shader$TileMode", "CLAMP");
            var made = java.New("android/graphics/BitmapShader",
                "(Landroid/graphics/Bitmap;Landroid/graphics/Shader$TileMode;Landroid/graphics/Shader$TileMode;)V",
                new JValue(bitmap), new JValue(clamp), new JValue(clamp));
            picture = JNI.NewGlobalRef<JObject>(bitmap);
            shader = JNI.NewGlobalRef<JObject>(made);
        }

        // The font copied next to the mod, else the one built into the APK, else none (the system's).
        static JObject HudFont()
        {
            const string typeface = "android/graphics/Typeface";
            if (File.Exists(Companion.FontPath))
                return java.Static(typeface, "createFromFile", "(Ljava/lang/String;)Landroid/graphics/Typeface;",
                    new JValue(java.Text(Companion.FontPath)));
            if (Companion.Loader != null) return null;
            var app = java.Static("android/app/ActivityThread", "currentApplication", "()Landroid/app/Application;");
            var assets = java.Keep(JNI.CallObjectMethod<JObject>(app,
                Java.Method("android/content/Context", "getAssets", "()Landroid/content/res/AssetManager;")));
            return java.Static(typeface, "createFromAsset",
                "(Landroid/content/res/AssetManager;Ljava/lang/String;)Landroid/graphics/Typeface;",
                new JValue(assets), new JValue(java.Text("vcr_osd_mono.ttf")));
        }

        static JObject Art(ref JObject cache, string file)
        {
            if (cache == null && File.Exists(BootVideo.Folder + "/" + file))
            {
                var loaded = java.Load(BootVideo.Folder + "/" + file);
                if (!RadarStyle.Missing(loaded)) cache = JNI.NewGlobalRef<JObject>(loaded);
            }
            return cache;
        }

        // Drawn off screen first and copied over in one go, so a half-drawn frame is never shown.
        static void Compose(string stage, int w, int h)
        {
            const string canvasType = "android/graphics/Canvas", paintType = "android/graphics/Paint";
            if (scratch == null) scratch = JNI.NewGlobalRef<JObject>(java.Bitmap(w, h));
            var back = scratch;
            var canvas = java.Canvas(back);
            var pen = java.New(paintType, "()V");
            JNI.CallVoidMethod(canvas, Java.Method(canvasType, "drawColor", "(I)V"),
                new JValue(stage == "unity" ? CardColour : Black));

            float top = (h - w * 9f / 16f) / 2f; // the game's picture is 16:9; keep it that shape
            var area = java.New("android/graphics/RectF", "(FFFF)V",
                new JValue(0f), new JValue(top), new JValue((float)w), new JValue(h - top));
            void Image(JObject bitmap, float alpha)
            {
                if (bitmap == null || alpha <= 0f) return;
                JNI.CallVoidMethod(pen, Java.Method(paintType, "setAlpha", "(I)V"), new JValue((int)(Math.Min(alpha, 1f) * 255)));
                JNI.CallVoidMethod(canvas, Java.Method(canvasType, "drawBitmap",
                        "(Landroid/graphics/Bitmap;Landroid/graphics/Rect;Landroid/graphics/RectF;Landroid/graphics/Paint;)V"),
                    new JValue(bitmap), new JValue(IntPtr.Zero), new JValue(area), new JValue(pen));
            }

            if (stage.StartsWith("v"))
            {
                var path = BootVideo.Frame(int.Parse(stage.Substring(1)));
                if (File.Exists(path)) Image(java.Load(path), 1f);
            }
            else if (stage.StartsWith("w"))
            {
                var parts = stage.Substring(1).Split(':');
                Image(Art(ref warning, "violence1.png"), int.Parse(parts[0]) / 20f);
                Image(Art(ref warningRed, "violence2.png"), int.Parse(parts[1]) / 20f);
            }
            else if (stage == "load")
            {
                var font = HudFont();
                if (font != null)
                    java.Keep(JNI.CallObjectMethod<JObject>(pen,
                        Java.Method(paintType, "setTypeface", "(Landroid/graphics/Typeface;)Landroid/graphics/Typeface;"), new JValue(font)));
                JNI.CallVoidMethod(pen, Java.Method(paintType, "setTextAlign", "(Landroid/graphics/Paint$Align;)V"),
                    new JValue(java.Constant("android/graphics/Paint$Align", "CENTER")));
                JNI.CallVoidMethod(pen, Java.Method(paintType, "setColor", "(I)V"), new JValue(unchecked((int)0xFFFFFFFF)));
                float size = Math.Min(w, h) * 0.055f;
                JNI.CallVoidMethod(pen, Java.Method(paintType, "setTextSize", "(F)V"), new JValue(size));
                JNI.CallVoidMethod(canvas, Java.Method(canvasType, "drawText", "(Ljava/lang/String;FFLandroid/graphics/Paint;)V"),
                    new JValue(java.Text("LOADING")),
                    new JValue(w / 2f), new JValue(h / 2f + size * 0.35f), new JValue(pen));
            }

            var front = java.Canvas(picture);
            JNI.CallVoidMethod(front, Java.Method(canvasType, "drawBitmap", "(Landroid/graphics/Bitmap;FFLandroid/graphics/Paint;)V"),
                new JValue(back), new JValue(0f), new JValue(0f), new JValue(java.New(paintType, "()V")));
        }
    }
}
