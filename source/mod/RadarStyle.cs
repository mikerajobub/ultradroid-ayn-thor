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
        const float Grow = 2.4f;                      // outline width in world units; dots end up ~4x wider

        static bool failed, applied;
        // The bridge hands back global references and never frees them, so every one a pass receives is
        // collected and released at the end. Never release FindClass results: the bridge caches and reuses those.
        static readonly List<JObject> refs = new List<JObject>();
        const int Chunk = PixelStar.Pixel;
        static readonly Java art = new Java();
        static JObject gradient, overlay; // kept between passes: the app's edge shading and our replacement for it
        static int overlayFov;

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
            SetColor(Field(refs, view, "ringPaint", "Landroid/graphics/Paint;"), 0);
            SetColor(Field(refs, view, "conePaint", "Landroid/graphics/Paint;"), 0);
            Overlay(view, fov);
            ZoomOut(view);
            return true;
        }

        // Shows more of the level than the app's zoom setting does, then applies the player's zoom slider.
        const float ZoomScale = 0.75f;
        static JObject zoomed; // the view already adjusted: the app makes a new one when its settings change
        static float appZoom;  // what the app gave that view

        static void ZoomOut(JObject view)
        {
            var zoom = JNI.GetFieldID(Keep(JNI.GetObjectClass(view)), "zoom", "F");
            if (zoomed == null || !JNI.IsSameObject(view, zoomed))
            {
                appZoom = JNI.GetField<float>(view, zoom);
                if (zoomed != null) JNI.DeleteGlobalRef(zoomed);
                zoomed = JNI.NewGlobalRef<JObject>(view);
            }
            JNI.SetField(view, zoom, appZoom * ZoomScale * Settings.MapZoom);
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

        // A faded pentagram and the outline of the camera's field of view. The screen's edge shading is the one
        // full-screen layer drawn over the map, so its shader is replaced by the shading with these drawn on it.
        static void Overlay(JObject view, int fov)
        {
            var vignette = Field(refs, view, "vignette", "Landroid/graphics/Paint;");
            var paintType = Keep(JNI.GetObjectClass(vignette));
            var getShader = JNI.GetMethodID(paintType, "getShader", "()Landroid/graphics/Shader;");
            var setShader = JNI.GetMethodID(paintType, "setShader", "(Landroid/graphics/Shader;)Landroid/graphics/Shader;");
            var current = Keep(JNI.CallObjectMethod<JObject>(vignette, getShader));
            if (Missing(current)) return; // not laid out yet

            bool ours = overlay != null && JNI.IsSameObject(current, overlay);
            if (ours && fov == overlayFov) return;
            if (!ours)
            {
                if (overlay != null && fov == overlayFov && gradient != null && JNI.IsSameObject(current, gradient))
                {
                    Keep(JNI.CallObjectMethod<JObject>(vignette, setShader, new JValue(overlay)));
                    return;
                }
                if (gradient != null) JNI.DeleteGlobalRef(gradient);
                gradient = JNI.NewGlobalRef<JObject>(current); // the app made a fresh one (new view or size)
            }

            var viewType = Keep(JNI.GetObjectClass(view));
            int w = JNI.CallMethod<int>(view, JNI.GetMethodID(viewType, "getWidth", "()I"));
            int h = JNI.CallMethod<int>(view, JNI.GetMethodID(viewType, "getHeight", "()I"));
            if (w <= 0 || h <= 0) return;

            var bitmapType = JNI.FindClass("android/graphics/Bitmap");
            var bitmap = Keep(JNI.CallStaticObjectMethod<JObject>(bitmapType,
                JNI.GetStaticMethodID(bitmapType, "createBitmap", "(IILandroid/graphics/Bitmap$Config;)Landroid/graphics/Bitmap;"),
                new JValue((w + Chunk - 1) / Chunk), new JValue((h + Chunk - 1) / Chunk),
                new JValue(Constant("android/graphics/Bitmap$Config", "ARGB_8888"))));
            var canvasType = JNI.FindClass("android/graphics/Canvas");
            var canvas = Keep(JNI.NewObject<JObject>(canvasType,
                JNI.GetMethodID(canvasType, "<init>", "(Landroid/graphics/Bitmap;)V"), new JValue(bitmap)));
            var paintClass = JNI.FindClass("android/graphics/Paint");
            var newPaint = JNI.GetMethodID(paintClass, "<init>", "()V");
            var shading = Keep(JNI.NewObject<JObject>(paintClass, newPaint));
            Keep(JNI.CallObjectMethod<JObject>(shading, setShader, new JValue(gradient)));
            var pen = Keep(JNI.NewObject<JObject>(paintClass, newPaint));
            JNI.CallVoidMethod(pen, JNI.GetMethodID(paintClass, "setStyle", "(Landroid/graphics/Paint$Style;)V"),
                new JValue(Constant("android/graphics/Paint$Style", "STROKE")));
            var setWidth = JNI.GetMethodID(paintClass, "setStrokeWidth", "(F)V");
            JNI.CallVoidMethod(pen, setWidth, new JValue((float)Chunk)); // one art pixel

            // drawn small and shown blown up, so the pentagram comes out in the same chunky pixels as the spinning one
            JNI.CallVoidMethod(canvas, JNI.GetMethodID(canvasType, "scale", "(FF)V"), new JValue(1f / Chunk), new JValue(1f / Chunk));
            JNI.CallVoidMethod(canvas, JNI.GetMethodID(canvasType, "drawRect", "(FFFFLandroid/graphics/Paint;)V"),
                new JValue(0f), new JValue(0f), new JValue((float)w), new JValue((float)h), new JValue(shading));

            float cx = w / 2f, cy = h / 2f, u = Math.Min(w, h);
            float r = u * 0.45f;
            SetColor(pen, unchecked((int)0x38FF3018)); // faded red
            JNI.CallVoidMethod(canvas, JNI.GetMethodID(canvasType, "drawCircle", "(FFFLandroid/graphics/Paint;)V"),
                new JValue(cx), new JValue(cy), new JValue(r), new JValue(pen));
            var line = JNI.GetMethodID(canvasType, "drawLine", "(FFFFLandroid/graphics/Paint;)V");
            for (int k = 0; k < 5; k++)
            {
                float a = (k * 144f - 90f) * MathF.PI / 180f, b = a + 144f * MathF.PI / 180f;
                JNI.CallVoidMethod(canvas, line, new JValue(cx + r * MathF.Cos(a)), new JValue(cy + r * MathF.Sin(a)),
                    new JValue(cx + r * MathF.Cos(b)), new JValue(cy + r * MathF.Sin(b)), new JValue(pen));
            }

            // The view cone's two sides. It points up, because the map turns with the player.
            float reach = u * 0.42f;
            SetColor(pen, unchecked((int)0x70FF9A20));
            foreach (float side in new[] { -1f, 1f })
            {
                float a = (-90f + side * fov / 2f) * MathF.PI / 180f;
                JNI.CallVoidMethod(canvas, line, new JValue(cx), new JValue(cy),
                    new JValue(cx + reach * MathF.Cos(a)), new JValue(cy + reach * MathF.Sin(a)), new JValue(pen));
            }
            var shader = PixelStar.Blocky(art, bitmap, Chunk);
            if (overlay != null) JNI.DeleteGlobalRef(overlay);
            overlay = JNI.NewGlobalRef<JObject>(shader);
            overlayFov = fov;
            art.Release();
            Keep(JNI.CallObjectMethod<JObject>(vignette, setShader, new JValue(overlay)));
        }
    }
}
