// Restyles the enemy dots on the bottom screen. The map view is part of the APK, but it runs in this process,
// so its paints can be changed over Java reflection without rebuilding or reinstalling the app.
using System;
using System.Collections.Generic;
using JNISharp.NativeInterface;
using MelonLoader;

namespace ThorCompanion
{
    static class RadarStyle
    {
        const int Color = unchecked((int)0xFF00F6FF); // cyan: nothing else on the map is cool-toned
        const int Core = unchecked((int)0xFFFFFFFF);
        const int Fog = unchecked((int)0xFF45454D);    // as Explorer.java's GRAY
        const float Grow = 2.4f;                      // outline width in world units; dots end up ~4x wider

        static bool failed, applied;
        // The bridge hands back global references and never frees them, so every one a pass receives is
        // collected and released at the end. Never release FindClass results: the bridge caches and reuses those.
        static readonly List<JObject> refs = new List<JObject>();
        const int Chunk = PixelStar.Pixel;
        static readonly Java art = new Java();
        // Kept between passes: the app's edge shading, and the two pictures that take turns replacing it.
        static JObject gradient, pen, shading;
        static readonly JObject[] pages = new JObject[2], canvases = new JObject[2], overlays = new JObject[2];
        static int back, overlayWidth, overlayHeight, lastFov = 105;

        static T Held<T>(List<JObject> held, T o) where T : JObject { if (o != null) held.Add(o); return o; }
        static T Keep<T>(T o) where T : JObject => Held(refs, o);

        public static bool Missing(JObject o) => o == null || o.Handle == IntPtr.Zero;

        public static void Release(List<JObject> held)
        {
            foreach (var o in held)
                if (!Missing(o)) JNI.DeleteGlobalRef(o);
            held.Clear();
        }

        public static void Apply(float fov, MelonLogger.Instance log)
        {
            if (failed) return;
            try
            {
                if (TryApply((int)MathF.Round(fov)) && !applied) { applied = true; log.Msg("Radar restyled"); }
            }
            catch (Exception e) { failed = true; log.Warning("Could not restyle the radar: " + e); }
            finally { Release(refs); }
        }

        // The bottom screen's window and map, or null while not showing. References go into "held" for release.
        public static JObject Screen(List<JObject> held)
        {
            // App classes are only visible to the app's class loader, not to FindClass from native code.
            var threadClass = JNI.FindClass("android/app/ActivityThread");
            var app = Held(held, JNI.CallStaticObjectMethod<JObject>(threadClass,
                JNI.GetStaticMethodID(threadClass, "currentApplication", "()Landroid/app/Application;")));
            var appClass = Held(held, JNI.GetObjectClass(app));
            var loader = Held(held, JNI.CallObjectMethod<JObject>(app,
                JNI.GetMethodID(appClass, "getClassLoader", "()Ljava/lang/ClassLoader;")));
            var loadClass = JNI.GetMethodID(Held(held, JNI.GetObjectClass(loader)), "loadClass", "(Ljava/lang/String;)Ljava/lang/Class;");
            // Companion loaded from the Mods folder: its classes are in that loader instead of the app's.
            var link = Held(held, JNI.CallObjectMethod<JClass>(Companion.Loader ?? loader, loadClass,
                new JValue(Held(held, JNI.NewString("dev.thorcompanion.GameLink")))));
            var screen = Held(held, JNI.GetStaticObjectField<JObject>(link,
                JNI.GetStaticFieldID(link, "shown", "Ldev/thorcompanion/BottomPresentation;")));
            return Missing(screen) ? null : screen;
        }

        public static JObject MapView(List<JObject> held)
        {
            var screen = Screen(held);
            if (screen == null) return null;
            var view = Field(held, screen, "map", "Ldev/thorcompanion/MapView;");
            return Missing(view) ? null : view;
        }

        // Whether the bottom screen holds the layout of this level. True while there is no screen to ask.
        public static bool HasMap(string level)
        {
            try
            {
                var view = MapView(refs);
                if (view == null) return true;
                if (Missing(Field(refs, view, "mapBmp", "Landroid/graphics/Bitmap;"))) return false;
                var held = Field(refs, view, "mapLevel", "Ljava/lang/String;");
                return JNI.CallMethod<bool>(held, Java.Method("java/lang/Object", "equals", "(Ljava/lang/Object;)Z"),
                    new JValue(art.Text(level)));
            }
            catch (Exception) { return true; }
            finally { Release(refs); art.Release(); }
        }

        public static JObject Field(List<JObject> held, JObject owner, string name, string signature) =>
            Held(held, JNI.GetObjectField<JObject>(owner,
                JNI.GetFieldID(Held(held, JNI.GetObjectClass(owner)), name, signature)));

        static JObject Constant(string type, string name)
        {
            var owner = JNI.FindClass(type);
            return Keep(JNI.GetStaticObjectField<JObject>(owner, JNI.GetStaticFieldID(owner, name, "L" + type + ";")));
        }

        static bool TryApply(int fov)
        {
            var view = MapView(refs);
            if (view == null) return false;

            var both = Constant("android/graphics/Paint$Style", "FILL_AND_STROKE");
            var round = Constant("android/graphics/Paint$Join", "ROUND");
            Dots(view, "enemyFill", Color, Grow, both, round);
            Dots(view, "enemyDark", Color, Grow, both, round);
            Dots(view, "enemyCore", Core, Grow / 2f, both, round);

            // The plain range rings and solid wedge give way to the overlay.
            // They are drawn under the map, so filled out to the whole screen they are the gray of unseen ground.
            Dots(view, "ringPaint", Fog, 6000f, both, round);
            SetColor(Field(refs, view, "conePaint", "Landroid/graphics/Paint;"), 0);
            lastFov = fov;
            Overlay(view);
            ZoomOut(view);
            return true;
        }

        // Shows more of the level than the app's zoom setting does, then applies the player's zoom slider.
        const float ZoomScale = 0.75f;
        static JObject zoomed; // the view already adjusted: the app makes a new one when its settings change
        static float appZoom;  // what the app gave that view
        static bool appRotate;
        public static float BaseZoom = ZoomScale; // the map's zoom before the player's slider

        static void ZoomOut(JObject view)
        {
            var zoom = JNI.GetFieldID(Keep(JNI.GetObjectClass(view)), "zoom", "F");
            if (zoomed == null || !JNI.IsSameObject(view, zoomed))
            {
                appZoom = JNI.GetField<float>(view, zoom);
                appRotate = JNI.GetField<bool>(view, JNI.GetFieldID(Keep(JNI.GetObjectClass(view)), "rotateWithPlayer", "Z"));
                if (zoomed != null) JNI.DeleteGlobalRef(zoomed);
                zoomed = JNI.NewGlobalRef<JObject>(view);
            }
            BaseZoom = appZoom * ZoomScale;
            JNI.SetField(view, zoom, BaseZoom * Settings.MapZoom);
            JNI.SetField(view, JNI.GetFieldID(Keep(JNI.GetObjectClass(view)), "rotateWithPlayer", "Z"),
                appRotate && Settings.MapRotate);
        }

        static void SetColor(JObject paint, int color) =>
            JNI.CallVoidMethod(paint, JNI.GetMethodID(Keep(JNI.GetObjectClass(paint)), "setColor", "(I)V"), new JValue(color));

        static void Dots(JObject view, string field, int color, float width, JObject style, JObject join)
        {
            var paint = Field(refs, view, field, "Landroid/graphics/Paint;");
            var type = Keep(JNI.GetObjectClass(paint));
            SetColor(paint, color);
            JNI.CallVoidMethod(paint, JNI.GetMethodID(type, "setStyle", "(Landroid/graphics/Paint$Style;)V"), new JValue(style));
            JNI.CallVoidMethod(paint, JNI.GetMethodID(type, "setStrokeJoin", "(Landroid/graphics/Paint$Join;)V"), new JValue(join));
            JNI.CallVoidMethod(paint, JNI.GetMethodID(type, "setStrokeWidth", "(F)V"), new JValue(width));
        }

        // Turns the faded pentagram a step; called while the map is showing.
        public static void Spin(MelonLogger.Instance log)
        {
            if (failed || !applied) return;
            try
            {
                var view = MapView(refs);
                if (view != null) Overlay(view);
            }
            catch (Exception e) { failed = true; log.Warning("Could not turn the pentagram: " + e); }
            finally { art.Release(); Release(refs); }
        }

        // A faded, slowly turning pentagram and the outline of the camera's field of view. The screen's edge
        // shading is the one full-screen layer drawn over the map, so its shader is replaced by the shading with
        // these drawn on it.
        static void Overlay(JObject view)
        {
            var vignette = Field(refs, view, "vignette", "Landroid/graphics/Paint;");
            var paintType = Keep(JNI.GetObjectClass(vignette));
            var getShader = JNI.GetMethodID(paintType, "getShader", "()Landroid/graphics/Shader;");
            var setShader = JNI.GetMethodID(paintType, "setShader", "(Landroid/graphics/Shader;)Landroid/graphics/Shader;");
            var current = Keep(JNI.CallObjectMethod<JObject>(vignette, getShader));
            if (Missing(current)) return; // not laid out yet

            bool ours = overlays[0] != null && (JNI.IsSameObject(current, overlays[0]) || JNI.IsSameObject(current, overlays[1]));
            if (!ours && (gradient == null || !JNI.IsSameObject(current, gradient)))
            {
                if (gradient != null) JNI.DeleteGlobalRef(gradient);
                gradient = JNI.NewGlobalRef<JObject>(current); // the app made a fresh one (new view or size)
            }

            var viewType = Keep(JNI.GetObjectClass(view));
            int w = JNI.CallMethod<int>(view, JNI.GetMethodID(viewType, "getWidth", "()I"));
            int h = JNI.CallMethod<int>(view, JNI.GetMethodID(viewType, "getHeight", "()I"));
            if (w <= 0 || h <= 0) return;

            var paintClass = JNI.FindClass("android/graphics/Paint");
            var canvasType = JNI.FindClass("android/graphics/Canvas");
            if (w != overlayWidth || h != overlayHeight) MakePages(w, h);

            back ^= 1;
            var canvas = canvases[back];
            var bitmapType = JNI.FindClass("android/graphics/Bitmap");
            JNI.CallVoidMethod(pages[back], JNI.GetMethodID(bitmapType, "eraseColor", "(I)V"), new JValue(0));
            Keep(JNI.CallObjectMethod<JObject>(shading, setShader, new JValue(gradient)));
            JNI.CallVoidMethod(canvas, JNI.GetMethodID(canvasType, "drawRect", "(FFFFLandroid/graphics/Paint;)V"),
                new JValue(0f), new JValue(0f), new JValue((float)w), new JValue((float)h), new JValue(shading));

            float cx = w / 2f, cy = h / 2f, u = Math.Min(w, h);
            float zoomNow = JNI.GetField<float>(view, JNI.GetFieldID(viewType, "zoom", "F"));
            float r = MapMemory.Radius * zoomNow * u / 80f, turn = UnityEngine.Time.unscaledTime * ScreenCurtain.Idle % 3600f;
            var setColor = JNI.GetMethodID(paintClass, "setColor", "(I)V");
            var setWidth = JNI.GetMethodID(paintClass, "setStrokeWidth", "(F)V");
            var circle = JNI.GetMethodID(canvasType, "drawCircle", "(FFFLandroid/graphics/Paint;)V");
            var line = JNI.GetMethodID(canvasType, "drawLine", "(FFFFLandroid/graphics/Paint;)V");
            void Stroke(float width, uint argb)
            {
                JNI.CallVoidMethod(pen, setWidth, new JValue(width * Chunk));
                JNI.CallVoidMethod(pen, setColor, new JValue(unchecked((int)argb)));
            }
            void Circle(float radius) =>
                JNI.CallVoidMethod(canvas, circle, new JValue(cx), new JValue(cy), new JValue(radius), new JValue(pen));
            void Line(float x0, float y0, float x1, float y1) =>
                JNI.CallVoidMethod(canvas, line, new JValue(x0), new JValue(y0), new JValue(x1), new JValue(y1), new JValue(pen));
            void Star()
            {
                for (int k = 0; k < 5; k++)
                {
                    float a = (turn + k * 144f - 90f) * MathF.PI / 180f, b = a + 144f * MathF.PI / 180f;
                    Line(cx + r * 0.93f * MathF.Cos(a), cy + r * 0.93f * MathF.Sin(a),
                         cx + r * 0.93f * MathF.Cos(b), cy + r * 0.93f * MathF.Sin(b));
                }
            }

            // The large pentagram of the menus (PixelStar.cs), faded: double ring, turning ticks, glowing star.
            Stroke(1.5f, 0x608A1408); Circle(r);
            Stroke(1f, 0x604A0C05); Circle(r * 0.93f);
            Stroke(1f, 0x608A1408);
            for (int k = 0; k < 36; k++)
            {
                float a = (-turn * 0.6f + k * 10f) * MathF.PI / 180f;
                float r0 = r * 1.05f, r1 = r * (k % 3 == 0 ? 1.15f : 1.10f);
                Line(cx + r0 * MathF.Cos(a), cy + r0 * MathF.Sin(a), cx + r1 * MathF.Cos(a), cy + r1 * MathF.Sin(a));
            }
            float pulse = 0.7f + 0.3f * MathF.Sin(UnityEngine.Time.unscaledTime * 2.2f);
            Stroke(3f, (uint)(28 * pulse) << 24 | 0xE02010); Star();
            Stroke(1f, 0x60E02010); Star();
            Stroke(1f, 0); // the view lines below use one art pixel
            // The view cone's two sides. It points up while the map turns with the player, else where they face.
            float heading = ScreenCurtain.NorthUp
                ? JNI.GetField<float>(view, JNI.GetFieldID(viewType, "dyaw", "F")) : 0f;
            float reach = r; // out to the pentagram's ring
            JNI.CallVoidMethod(pen, setColor, new JValue(unchecked((int)0x6A30FF60))); // the radar sweep's green
            foreach (float side in new[] { -1f, 1f })
            {
                float a = (-90f + heading + side * lastFov / 2f) * MathF.PI / 180f;
                JNI.CallVoidMethod(canvas, line, new JValue(cx), new JValue(cy),
                    new JValue(cx + reach * MathF.Cos(a)), new JValue(cy + reach * MathF.Sin(a)), new JValue(pen));
            }
            // The stretch of the pentagram's ring between the two sides, in the same green.
            Stroke(1.5f, 0x6A30FF60);
            JNI.CallVoidMethod(canvas, JNI.GetMethodID(canvasType, "drawArc", "(FFFFFFZLandroid/graphics/Paint;)V"),
                new JValue(cx - reach), new JValue(cy - reach), new JValue(cx + reach), new JValue(cy + reach),
                new JValue(-90f + heading - lastFov / 2f), new JValue((float)lastFov), new JValue(false), new JValue(pen));
            Stroke(1f, 0x6A30FF60);
            Keep(JNI.CallObjectMethod<JObject>(vignette, setShader, new JValue(overlays[back])));
        }

        // Drawn small and shown blown up, so the pentagram comes out in the same chunky pixels as the large one.
        static void MakePages(int w, int h)
        {
            var bitmapType = JNI.FindClass("android/graphics/Bitmap");
            var canvasType = JNI.FindClass("android/graphics/Canvas");
            var paintClass = JNI.FindClass("android/graphics/Paint");
            var newPaint = JNI.GetMethodID(paintClass, "<init>", "()V");
            if (pen == null)
            {
                shading = JNI.NewGlobalRef<JObject>(Keep(JNI.NewObject<JObject>(paintClass, newPaint)));
                pen = JNI.NewGlobalRef<JObject>(Keep(JNI.NewObject<JObject>(paintClass, newPaint)));
                JNI.CallVoidMethod(pen, JNI.GetMethodID(paintClass, "setStyle", "(Landroid/graphics/Paint$Style;)V"),
                    new JValue(Constant("android/graphics/Paint$Style", "STROKE")));
                JNI.CallVoidMethod(pen, JNI.GetMethodID(paintClass, "setStrokeWidth", "(F)V"), new JValue((float)Chunk)); // one art pixel
            }
            for (int i = 0; i < 2; i++)
            {
                if (pages[i] != null)
                {
                    JNI.DeleteGlobalRef(pages[i]); JNI.DeleteGlobalRef(canvases[i]); JNI.DeleteGlobalRef(overlays[i]);
                }
                var bitmap = Keep(JNI.CallStaticObjectMethod<JObject>(bitmapType,
                    JNI.GetStaticMethodID(bitmapType, "createBitmap", "(IILandroid/graphics/Bitmap$Config;)Landroid/graphics/Bitmap;"),
                    new JValue((w + Chunk - 1) / Chunk), new JValue((h + Chunk - 1) / Chunk),
                    new JValue(Constant("android/graphics/Bitmap$Config", "ARGB_8888"))));
                var canvas = Keep(JNI.NewObject<JObject>(canvasType,
                    JNI.GetMethodID(canvasType, "<init>", "(Landroid/graphics/Bitmap;)V"), new JValue(bitmap)));
                JNI.CallVoidMethod(canvas, JNI.GetMethodID(canvasType, "scale", "(FF)V"), new JValue(1f / Chunk), new JValue(1f / Chunk));
                pages[i] = JNI.NewGlobalRef<JObject>(bitmap);
                canvases[i] = JNI.NewGlobalRef<JObject>(canvas);
                overlays[i] = JNI.NewGlobalRef<JObject>(PixelStar.Blocky(art, bitmap, Chunk));
            }
            overlayWidth = w; overlayHeight = h;
        }
    }
}