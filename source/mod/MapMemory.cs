// What the player has found out about the level: where they have been (the minimap shows only that), which secret
// places they have found, and what deserves an icon. The bottom screen's side of it is panel/Explorer.java.
using System;
using System.Collections.Generic;
using System.IO;
using System.Text;
using System.Text.Json;
using Il2Cpp;
using UnityEngine;

namespace ThorCompanion
{
    static class MapMemory
    {
        // 85% of the menu pentagram's size at the normal map zoom, in world units.
        public const float Radius = 0.85f * 0.42f * 80f / 0.75f;

        public const int Icon = 100; // marker types from here up are map icons (Explorer.java's kinds)
        const int Start = 0, Exit = 1, Star = 2, Terminal = 3, Checkpoint = 4, Weapon = 5, Item = 6;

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
        static readonly List<(int kind, float x, float z)> things = new List<(int, float, float)>();
        static Vector2? start;
        // Doors and the floor each one bars, taken when first seen (while still shut).
        static readonly List<(Door door, (float x0, float z0, float x1, float z1) rect)> doors = new();
        static float nextDoors;
        static string shut = "";
        static bool look; // a door has moved: see again from here
        static float nextScan;
        static string sent = "";

        public static void NewLevel()
        {
            explored.Clear(); secrets.Clear(); exits.Clear(); things.Clear();
            start = null; nextScan = 0f; sent = "";
            doors.Clear(); nextDoors = 0f; shut = ""; look = false;
            Settings.MapForget();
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
            start ??= new Vector2(p.x, p.z);

            if (Time.unscaledTime >= nextScan) { nextScan = Time.unscaledTime + 2f; Scan(); }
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
            var which = new StringBuilder();
            for (int i = 0; i < doors.Count; i++)
            {
                var (door, rect) = doors[i];
                if (door == null || door.open) continue;
                closed.Add(rect);
                which.Append(i).Append(' ');
            }
            if (which.ToString() == shut) return;
            shut = which.ToString();
            look = true;
            Settings.MapDoors(closed);
        }

        // The floor a shut door bars: round its solid parts, at least 3 units thick and 2 units wider each side.
        static bool Bars(Door door, out (float x0, float z0, float x1, float z1) rect)
        {
            float x0 = float.MaxValue, x1 = float.MinValue, z0 = float.MaxValue, z1 = float.MinValue;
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
                    x0 = Math.Min(x0, corner.x); x1 = Math.Max(x1, corner.x);
                    z0 = Math.Min(z0, corner.z); z1 = Math.Max(z1, corner.z);
                }
            }
            rect = default;
            float w = x1 - x0, d = z1 - z0;
            if (w < 0f || Math.Min(w, d) > 7f) return false; // no solid part, or a hatch lying flat
            float growX = w <= d ? Math.Max(0f, 3f - w) / 2f : 2f, growZ = w <= d ? 2f : Math.Max(0f, 3f - d) / 2f;
            rect = (x0 - growX, z0 - growZ, x1 + growX, z1 + growZ);
            return true;
        }

        static void Scan()
        {
            foreach (var door in UnityEngine.Object.FindObjectsOfType<Door>(true))
            {
                if (door == null || doors.Exists(k => k.door == door)) continue;
                if (Bars(door, out var rect)) doors.Add((door, rect));
            }
            things.Clear();
            void Add<T>(int kind) where T : Component
            {
                foreach (var c in UnityEngine.Object.FindObjectsOfType<T>(true))
                {
                    if (c == null) continue;
                    var at = c.transform.position;
                    things.Add((kind, at.x, at.z));
                }
            }
            Add<ShopZone>(Terminal);
            Add<CheckPoint>(Checkpoint);
            Add<WeaponPickUp>(Weapon);
            Add<ItemIdentifier>(Item);
            foreach (var orb in UnityEngine.Object.FindObjectsOfType<Bonus>(true))
            {
                if (orb == null) continue;
                foreach (var s in secrets)
                    if (Vector3.Distance(orb.transform.position, s.At) < 4f) s.Orb = orb;
            }
        }

        // Adds the icons that may show now to the minimap's markers, and keeps the overview's list up to date.
        public static void Icons(List<(float x, float z, int type)> marks)
        {
            var list = new List<(float x, float z, int kind)>();
            if (start is { } s0) list.Add((s0.x, s0.y, Start));
            foreach (var e in exits) list.Add((e.x, e.y, Exit));
            foreach (var (kind, x, z) in things)
                if (Settings.MapSeen(x, z) && !Hidden(x, z)) list.Add((x, z, kind));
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
