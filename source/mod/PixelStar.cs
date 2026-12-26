// The spinning pentagram, drawn by the mod on a coarse pixel grid. It is the app's PentagramView redrawn into
// a small bitmap which is then blown up without smoothing, so every part of it lands on the same chunky pixels.
// Drawing it here also gives control of the spin, for the wind-up before the minimap deploys.
using System;
using JNISharp.NativeInterface;

namespace ThorCompanion
{
    static class PixelStar
    {
        public const int Pixel = 9;            // screen pixels per art pixel
        const int Embers = 28;

        static readonly Java java = new Java();
        static readonly JObject[] pages = new JObject[2], shaders = new JObject[2];
        static JObject pen;
        static int back, width, height;
        static float spin, lastTime;
        static readonly float[] ex = new float[Embers], ey = new float[Embers], es = new float[Embers], ep = new float[Embers];
        static readonly Random random = new Random();

        public static bool Owns(JObject shader) =>
            shaders[0] != null && (JNI.IsSameObject(shader, shaders[0]) || JNI.IsSameObject(shader, shaders[1]));

        // A shader that shows a bitmap of one art pixel per cell over the whole view, with hard edges.
        public static JObject Blocky(Java refs, JObject bitmap, int pixel)
        {
            var clamp = refs.Constant("android/graphics/Shader$TileMode", "CLAMP");
            var shader = refs.New("android/graphics/BitmapShader",
                "(Landroid/graphics/Bitmap;Landroid/graphics/Shader$TileMode;Landroid/graphics/Shader$TileMode;)V",
                new JValue(bitmap), new JValue(clamp), new JValue(clamp));
            var matrix = refs.New("android/graphics/Matrix", "()V");
            JNI.CallVoidMethod(matrix, Java.Method("android/graphics/Matrix", "setScale", "(FF)V"),
                new JValue((float)pixel), new JValue((float)pixel));
            JNI.CallVoidMethod(shader, Java.Method("android/graphics/Shader", "setLocalMatrix", "(Landroid/graphics/Matrix;)V"),
                new JValue(matrix));
            JNI.CallVoidMethod(shader, Java.Method("android/graphics/BitmapShader", "setFilterMode", "(I)V"),
                new JValue(1)); // nearest
            return shader;
        }

        static void Make(int w, int h)
        {
            for (int i = 0; i < 2; i++)
            {
                if (pages[i] != null) { JNI.DeleteGlobalRef(pages[i]); JNI.DeleteGlobalRef(shaders[i]); }
                var bitmap = java.Bitmap((w + Pixel - 1) / Pixel, (h + Pixel - 1) / Pixel);
                var shader = Blocky(java, bitmap, Pixel);
                pages[i] = JNI.NewGlobalRef<JObject>(bitmap);
                shaders[i] = JNI.NewGlobalRef<JObject>(shader);
            }
            if (pen == null) pen = JNI.NewGlobalRef<JObject>(java.New("android/graphics/Paint", "()V"));
            width = w; height = h;
            for (int i = 0; i < Embers; i++)
            {
                ex[i] = (float)random.NextDouble() * w; ey[i] = (float)random.NextDouble() * h;
                es[i] = 20f + (float)random.NextDouble() * 60f; ep[i] = (float)random.NextDouble() * 6.28f;
            }
        }

        // Draws the next frame and returns the shader showing it.
        // speed: degrees per second. heat: 0..1, how far the wind-up has gone. cover: width of the closing frame.
        public static JObject Frame(int w, int h, float time, float speed, float heat, JObject shading, float cover)
        {
            try
            {
                if (w != width || h != height) Make(w, h);
                float dt = Math.Clamp(time - lastTime, 0f, 0.1f);
                lastTime = time;
                spin = (spin + speed * dt) % 3600f;

                back ^= 1;
                var canvas = java.Canvas(pages[back]);
                const string c = "android/graphics/Canvas", p = "android/graphics/Paint";
                var color = Java.Method(p, "setColor", "(I)V");
                var stroke = Java.Method(p, "setStrokeWidth", "(F)V");
                var style = Java.Method(p, "setStyle", "(Landroid/graphics/Paint$Style;)V");
                var circle = Java.Method(c, "drawCircle", "(FFFLandroid/graphics/Paint;)V");
                var line = Java.Method(c, "drawLine", "(FFFFLandroid/graphics/Paint;)V");
                var rect = Java.Method(c, "drawRect", "(FFFFLandroid/graphics/Paint;)V");
                JNI.CallVoidMethod(pen, Java.Method(p, "setAntiAlias", "(Z)V"), new JValue(false)); // hard pixel edges
                var outline = java.Constant("android/graphics/Paint$Style", "STROKE");
                var fill = java.Constant("android/graphics/Paint$Style", "FILL");

                JNI.CallVoidMethod(canvas, Java.Method(c, "drawColor", "(I)V"), new JValue(unchecked((int)0xFF0B0504)));
                JNI.CallVoidMethod(canvas, Java.Method(c, "scale", "(FF)V"), new JValue(1f / Pixel), new JValue(1f / Pixel));

                float cx = w / 2f, cy = h / 2f, r = Math.Min(w, h) * 0.36f;
                void Colour(uint argb) => JNI.CallVoidMethod(pen, color, new JValue(unchecked((int)argb)));
                void Width(float value) => JNI.CallVoidMethod(pen, stroke, new JValue(value));
                void Circle(float radius) =>
                    JNI.CallVoidMethod(canvas, circle, new JValue(cx), new JValue(cy), new JValue(radius), new JValue(pen));
                void Line(float x0, float y0, float x1, float y1) =>
                    JNI.CallVoidMethod(canvas, line, new JValue(x0), new JValue(y0), new JValue(x1), new JValue(y1), new JValue(pen));

                // a stepped glow behind the star, brighter as it winds up
                JNI.CallVoidMethod(pen, style, new JValue(fill));
                for (int i = 0; i < 3; i++)
                {
                    Colour((uint)(14 + 26 * heat) << 24 | 0xA01808);
                    Circle(r * (1.05f - i * 0.27f));
                }

                JNI.CallVoidMethod(pen, style, new JValue(outline));
                Width(Pixel * 1.5f); Colour(0xFF8A1408); Circle(r);
                Width(Pixel); Colour(0xFF4A0C05); Circle(r * 0.93f);

                Width(Pixel); Colour(0xFF8A1408);
                for (int k = 0; k < 36; k++)
                {
                    float a = (-spin * 0.6f + k * 10f) * MathF.PI / 180f;
                    float r0 = r * 1.05f, r1 = r * (k % 3 == 0 ? 1.15f : 1.10f);
                    Line(cx + r0 * MathF.Cos(a), cy + r0 * MathF.Sin(a), cx + r1 * MathF.Cos(a), cy + r1 * MathF.Sin(a));
                }

                void Star()
                {
                    for (int k = 0; k < 5; k++)
                    {
                        float a = (spin + k * 144f - 90f) * MathF.PI / 180f, b = a + 144f * MathF.PI / 180f;
                        Line(cx + r * 0.93f * MathF.Cos(a), cy + r * 0.93f * MathF.Sin(a),
                             cx + r * 0.93f * MathF.Cos(b), cy + r * 0.93f * MathF.Sin(b));
                    }
                }
                float pulse = 0.7f + 0.3f * MathF.Sin(time * 2.2f);
                Width(Pixel * 3f); Colour((uint)(70 * pulse + 80 * heat) << 24 | 0xE02010); Star();
                Width(Pixel); Colour(heat > 0.85f ? 0xFFFFAA20 : 0xFFE02010); Star();

                JNI.CallVoidMethod(pen, style, new JValue(fill));
                for (int i = 0; i < Embers; i++)
                {
                    ey[i] -= es[i] * dt * (h / 1000f) * 2.2f; ep[i] += dt * 2f; ex[i] += MathF.Sin(ep[i]) * 18f * dt;
                    if (ey[i] < -Pixel) { ey[i] = h + Pixel; ex[i] = (float)random.NextDouble() * w; }
                    int shade = (int)(ep[i] * 3f) & 3;
                    Colour(shade == 0 ? 0xFFFFD040 : shade == 1 ? 0xFFE02010 : 0xFFFF7A10);
                    float size = es[i] > 55f ? Pixel * 2 : Pixel;
                    float x = MathF.Floor(ex[i] / Pixel) * Pixel, y = MathF.Floor(ey[i] / Pixel) * Pixel;
                    JNI.CallVoidMethod(canvas, rect, new JValue(x), new JValue(y), new JValue(x + size), new JValue(y + size),
                        new JValue(pen));
                }

                if (shading != null) // the app's own darkened edges
                {
                    var edge = java.New(p, "()V");
                    java.Keep(JNI.CallObjectMethod<JObject>(edge,
                        Java.Method(p, "setShader", "(Landroid/graphics/Shader;)Landroid/graphics/Shader;"), new JValue(shading)));
                    JNI.CallVoidMethod(canvas, rect, new JValue(0f), new JValue(0f), new JValue((float)w), new JValue((float)h),
                        new JValue(edge));
                }

                if (cover > 0f)
                {
                    JNI.CallVoidMethod(pen, style, new JValue(outline));
                    Width(cover); Colour(0xFF000000);
                    JNI.CallVoidMethod(canvas, rect, new JValue(0f), new JValue(0f), new JValue((float)w), new JValue((float)h),
                        new JValue(pen));
                }
                return shaders[back];
            }
            finally { java.Release(); }
        }
    }
}
