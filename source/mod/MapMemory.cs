// What the player has found out about the level: where they have been (the minimap shows only that), which secret
// places they have found, and what deserves an icon. The bottom screen's side of it is panel/Explorer.java.
using System;
using System.Collections.Generic;
using System.IO;
using System.Text;
using System.Text.Json;
using Il2Cpp;
using MelonLoader;
using UnityEngine;

namespace ThorCompanion
{
    static class MapMemory
    {
        // 85% of the menu pentagram's size at the normal map zoom, in world units.
        public const float Radius = 0.85f * 0.42f * 80f / 0.75f;

        public const int Icon = 100; // marker types from here up are map icons (Explorer.java's kinds)
        const int Start = 0, Exit = 1, Star = 2, Terminal = 3, Checkpoint = 4, Weapon = 5, Item = 6, Pad = 7, Lift = 8, Platform = 9;

        sealed class Secret
        {
            public Vector3 At;
            public string Rects = "";  // the floor of its hiding place, "" if it hides nothing
            public float[] Area = Array.Empty<float>();
            public bool Found, Taken;
            public Bonus Orb;
        }

        static readonly List<Vector2> explored = new List<Vector2>();
        static readonly List<Secret> secrets = new List<Secret>();
        static readonly List<Vector2> exits = new List<Vector2>();
        static readonly List<Vector2> entered = new List<Vector2>(); // exits whose room the player has been in: only these show
        static readonly List<(Vector3 min, Vector3 max)> exitRooms = new();
        static readonly List<(int kind, float x, float z, Component what)> things = new();
        static readonly HashSet<int> collected = new(); // weapons picked up: their objects only switch off
        static Vector2? start;
        // Doors and the floor each one bars, taken when first seen (while still shut).
        static readonly List<(Door door, List<(float x0, float z0, float x1, float z1)> bars,
            List<(float x0, float z0, float x1, float z1)> sills)> doors = new();
        static float nextDoors;
        static string shut = "";
        static readonly HashSet<int> opened = new(); // doorways that have been open once: no longer coloured
        static bool look; // a door has moved: see again from here
        static float nextScan;
        static int step = -1;                                          // the next kind to look up; -1: all of them
        static readonly HashSet<int> looked = new();                   // doors already measured or passed over
        static string sent = "";
        static (int found, int total) tally;

        public static void NewLevel()
        {
            explored.Clear(); secrets.Clear(); exits.Clear(); things.Clear(); entered.Clear(); exitRooms.Clear();
            start = null; nextScan = 0f; sent = ""; collected.Clear();
            doors.Clear(); nextDoors = 0f; shut = ""; look = false; opened.Clear();
            tally = default; step = -1; looked.Clear(); things.Clear();
            Settings.MapForget();
            MapStructures.Load("");
        }

        // Start, exit and secret places of a campaign level, written beside its floor layout.
        public static void Load(string path)
        {
            if (!File.Exists(path)) return;
            using var doc = JsonDocument.Parse(File.ReadAllText(path));
            var root = doc.RootElement;
            static float[] Numbers(JsonElement e)
            {
                var v = new float[e.GetArrayLength()];
                for (int i = 0; i < v.Length; i++) v[i] = e[i].GetSingle();
                return v;
            }
            if (root.GetProperty("start").ValueKind == JsonValueKind.Array)
            {
                var s = Numbers(root.GetProperty("start"));
                start = new Vector2(s[0], s[2]);
            }
            foreach (var e in root.GetProperty("exits").EnumerateArray())
            {
                var v = Numbers(e);
                exits.Add(new Vector2(v[0], v[2]));
            }
            foreach (var e in root.GetProperty("secrets").EnumerateArray())
            {
                var p = Numbers(e.GetProperty("p"));
                var r = e.GetProperty("r");
                secrets.Add(new Secret
                {
                    At = new Vector3(p[0], p[1], p[2]),
                    Area = Numbers(r),
                    Rects = r.GetRawText().Trim('[', ']'),
                });
            }
        }

        // The layout to show: the level's floor, plus the hiding places found so far.
        public static string WithFound(string rects)
        {
            var sb = new StringBuilder(rects.TrimEnd(']'));
            foreach (var s in secrets)
                if (s.Found && s.Rects.Length > 0) sb.Append(',').Append(s.Rects);
            return sb.Append(']').ToString();
        }

        // Returns true when a secret place has just been found, so the layout has to be sent again.
        public static bool Update(NewMovement nm, bool inControl)
        {
            var p = nm.transform.position;
            float yaw = nm.cc != null ? nm.cc.rotationY : 0f;
            Settings.MapPlayer(p.x, p.z, yaw);
            if (!inControl) return false;
            MapStructures.Update(p);
            // the game's own count, the one on its scoreboard: secrets taken in earlier runs included
            var stats = StatsManager.Instance;
            if (stats != null && stats.secretObjects != null)
            {
                var now = (stats.secrets, stats.secretObjects.Length);
                if (now != tally) { tally = now; Settings.MapSecrets(now.Item1, now.Item2); }
            }
            start ??= new Vector2(p.x, p.z);

            if (Time.unscaledTime >= nextScan) { nextScan = Time.unscaledTime + 1f; Scan(); }
            if (Time.unscaledTime >= nextDoors) { nextDoors = Time.unscaledTime + 0.2f; Doors(); }

            bool near = false;
            for (int i = explored.Count - 1; i >= 0 && !near; i--)
                near = (explored[i].x - p.x) * (explored[i].x - p.x) + (explored[i].y - p.z) * (explored[i].y - p.z) < 16f;
            if (!near || look)
            {
                look = false;
                explored.Add(new Vector2(p.x, p.z));
                Settings.MapExplore(p.x, p.z, Radius);
                EnemyMarkers.Dirty(p.x, p.z, Radius);
            }

            foreach (var e in exits)
                if (!entered.Contains(e) && InExitRoom(p, e)) entered.Add(e);

            bool changed = false;
            foreach (var s in secrets)
            {
                float distance = Vector3.Distance(p, s.At);
                // Taken: touched, or its orb went away while the player was close.
                if (!s.Taken && (distance < 6f || (s.Orb is not null && s.Orb == null && distance < 40f && !nm.dead)))
                    s.Taken = true;
                if (s.Found) continue;
                bool inside = s.Taken || distance < 12f;
                for (int i = 0; !inside && i + 3 < s.Area.Length; i += 4)
                    inside = p.x >= s.Area[i] && p.x <= s.Area[i + 2] && p.z >= s.Area[i + 1] && p.z <= s.Area[i + 3]
                             && MathF.Abs(p.y - s.At.y) < 8f;
                if (inside) { s.Found = true; changed |= s.Rects.Length > 0; }
            }
            return changed;
        }

        // Tells the screen which doors are shut, whenever that changes.
        static void Doors()
        {
            var closed = new List<(float x0, float z0, float x1, float z1)>();
            var sills = new List<(float x0, float z0, float x1, float z1)>();
            var which = new StringBuilder();
            var player = NewMovement.Instance;
            for (int i = 0; i < doors.Count; i++)
            {
                var (door, bars, bar) = doors[i];
                // one switched off outright is not there (one in a room not yet loaded still is)
                if (door == null || !door.gameObject.activeSelf) continue;
                // opened, or walked through
                if (door.open || player != null && bar.Exists(r => Inside(player.transform.position, r, door.transform.position.y)))
                    opened.Add(i);
                if (!opened.Contains(i)) sills.AddRange(bar);
                // the map is flat: a door far above or below bars nothing here
                if (door.open || player != null && MathF.Abs(player.transform.position.y - door.transform.position.y) > 20f) continue;
                closed.AddRange(bars);
                which.Append(i).Append(' ');
            }
            which.Append('/').Append(sills.Count);
            if (which.ToString() == shut) return;
            shut = which.ToString();
            look = true;
            Settings.MapDoors(closed, sills);
        }

        static bool Inside(Vector3 p, (float x0, float z0, float x1, float z1) r, float y) =>
            p.x >= r.x0 && p.x <= r.x1 && p.z >= r.z0 && p.z <= r.z1 && MathF.Abs(p.y - y) < 12f;

        // The game also gives its "door" script to things that are no doorway: windows, pillars, moving rooms,
        // portals. Doors that start open only shut behind the player, so they hide nothing.
        static bool Doorway(Door door)
        {
            if (door.startOpen) return false;
            string name = door.name;
            bool Has(string part) => name.Contains(part, StringComparison.OrdinalIgnoreCase);
            if (Has("->") || Has("portal") || Has("claw") || Has("doorlock")) return false;
            // the big and the jawed doors are doorways; a plain one has to be called one
            return (int)door.doorType != 0 || Has("door");
        }

        // The floor a shut door bars: round its solid parts, at least 3 units thick and 5 units wider each side,
        // measured along the door's own direction. A door at an angle becomes a chain of small squares.
        // The sills are the coloured part, which keeps to the doorway.
        static bool Bars(Door door, List<(float x0, float z0, float x1, float z1)> bars,
            List<(float x0, float z0, float x1, float z1)> sills)
        {
            var right = door.transform.right;
            var a = new Vector2(right.x, right.z);
            if (a.sqrMagnitude < 0.25f) { var ahead = door.transform.forward; a = new Vector2(ahead.x, ahead.z); }
            a.Normalize();
            var b = new Vector2(-a.y, a.x);
            float u0 = float.MaxValue, u1 = float.MinValue, v0 = float.MaxValue, v1 = float.MinValue;
            foreach (var c in door.GetComponentsInChildren<Collider>(true))
            {
                if (c == null || c.isTrigger) continue;
                Bounds local;
                var box = c.TryCast<BoxCollider>();
                var mesh = c.TryCast<MeshCollider>();
                if (box != null) local = new Bounds(box.center, box.size);
                else if (mesh != null && mesh.sharedMesh != null) local = mesh.sharedMesh.bounds;
                else continue;
                for (int k = 0; k < 8; k++) // the corners, placed by hand: an inactive collider reports no bounds
                {
                    var corner = c.transform.TransformPoint(local.center + Vector3.Scale(local.extents,
                        new Vector3((k & 1) == 0 ? -1 : 1, (k & 2) == 0 ? -1 : 1, (k & 4) == 0 ? -1 : 1)));
                    var flat = new Vector2(corner.x, corner.z);
                    float u = Vector2.Dot(flat, a), v = Vector2.Dot(flat, b);
                    u0 = Math.Min(u0, u); u1 = Math.Max(u1, u);
                    v0 = Math.Min(v0, v); v1 = Math.Max(v1, v);
                }
            }
            if (u1 < u0 || Math.Min(u1 - u0, v1 - v0) > 7f) return false; // no solid part, or a hatch lying flat
            bool alongU = u1 - u0 >= v1 - v0;
            var along = alongU ? a : b;
            var across = alongU ? b : a;
            float from = alongU ? u0 : v0, to = alongU ? u1 : v1;
            float middle = alongU ? (v0 + v1) / 2f : (u0 + u1) / 2f;
            float thick = Math.Max(3f, alongU ? v1 - v0 : u1 - u0);
            Span(bars, from - 5f, to + 5f);
            Span(sills, from + 1f, to - 1f);
            return true;

            void Span(List<(float x0, float z0, float x1, float z1)> into, float start, float end)
            {
                if (end <= start) return;
                var p = along * start + across * middle;
                var q = along * end + across * middle;
                float half = thick / 2f;
                if (MathF.Abs(along.x * along.y) < 0.05f) // square to the map: one rectangle
                {
                    float hx = MathF.Abs(across.x) * half, hz = MathF.Abs(across.y) * half;
                    into.Add((Math.Min(p.x, q.x) - hx, Math.Min(p.y, q.y) - hz,
                        Math.Max(p.x, q.x) + hx, Math.Max(p.y, q.y) + hz));
                    return;
                }
                int steps = (int)MathF.Ceiling((end - start) / half);
                for (int i = 0; i <= steps; i++)
                {
                    var at = Vector2.Lerp(p, q, i / (float)steps);
                    into.Add((at.x - half, at.y - half, at.x + half, at.y + half));
                }
            }
        }

        // Inside the walls of the level's final room; where there is none to measure, right by the exit.
        static bool InExitRoom(Vector3 p, Vector2 exit)
        {
            float far = Vector2.Distance(new Vector2(p.x, p.z), exit);
            foreach (var (min, max) in exitRooms)
            {
                if (exit.x < min.x - 4f || exit.x > max.x + 4f || exit.y < min.z - 4f || exit.y > max.z + 4f) continue;
                return far < 60f && p.x > min.x + 1f && p.x < max.x - 1f && p.z > min.z + 1f && p.z < max.z - 1f
                       && p.y > min.y - 2f && p.y < max.y + 2f;
            }
            return far < 12f;
        }

        // The box round each final room's solid parts.
        static void MeasureExitRooms()
        {
            exitRooms.Clear();
            foreach (var room in UnityEngine.Object.FindObjectsOfType<FinalRoom>(true))
            {
                if (room == null) continue;
                Vector3 min = Vector3.one * float.MaxValue, max = Vector3.one * float.MinValue;
                foreach (var c in room.GetComponentsInChildren<Collider>(true))
                {
                    if (c == null || c.isTrigger) continue;
                    Bounds local;
                    var box = c.TryCast<BoxCollider>();
                    var mesh = c.TryCast<MeshCollider>();
                    if (box != null) local = new Bounds(box.center, box.size);
                    else if (mesh != null && mesh.sharedMesh != null) local = mesh.sharedMesh.bounds;
                    else continue;
                    for (int k = 0; k < 8; k++)
                    {
                        var corner = c.transform.TransformPoint(local.center + Vector3.Scale(local.extents,
                            new Vector3((k & 1) == 0 ? -1 : 1, (k & 2) == 0 ? -1 : 1, (k & 4) == 0 ? -1 : 1)));
                        min = Vector3.Min(min, corner);
                        max = Vector3.Max(max, corner);
                    }
                }
                if (min.x <= max.x) exitRooms.Add((min, max));
            }
        }

        // Looking through every object of a level takes long enough to be felt, so the first look does everything
        // while the level comes in, and later ones take a single kind at a time, one every second.
        static void Scan()
        {
            if (step < 0)
            {
                for (step = 0; step < Steps; step++) ScanStep(step);
                step = 0;
                return;
            }
            var clock = System.Diagnostics.Stopwatch.StartNew();
            ScanStep(step);
            if (clock.ElapsedMilliseconds >= 4) MelonLogger.Msg($"Map scan {step} took {clock.ElapsedMilliseconds} ms");
            step = (step + 1) % Steps;
        }

        const int Steps = 10;

        static void ScanStep(int which)
        {
            void Add<T>(int kind) where T : Component
            {
                things.RemoveAll(t => t.kind == kind);
                foreach (var c in UnityEngine.Object.FindObjectsOfType<T>(true))
                {
                    if (c == null) continue;
                    var at = c.transform.position;
                    if (kind >= Pad && !c.gameObject.activeInHierarchy) continue;
                    // secret-level "testament" screens are shops to the game, but not PCs: they give no tip
                    if (kind == Terminal && c.TryCast<ShopZone>()?.tipOfTheDay == null) continue;
                    // skulls, torches and soap are worth finding; books, breakables and event props are not
                    if (kind == Item && (int)(c.TryCast<ItemIdentifier>()?.itemType ?? 0) is not (1 or 2 or 3 or 5 or 6)) continue;
                    // spare skulls wait switched off on altars until the level needs them
                    if (kind == Item && !c.gameObject.activeInHierarchy) continue;
                    // levels keep spare copies of altars and checkpoints in one place: one icon is enough
                    if (things.Exists(t => t.kind == kind && Mathf.Abs(t.x - at.x) < 4f && Mathf.Abs(t.z - at.z) < 4f)) continue;
                    things.Add((kind, at.x, at.z, c));
                }
            }
            switch (which)
            {
                case 0: MeasureExitRooms(); break;
                case 1:
                    foreach (var door in UnityEngine.Object.FindObjectsOfType<Door>(true))
                    {
                        if (door == null || !looked.Add(door.GetInstanceID()) || !Doorway(door)) continue;
                        var bars = new List<(float x0, float z0, float x1, float z1)>();
                        var sills = new List<(float x0, float z0, float x1, float z1)>();
                        if (Bars(door, bars, sills)) doors.Add((door, bars, sills));
                    }
                    break;
                case 2: Add<ShopZone>(Terminal); break;
                case 3: Add<CheckPoint>(Checkpoint); break;
                case 4: Add<WeaponPickUp>(Weapon); break;
                case 5: Add<ItemIdentifier>(Item); break;
                case 6: Add<JumpPad>(Pad); break;
                case 7: Add<Elevator>(Lift); break;
                case 8: Add<MovingPlatform>(Platform); break;
                case 9:
                    foreach (var orb in UnityEngine.Object.FindObjectsOfType<Bonus>(true))
                    {
                        if (orb == null) continue;
                        foreach (var secret in secrets)
                            if (Vector3.Distance(orb.transform.position, secret.At) < 4f) secret.Orb = orb;
                    }
                    break;
            }
        }

        // Adds the icons that may show now to the minimap's markers, and keeps the overview's list up to date.
        // Something the player is carrying, or has taken, has no place on the map.
        static bool Held(int kind, Component what)
        {
            if (what == null) return true;
            if (kind == Item) return what.TryCast<ItemIdentifier>()?.pickedUp == true;
            if (kind != Weapon) return false;
            int id = what.GetInstanceID();
            var player = NewMovement.Instance;
            if (!what.gameObject.activeInHierarchy && player != null
                && Vector3.Distance(player.transform.position, what.transform.position) < 8f) collected.Add(id);
            return collected.Contains(id);
        }

        public static void Icons(List<(float x, float z, int type)> marks, float floor)
        {
            var list = new List<(float x, float z, int kind)>();
            if (start is { } s0) list.Add((s0.x, s0.y, Start));
            foreach (var e in entered) list.Add((e.x, e.y, Exit));
            foreach (var (kind, x, z, what) in things)
            {
                if (Held(kind, what) || !Settings.MapSeen(x, z) || Hidden(x, z)) continue;
                // ways up and across show only on the floor level the player is on, and follow as they move
                if (kind >= Pad)
                {
                    var now = what.transform.position;
                    if (MathF.Abs(now.y - floor) <= 15f) list.Add((now.x, now.z, kind));
                }
                else list.Add((x, z, kind));
            }
            foreach (var s in secrets)
                if (s.Taken) list.Add((s.At.x, s.At.z, Star));

            var signature = new StringBuilder();
            foreach (var (x, z, kind) in list) signature.Append(kind).Append(' ').Append((int)x).Append(' ').Append((int)z).Append(';');
            if (signature.ToString() != sent)
            {
                sent = signature.ToString();
                Settings.MapIcons(list);
            }
            foreach (var (x, z, kind) in list) marks.Add((x, z, Icon + kind));
        }

        // Inside a secret place that has not been found.
        static bool Hidden(float x, float z)
        {
            foreach (var s in secrets)
            {
                if (s.Found) continue;
                for (int i = 0; i + 3 < s.Area.Length; i += 4)
                    if (x >= s.Area[i] && x <= s.Area[i + 2] && z >= s.Area[i + 1] && z <= s.Area[i + 3]) return true;
            }
            return false;
        }
    }
}
