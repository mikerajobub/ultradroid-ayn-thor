// Draws the enemy markers. The bottom screen's map view only knows how to draw diamonds, so the markers are
// painted onto a copy of its level-layout bitmap, which it already shows in the same chunky style. Two copies
// take turns, so the screen only ever sees a finished one; the app's own bitmap is never touched.
using System;
using System.Collections.Generic;
using System.IO;
using JNISharp.NativeInterface;
using MelonLoader;

namespace ThorCompanion
{
    static class EnemyMarkers
    {
        const int Body = unchecked((int)0xFF00F6FF);     // cyan: nothing else on the map is cool-toned
        const int Outline = unchecked((int)0xFF0B0504);
        const float Period = 1.7f;                       // seconds per radar sweep
        static readonly int[] Trail = { 0x6A30FF60, 0x3830FF60, 0x1A30FF60 }; // faint green, fading behind
        const int Art = 4;                               // sprite pixels per art pixel
        public const int Boss = -100;                    // a boss of enemy type t is marked as Boss - t
        const int FaceCells = 7;                         // a face picture is 28 pixels square

        static readonly List<(float x, float y, float r)>[] drawn = { new(), new() }; // what is painted on each copy
        static readonly List<JObject> refs = new List<JObject>();
        static readonly Dictionary<int, (JObject bitmap, int cells)> sprites = new Dictionary<int, (JObject, int)>();
        static JObject clean;                            // the app's own level bitmap
        static readonly JObject[] pages = new JObject[2];
        static int back;
        static JObject pen, copyPen, beam;
        public static bool Failed { get; private set; }
        static readonly List<(float x, float z, float r)> revealed = new(); // to repaint from the app's bitmap

        public static void Dirty(float x, float z, float radius) => revealed.Add((x, z, radius));

        static T Keep<T>(T o) where T : JObject { if (o != null) refs.Add(o); return o; }

        // pulse: the player's position and view angle, or null when there is nothing to sweep.
        public static void Draw(List<(float x, float z, int type)> marks, float yaw, (float x, float z, float fov)? pulse, MelonLogger.Instance log)
        {
            if (Failed || (marks.Count == 0 && drawn[0].Count == 0 && drawn[1].Count == 0 && pulse == null)) return;
            try { Paint(marks, yaw, pulse); }
            catch (Exception e) { Failed = true; log.Warning("Could not draw the enemy markers: " + e); }
            finally { RadarStyle.Release(refs); }
        }

        static JObject Constant(string type, string name)
        {
            var owner = JNI.FindClass(type);
            return Keep(JNI.GetStaticObjectField<JObject>(owner, JNI.GetStaticFieldID(owner, name, "L" + type + ";")));
        }

        static JMethodID Method(string type, string name, string signature) =>
            JNI.GetMethodID(JNI.FindClass(type), name, signature);

        static JObject New(string type, string signature, params JValue[] args) =>
            JNI.NewObject<JObject>(JNI.FindClass(type), Method(type, "<init>", signature), args);

        static JObject CanvasFor(JObject bitmap) =>
            Keep(New("android/graphics/Canvas", "(Landroid/graphics/Bitmap;)V", new JValue(bitmap)));

        // Created once: a pen for filling sprites, and one that copies pixels exactly (transparent ones too).
        static void Pens()
        {
            if (pen != null) return;
            pen = New("android/graphics/Paint", "()V");
            copyPen = New("android/graphics/Paint", "()V");
            beam = New("android/graphics/Paint", "()V");
            JNI.CallVoidMethod(beam, Method("android/graphics/Paint", "setStyle", "(Landroid/graphics/Paint$Style;)V"),
                new JValue(Constant("android/graphics/Paint$Style", "STROKE")));
            JNI.CallVoidMethod(pen, Method("android/graphics/Paint", "setFilterBitmap", "(Z)V"), new JValue(false));
            var xfer = Keep(New("android/graphics/PorterDuffXfermode", "(Landroid/graphics/PorterDuff$Mode;)V",
                new JValue(Constant("android/graphics/PorterDuff$Mode", "SRC"))));
            Keep(JNI.CallObjectMethod<JObject>(copyPen,
                Method("android/graphics/Paint", "setXfermode", "(Landroid/graphics/Xfermode;)Landroid/graphics/Xfermode;"), new JValue(xfer)));
        }

        static (JObject bitmap, int cells) Sprite(int type)
        {
            if (sprites.TryGetValue(type, out var made)) return made;
            if (type >= MapMemory.Icon)
            {
                var picture = Settings.MapIcon(type - MapMemory.Icon);
                if (picture == null) return (null, 0);
                return sprites[type] = (picture, 11); // 9 art pixels and the outline
            }
            bool boss = type <= Boss;
            // the game's own picture of the enemy, where it has been put beside the mod
            var file = Path.Combine(MelonLoader.Utils.MelonEnvironment.ModsDirectory, "enemyicons",
                (boss ? Boss - type : type) + ".png");
            if (File.Exists(file))
            {
                var decoder = JNI.FindClass("android/graphics/BitmapFactory");
                var path = JNI.NewString(file);
                var face = JNI.CallStaticObjectMethod<JObject>(decoder, JNI.GetStaticMethodID(decoder, "decodeFile",
                    "(Ljava/lang/String;)Landroid/graphics/Bitmap;"), new JValue(path));
                path.Dispose();
                if (face != null && !RadarStyle.Missing(face))
                {
                    JNI.CallVoidMethod(face, Method("android/graphics/Bitmap", "setDensity", "(I)V"), new JValue(0));
                    return sprites[type] = (face, FaceCells);
                }
            }
            var art = EnemySprites.For(boss ? EnemySprites.Skull : type);
            int cells = art.Length + 2; // room for the outline
            var factory = JNI.FindClass("android/graphics/Bitmap");
            var bitmap = JNI.CallStaticObjectMethod<JObject>(factory,
                JNI.GetStaticMethodID(factory, "createBitmap", "(IILandroid/graphics/Bitmap$Config;)Landroid/graphics/Bitmap;"),
                new JValue(cells * Art), new JValue(cells * Art), new JValue(Constant("android/graphics/Bitmap$Config", "ARGB_8888")));
            var canvas = CanvasFor(bitmap);
            var setColor = Method("android/graphics/Paint", "setColor", "(I)V");
            var rect = Method("android/graphics/Canvas", "drawRect", "(FFFFLandroid/graphics/Paint;)V");
            foreach (var (colour, grow) in new[] { (Outline, Art), (Body, 0) })
            {
                JNI.CallVoidMethod(pen, setColor, new JValue(colour));
                for (int row = 0; row < art.Length; row++)
                    for (int col = 0; col < art.Length; col++)
                    {
                        if (art[row][col] != '#') continue;
                        // Stored upside down: the map flips it, because +y is up on screen.
                        float left = (col + 1) * Art, top = (art.Length - row) * Art;
                        JNI.CallVoidMethod(canvas, rect, new JValue(left - grow), new JValue(top - grow),
                            new JValue(left + Art + grow), new JValue(top + Art + grow), new JValue(pen));
                    }
            }
            return sprites[type] = (bitmap, cells);
        }

        static void Paint(List<(float x, float z, int type)> marks, float yaw, (float x, float z, float fov)? pulse)
        {
            var view = RadarStyle.MapView(refs);
            if (view == null) return;
            var viewType = Keep(JNI.GetObjectClass(view));
            var mapField = JNI.GetFieldID(viewType, "mapBmp", "Landroid/graphics/Bitmap;");
            var shown = Keep(JNI.GetObjectField<JObject>(view, mapField));
            if (RadarStyle.Missing(shown)) return;
            // Wait for ThorPanel to restyle a fresh map (it marks the corner pixel) before painting on it.
            if (!Settings.Unavailable && JNI.CallMethod<int>(shown, Method("android/graphics/Bitmap", "getPixel", "(II)I"),
                    new JValue(0), new JValue(0)) != unchecked((int)0xFF010203)) return;
            float minX = JNI.GetField<float>(view, JNI.GetFieldID(viewType, "mapMinX", "F"));
            float minZ = JNI.GetField<float>(view, JNI.GetFieldID(viewType, "mapMinZ", "F"));
            float scale = JNI.GetField<float>(view, JNI.GetFieldID(viewType, "ppu", "F"));
            Pens();

            bool ours = pages[0] != null && (JNI.IsSameObject(shown, pages[0]) || JNI.IsSameObject(shown, pages[1]));
            if (!ours) // new level, floor or screen: the app put up a fresh bitmap
            {
                if (clean != null)
                {
                    JNI.DeleteGlobalRef(clean);
                    foreach (var page in pages) JNI.DeleteGlobalRef(page);
                }
                clean = JNI.NewGlobalRef<JObject>(shown);
                var copy = Method("android/graphics/Bitmap", "copy", "(Landroid/graphics/Bitmap$Config;Z)Landroid/graphics/Bitmap;");
                var argb = Constant("android/graphics/Bitmap$Config", "ARGB_8888");
                for (int i = 0; i < 2; i++)
                {
                    pages[i] = JNI.CallObjectMethod<JObject>(clean, copy, new JValue(argb), new JValue(true));
                    drawn[i].Clear();
                }
            }

            foreach (var (wx, wz, wr) in revealed)
                foreach (var list in drawn)
                    list.Add(((wx - minX) * scale, (wz - minZ) * scale, wr * scale + 2f));
            revealed.Clear();

            back ^= 1;
            var marksHere = drawn[back];
            var canvas = CanvasFor(pages[back]);
            const string type = "android/graphics/Canvas";
            var save = Method(type, "save", "()I");
            var restore = Method(type, "restore", "()V");
            var clip = Method(type, "clipRect", "(FFFF)Z");
            var move = Method(type, "translate", "(FF)V");
            var turn = Method(type, "rotate", "(F)V");
            var zoom = Method(type, "scale", "(FF)V");
            var blit = Method(type, "drawBitmap", "(Landroid/graphics/Bitmap;FFLandroid/graphics/Paint;)V");

            foreach (var (x, y, r) in marksHere) // erase what this copy showed two passes ago
            {
                JNI.CallMethod<int>(canvas, save);
                JNI.CallMethod<bool>(canvas, clip, new JValue(x - r), new JValue(y - r), new JValue(x + r), new JValue(y + r));
                JNI.CallVoidMethod(canvas, blit, new JValue(clean), new JValue(0f), new JValue(0f), new JValue(copyPen));
                JNI.CallVoidMethod(canvas, restore);
            }
            marksHere.Clear();

            if (pulse is { } sweep) // drawn first, so the markers stay on top of it
            {
                float zoomLevel = JNI.GetField<float>(view, JNI.GetFieldID(viewType, "zoom", "F"));
                float reach = MapMemory.Radius;                                // the pentagram's ring: what gets revealed
                float head = UnityEngine.Time.unscaledTime % Period / Period * reach;
                float x = (sweep.x - minX) * scale, y = (sweep.z - minZ) * scale;
                var arc = Method(type, "drawArc", "(FFFFFFZLandroid/graphics/Paint;)V");
                var width = Method("android/graphics/Paint", "setStrokeWidth", "(F)V");
                var setColor = Method("android/graphics/Paint", "setColor", "(I)V");
                JNI.CallVoidMethod(beam, width, new JValue(1.3f * scale));
                for (int band = 0; band < Trail.Length; band++)
                {
                    float r = (head - band * 1.3f) * scale;
                    if (r <= 0f) continue;
                    JNI.CallVoidMethod(beam, setColor, new JValue(Trail[band]));
                    JNI.CallVoidMethod(canvas, arc, new JValue(x - r), new JValue(y - r), new JValue(x + r), new JValue(y + r),
                        new JValue(90f - yaw - sweep.fov / 2f), new JValue(sweep.fov), new JValue(false), new JValue(beam));
                }
                marksHere.Add((x, y, (reach + 2f) * scale));
            }

            foreach (var (wx, wz, kind) in marks)
            {
                var (sprite, cells) = Sprite(kind);
                if (sprite == null) continue;
                // World units per art pixel: fodder gets fatter pixels so it is still easy to see.
                // Art sizes (with outline): fodder 5, standard 7, heavy 9, supreme and skull 11 cells.
                // a quarter smaller than the old symbols; bosses stay the largest
                float cell = (kind <= Boss ? 0.8f : cells <= 5 ? 1.0f : cells <= 7 ? 0.75f : cells <= 9 ? 0.65f : 0.6f) * 0.75f * scale;
                if (cells == FaceCells && kind < MapMemory.Icon) cell = (kind <= Boss ? 6.6f : 4.2f) / FaceCells * scale;
                if (kind >= MapMemory.Icon) cell = 0.45f * scale / Settings.MapZoom;
                else cell *= Settings.DotSize / Settings.MapZoom; // same size on screen at any zoom
                float x = (wx - minX) * scale, y = (wz - minZ) * scale, half = cells * Art / 2f;
                JNI.CallMethod<int>(canvas, save);
                JNI.CallVoidMethod(canvas, move, new JValue(x), new JValue(y));
                JNI.CallVoidMethod(canvas, turn, new JValue(Settings.MapRotate ? -yaw : 0f)); // stay upright on screen
                JNI.CallVoidMethod(canvas, zoom, new JValue(cell / Art), new JValue(cell / Art));
                JNI.CallVoidMethod(canvas, blit, new JValue(sprite), new JValue(-half), new JValue(-half), new JValue(pen));
                JNI.CallVoidMethod(canvas, restore);
                marksHere.Add((x, y, cells * cell * 0.75f)); // covers the marker at any angle
            }
            JNI.SetObjectField(view, mapField, pages[back]);
        }
    }
}