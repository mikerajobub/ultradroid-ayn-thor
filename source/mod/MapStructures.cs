// The things standing in rooms that the minimap shades (map-editor/structs.py finds them). Each is looked for
// where its top should be while the player is near: once it has broken, moved or switched off it is taken off
// the map, and it goes back on if it returns.
using System;
using System.Collections.Generic;
using System.Globalization;
using System.Text;
using MelonLoader;
using UnityEngine;

namespace ThorCompanion
{
    static class MapStructures
    {
        const float Near = 35f, NearHeight = 20f;   // only what is near is loaded well enough to judge

        sealed class Piece
        {
            public int Layer;
            public Vector3[] Points = Array.Empty<Vector3>();
            public string Rects = "";
            public bool Gone;
        }

        static readonly List<Piece> pieces = new();
        static float next;
        static bool failed;

        public static void Load(string text)
        {
            pieces.Clear();
            foreach (var line in text.Split('\n'))
            {
                var v = line.Trim().Split(' ');
                if (v.Length < 2 || !int.TryParse(v[0], out int layer) || !int.TryParse(v[1], out int count)) continue;
                int first = 2 + 3 * count;
                if (v.Length < first + 4) continue;
                float N(int i) => float.Parse(v[i], CultureInfo.InvariantCulture);
                var points = new Vector3[count];
                for (int i = 0; i < count; i++) points[i] = new Vector3(N(2 + 3 * i), N(3 + 3 * i), N(4 + 3 * i));
                pieces.Add(new Piece { Layer = layer, Points = points, Rects = string.Join(" ", v, first, v.Length - first) });
            }
            Send();
        }

        public static void Update(Vector3 player)
        {
            if (failed || Time.unscaledTime < next) return;
            next = Time.unscaledTime + 0.4f;
            bool changed = false;
            try
            {
                foreach (var piece in pieces)
                {
                    var at = piece.Points[0];
                    if (MathF.Abs(at.x - player.x) > Near || MathF.Abs(at.z - player.z) > Near
                        || MathF.Abs(at.y - player.y) > NearHeight) continue;
                    int there = 0, missing = 0;
                    foreach (var point in piece.Points) // look down onto where its top was
                    {
                        // nothing at all below means that part of the level is not loaded: no judgement
                        if (!Physics.Raycast(point + Vector3.up * 0.5f, Vector3.down, out RaycastHit hit, 40f, ~0,
                                             QueryTriggerInteraction.Ignore)) continue;
                        if (hit.distance <= 1.2f) there++; else missing++;
                    }
                    if (there + missing == 0) continue;
                    bool gone = missing > there;
                    if (gone == piece.Gone) continue;
                    piece.Gone = gone;
                    changed = true;
                }
                if (changed) Send();
            }
            catch (Exception e)
            {
                failed = true;
                MelonLogger.Warning("Structures on the map will not follow the game: " + e.Message);
            }
        }

        static void Send()
        {
            var sb = new StringBuilder();
            foreach (var piece in pieces)
                if (!piece.Gone) sb.Append(piece.Layer).Append(' ').Append(piece.Rects).Append('\n');
            Settings.MapStructs(sb.ToString());
        }
    }
}