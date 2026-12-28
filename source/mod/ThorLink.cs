// Feeds the bottom-screen companion that is built into the ultradroid-thor APK
// (TelemetryService on 127.0.0.1:47821, newline-delimited JSON).
//
// The APK's own Frida script did this, but its IL2CPP hooks do not install once the APK is patched with
// LemonLoader, so this is a port of that script's telemetry, map, HUD-hiding and touch-control parts.
// The script still connects to the server and handles key remapping.
using System;
using System.Collections.Generic;
using System.Globalization;
using System.IO;
using System.Net.Sockets;
using System.Text;
using System.Text.Json;
using System.Threading;
using Il2Cpp;
using Il2CppInterop.Runtime;
using MelonLoader;
using UnityEngine;
using UnityEngine.SceneManagement;

namespace ThorCompanion
{
    class ThorLink
    {
        const float StateEvery = 0.033f;   // ~30 Hz, the app smooths to display refresh
        const float MapDelay = 4f;         // let the level finish spawning before scanning colliders
        const int CollidersPerFrame = 25;

        readonly MelonLogger.Instance log;
        readonly object writeLock = new object();
        StreamWriter writer;
        volatile bool running = true;
        volatile bool resendMap;

        // settings pushed by the app
        volatile bool hideTouch = true;
        volatile string[] hide = Array.Empty<string>();
        readonly HashSet<string> hidden = new HashSet<string>();

        string pendingState;               // newest state line only; older ones are dropped
        readonly AutoResetEvent wake = new AutoResetEvent(false);
        string mapLine;
        string floorRects; // the campaign layout without secret places
        string readyScene = "";
        int levelId;
        float mapAt, nextState, nextSlow;
        List<Collider> job;
        int jobIndex;
        readonly List<float> quads = new List<float>();
        readonly HashSet<string> seen = new HashSet<string>();
        string lastError;
        float floorY = float.NaN;

        public ThorLink(MelonLogger.Instance logger)
        {
            log = logger;
            new Thread(ConnectLoop) { IsBackground = true, Name = "thor-link-read" }.Start();
            new Thread(SendLoop) { IsBackground = true, Name = "thor-link-send" }.Start();
        }

        public void Stop() { running = false; wake.Set(); }

        public void NewScene()
        {
            levelId++;
            readyScene = "";
            floorRects = null;
            layers.Clear();
            layer = -1;
            try { MapMemory.NewLevel(); }
            catch (Exception e) { log.Warning("Could not reset the map memory: " + e.Message); }
            mapLine = null;
            job = null;
            mapAt = Time.unscaledTime + MapDelay;
        }

        // ---------------------------------------------------------------- socket (background threads)

        // The server takes one client and the APK's script reconnects 2 s after being replaced,
        // so reconnect at once whenever we are the one that gets dropped.
        void ConnectLoop()
        {
            bool announced = false;
            while (running)
            {
                try
                {
                    using var client = new TcpClient("127.0.0.1", 47821) { NoDelay = true };
                    var stream = client.GetStream();
                    var reader = new StreamReader(stream, Encoding.UTF8);
                    lock (writeLock)
                    {
                        writer = new StreamWriter(stream, new UTF8Encoding(false)) { NewLine = "\n" };
                        writer.WriteLine("{\"t\":\"hello\",\"v\":1,\"build\":\"ultrakill-4.2.1\"}");
                        writer.Flush();
                    }
                    // Not the map: the APK's script replaces this connection every 2 s, and each copy of the map
                    // the app receives is redrawn from scratch, which flickers. Update() sends it when it is missing.
                    if (!announced) { announced = true; log.Msg("Connected to the bottom-screen companion"); }
                    string line;
                    while (running && (line = reader.ReadLine()) != null) OnLine(line);
                }
                catch (Exception) { /* not listening yet, or we were replaced */ }
                lock (writeLock) writer = null;
                Thread.Sleep(50);
            }
        }

        void OnLine(string line)
        {
            try
            {
                using var doc = JsonDocument.Parse(line);
                var root = doc.RootElement;
                if (!root.TryGetProperty("t", out var t) || t.GetString() != "cfg") return;
                var keys = new List<string>();
                if (root.TryGetProperty("hide", out var h))
                    foreach (var k in h.EnumerateArray()) keys.Add(k.GetString());
                hide = keys.ToArray();
                hideTouch = !(root.TryGetProperty("touch", out var touch) && touch.GetString() == "show");
            }
            catch (Exception) { /* bad line: ignore */ }
        }

        void SendLoop()
        {
            while (running)
            {
                wake.WaitOne(200);
                var state = Interlocked.Exchange(ref pendingState, null);
                lock (writeLock)
                {
                    if (writer == null) continue;
                    try
                    {
                        var map = mapLine;
                        if (resendMap && map != null) { writer.WriteLine(map); resendMap = false; }
                        if (state != null) writer.WriteLine(state);
                        writer.Flush();
                    }
                    catch (Exception) { writer = null; }
                }
            }
        }

        // ---------------------------------------------------------------- game (main thread only)

        public void Update()
        {
            float now = Time.unscaledTime;
            try { LoadFloor(); }
            catch (Exception e) { log.Warning("Could not load the level layout: " + e.Message); }
            ScreenCurtain.Update(log, job == null && mapLine != null);
            try
            {
                if (now >= nextSlow) { nextSlow = now + 1f; ApplyTouch(); ApplyHud(); RadarStyle.Apply(ViewAngle(), log);
                    if (mapLine != null && !RadarStyle.HasMap("L" + levelId)) { resendMap = true; wake.Set(); } }
                if (mapAt > 0 && now >= mapAt) { mapAt = 0; StartMap(); }
                StepMap();
                if (now >= nextState) { nextState = now + StateEvery; SendState(); }
            }
            catch (Exception e) // never break the game loop, but report each new failure once
            {
                if (e.Message != lastError) log.Warning("Companion link: " + e);
                lastError = e.Message;
                job = null;
            }
        }

        // Horizontal field of view of the game camera, ignoring dash and zoom effects.
        static float ViewAngle()
        {
            var cc = CameraController.Instance;
            if (cc == null || cc.cam == null) return 105f;
            float angle = 2f * MathF.Atan(MathF.Tan(cc.defaultFov * MathF.PI / 360f) * cc.cam.aspect) * 180f / MathF.PI;
            return Math.Clamp(angle, 40f, 170f);
        }

        static string F(float v) => Math.Round(v, 1).ToString(CultureInfo.InvariantCulture);

        static bool InControl(NewMovement nm) =>
            !nm.dead && !nm.levelOver && (MapPause.Active || nm.activated && (nm.cc == null || nm.cc.activated) && Time.timeScale > 0.01f);

        void SendState()
        {
            var nm = NewMovement.Instance;
            if (nm == null || ScreenCurtain.HideMap) return; // the app shows its placeholder when telemetry stops

            var p = nm.transform.position;
            if (nm.gc == null || nm.gc.onGround || float.IsNaN(floorY)) floorY = p.y;
            float yaw = nm.cc != null ? nm.cc.rotationY : 0f;
            float speed = 0f;
            if (nm.rb != null) { var v = nm.rb.velocity; speed = MathF.Sqrt(v.x * v.x + v.z * v.z); }

            int slot = 0, variation = 0;
            string weapon = "";
            var gun = nm.gunc != null ? nm.gunc : GunControl.Instance;
            if (gun != null && !gun.noWeapons)
            {
                slot = gun.currentSlotIndex + 1;
                variation = gun.currentVariationIndex;
                if (gun.currentWeapon != null) weapon = gun.currentWeapon.name.Replace("(Clone)", "").Trim();
            }

            var sb = new StringBuilder(1024);
            sb.Append("{\"t\":\"s\",\"lvl\":\"L").Append(levelId)
              .Append("\",\"x\":").Append(F(p.x)).Append(",\"y\":").Append(F(floorY)).Append(",\"z\":").Append(F(p.z))
              .Append(",\"yaw\":").Append(F(yaw)).Append(",\"spd\":").Append(F(speed))
              .Append(",\"hp\":").Append(nm.hp).Append(",\"hpMax\":100")
              .Append(",\"stam\":").Append(F(nm.boostCharge)).Append(",\"stamMax\":300")
              .Append(",\"slot\":").Append(slot).Append(",\"var\":").Append(variation)
              .Append(",\"wpn\":").Append(JsonSerializer.Serialize(weapon))
              .Append(",\"en\":[");

            bool first = true;
            void Dot(float x, float z)
            {
                if (!first) sb.Append(',');
                first = false;
                sb.Append(F(x)).Append(',').Append(F(z));
            }
            var marks = new List<(float x, float z, int type)>();
            var tracker = EnemyTracker.Instance;
            var enemies = tracker != null ? tracker.GetCurrentEnemies() : null;
            int count = enemies != null ? Math.Min(enemies.Count, 60) : 0;
            for (int i = 0; i < count; i++)
            {
                var e = enemies[i];
                if (e == null || e.dead) continue;
                var ep = e.transform.position;
                bool boss = e.isBoss || e.GetComponent<BossHealthBar>() != null;
                marks.Add((ep.x, ep.z, boss ? EnemyMarkers.Boss - (int)e.enemyType : (int)e.enemyType));
                if (EnemyMarkers.Failed) Dot(ep.x, ep.z); // plain dots only if the markers cannot be drawn
            }

            // Landing on another height changes which layer is sharp.
            int at = LayerAt(floorY - 1.5f);
            if (at != layer)
            {
                layer = at;
                floorRects = layers[at].rects;
                Settings.MapLayer(at);
                mapLine = "{\"t\":\"map\",\"lvl\":\"L" + levelId + "\",\"r\":" + MapMemory.WithFound(floorRects) + ",\"q\":[]}";
                resendMap = true;
            }

            // The menus have a player object too, but nothing to explore.
            if (!(SceneHelper.CurrentScene ?? "").Contains("Menu")
                && MapMemory.Update(nm, InControl(nm)) && floorRects != null)
            {
                mapLine = "{\"t\":\"map\",\"lvl\":\"L" + levelId + "\",\"r\":" + MapMemory.WithFound(floorRects) + ",\"q\":[]}";
                resendMap = true;
            }
            MapMemory.Icons(marks, floorY);

            (float, float, float)? pulse = null;
            if (InControl(nm)) pulse = (p.x, p.z, ViewAngle());
            EnemyMarkers.Draw(marks, yaw, pulse, log);
            sb.Append("],\"scn\":").Append(JsonSerializer.Serialize(SceneManager.GetActiveScene().name ?? ""))
              .Append(",\"ctl\":").Append(InControl(nm) ? 1 : 0).Append('}');
            Interlocked.Exchange(ref pendingState, sb.ToString());
            wake.Set();
        }

        // ---------------------------------------------------------------- map (collider footprints)

        // Every level's floor, worked out beforehand from the game files and copied next to the mod. Sent the
        // moment the level is known, whole: nothing waits for a room to switch on, and as these are plain
        // rectangles the app draws them at any height and never redraws them.
        readonly List<(float lo, float hi, string rects)> layers = new();
        int layer = -1;

        // The layer for a floor height: stay on the current one near its edges, else the closest.
        int LayerAt(float y)
        {
            if (layers.Count == 0 || float.IsNaN(y)) return layer;
            if (layer >= 0 && y >= layers[layer].lo - 1.5f && y < layers[layer].hi + 1.5f) return layer;
            int best = 0;
            float far = float.MaxValue;
            for (int i = 0; i < layers.Count; i++)
            {
                float d = y < layers[i].lo ? layers[i].lo - y : y >= layers[i].hi ? y - layers[i].hi : 0f;
                if (d < far) { far = d; best = i; }
            }
            return best;
        }

        void LoadLayers(string file)
        {
            layers.Clear();
            layer = -1;
            floorY = float.NaN;
            if (!File.Exists(file)) return;
            var lines = File.ReadAllText(file);
            foreach (var line in lines.Split('\n'))
            {
                var v = line.Trim().Split(' ');
                if (v.Length < 6) continue;
                layers.Add((float.Parse(v[0], CultureInfo.InvariantCulture), float.Parse(v[1], CultureInfo.InvariantCulture),
                    "[" + string.Join(",", v, 2, v.Length - 2) + "]"));
            }
            Settings.MapLayers(lines);
            var pits = Path.ChangeExtension(file, ".pits");
            Settings.MapPits(File.Exists(pits) ? File.ReadAllText(pits) : "");
            var fluids = Path.ChangeExtension(file, ".fluids");
            Settings.MapFluids(File.Exists(fluids) ? File.ReadAllText(fluids) : "");
            var walls = Path.ChangeExtension(file, ".walls");
            Settings.MapWalls(File.Exists(walls) ? File.ReadAllText(walls) : "");
            var structs = Path.ChangeExtension(file, ".structs");
            MapStructures.Load(File.Exists(structs) ? File.ReadAllText(structs) : "");
        }

        void LoadFloor()
        {
            var scene = SceneHelper.CurrentScene ?? "";
            if (scene == readyScene) return;
            readyScene = scene;
            if (!scene.StartsWith("Level ")) return;
            var file = Path.Combine(MelonLoader.Utils.MelonEnvironment.ModsDirectory, "floors", scene.Substring(6) + ".json");
            if (!File.Exists(file)) return; // custom or unknown level: the collider scan still runs
            floorRects = File.ReadAllText(file).Trim();
            try { MapMemory.Load(file.Substring(0, file.Length - 5) + ".poi.json"); }
            catch (Exception e) { log.Warning("Could not load the level's secrets: " + e.Message); }
            try { LoadLayers(file.Substring(0, file.Length - 5) + ".layers"); }
            catch (Exception e) { log.Warning("Could not load the level's layers: " + e.Message); }
            var rects = MapMemory.WithFound(floorRects);
            mapLine = "{\"t\":\"map\",\"lvl\":\"L" + levelId + "\",\"r\":" + rects + ",\"q\":[]}";
            mapAt = 0;
            job = null;
            resendMap = true;
            wake.Set();
            log.Msg($"Map: whole layout of {scene} loaded");
        }

        void StartMap()
        {
            if (NewMovement.Instance == null) return;
            job = new List<Collider>();
            jobIndex = 0;
            quads.Clear();
            seen.Clear();
            foreach (var type in new[] { Il2CppType.Of<BoxCollider>(), Il2CppType.Of<MeshCollider>() })
                foreach (var o in UnityEngine.Object.FindObjectsByType(type, FindObjectsSortMode.None))
                {
                    var c = o.TryCast<Collider>();
                    if (c != null) job.Add(c);
                }
        }

        void StepMap()
        {
            if (job == null) return;
            for (int n = 0; jobIndex < job.Count && n < CollidersPerFrame; n++)
            {
                var c = job[jobIndex++];
                if (c != null && !c.isTrigger) AddFootprint(c);
            }
            if (jobIndex < job.Count) return;

            Pad();

            var sb = new StringBuilder("{\"t\":\"map\",\"lvl\":\"L").Append(levelId).Append("\",\"r\":[],\"q\":[");
            for (int i = 0; i < quads.Count; i++) { if (i > 0) sb.Append(','); sb.Append(F(quads[i])); }
            mapLine = sb.Append("]}").ToString();
            resendMap = true;
            wake.Set();
            log.Msg($"Map: {quads.Count / 10} footprints from {job.Count} colliders");
            job = null;
        }

        // Invisible points (far below any floor) that only widen the app's map bounds.
        void Pad()
        {
            if (quads.Count == 0) return;
            float x0 = float.MaxValue, x1 = float.MinValue, z0 = float.MaxValue, z1 = float.MinValue;
            for (int i = 0; i + 9 < quads.Count; i += 10)
                for (int k = 0; k < 8; k += 2)
                {
                    x0 = Math.Min(x0, quads[i + k]); x1 = Math.Max(x1, quads[i + k]);
                    z0 = Math.Min(z0, quads[i + k + 1]); z1 = Math.Max(z1, quads[i + k + 1]);
                }
            foreach (var (x, z) in new[] { (x0 - 60f, z0 - 60f), (x1 + 60f, z1 + 60f) })
                quads.AddRange(new[] { x, z, x, z, x, z, x, z, -10000f, -10000f });
        }

        // Each entry is four x,z corners plus the lowest and highest y, as the app expects.
        void AddFootprint(Collider c)
        {
            var b = c.bounds;
            Vector3 ce = b.center, ex = b.extents;
            float w = ex.x * 2, d = ex.z * 2;
            if ((w < 1.5f && d < 1.5f) || w > 600 || d > 600) return; // tiny props and sky-sized boxes

            var q = new float[10];
            bool oriented = false;
            var t = c.transform;
            if (t.up.y > 0.95f) // real rotated outline, only when roughly upright
            {
                Vector3 lc = default, ls = default;
                var box = c.TryCast<BoxCollider>();
                if (box != null) { lc = box.center; ls = box.size; oriented = true; }
                else
                {
                    var mesh = c.TryCast<MeshCollider>()?.sharedMesh;
                    if (mesh != null) { lc = mesh.bounds.center; ls = mesh.bounds.extents * 2f; oriented = true; }
                }
                if (oriented)
                {
                    int k = 0;
                    foreach (var (sx, sz) in new[] { (-1, -1), (1, -1), (1, 1), (-1, 1) })
                    {
                        var wp = t.TransformPoint(new Vector3(lc.x + sx * ls.x / 2, lc.y, lc.z + sz * ls.z / 2));
                        q[k++] = wp.x; q[k++] = wp.z;
                    }
                }
            }
            if (!oriented)
            {
                q = new[] { ce.x - ex.x, ce.z - ex.z, ce.x + ex.x, ce.z - ex.z, ce.x + ex.x, ce.z + ex.z, ce.x - ex.x, ce.z + ex.z, 0, 0 };
            }
            q[8] = ce.y - ex.y; q[9] = ce.y + ex.y;
            if (seen.Add(string.Join(",", Array.ConvertAll(q, F)))) quads.AddRange(q);
        }

        // ---------------------------------------------------------------- settings from the app

        void ApplyTouch()
        {
            var touch = TouchManager.Instance;
            if (touch != null) touch.SetControllerMode(hideTouch);
        }

        void ApplyHud()
        {
            var wanted = new HashSet<string>(hide);
            if (wanted.Count == 0 && hidden.Count == 0) return;
            var hud = HudController.Instance;
            var nm = NewMovement.Instance;
            if (hud == null || nm == null) return;
            var keys = new HashSet<string>(wanted);
            keys.UnionWith(hidden);
            foreach (var key in keys)
            {
                bool off = wanted.Contains(key);
                foreach (var go in HudObjects(key, nm, hud))
                    if (go != null && go.activeSelf == off) go.SetActive(!off);
                if (off) hidden.Add(key); else hidden.Remove(key);
            }
        }

        static IEnumerable<GameObject> HudObjects(string key, NewMovement nm, HudController hud)
        {
            switch (key)
            {
                case "speed": if (hud.speedometer != null) yield return hud.speedometer.gameObject; break;
                case "weapon": yield return hud.weaponIcon; yield return hud.gunCanvas; break;
                case "arm": yield return hud.armIcon; break;
                case "style": yield return hud.styleMeter; yield return hud.styleInfo; break;
                case "vitals": yield return nm.screenHud; break;
            }
        }
    }
}
