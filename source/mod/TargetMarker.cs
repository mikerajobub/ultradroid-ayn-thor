// The marker on the enemy the aim assist is following: three points that close in on it and slowly turn.
// Drawn on its own overlay, so it stays sharp over the game's shrunken picture.
using System;
using Il2Cpp;
using MelonLoader;
using UnityEngine;
using UnityEngine.UI;

namespace ThorCompanion
{
    static class TargetMarker
    {
        const int Pixels = 48;            // drawn small and scaled up unsmoothed, to match the game
        const float Closing = 0.18f;      // seconds to close in on a new target

        static GameObject root;
        static RectTransform marker;
        static float shownAt = -1f;
        static bool failed;

        public static void Update(MelonLogger.Instance log)
        {
            if (failed) return;
            try
            {
                var cc = CameraController.Instance;
                bool show = PunchAssist.HasTarget && cc != null && cc.cam != null && cc.activated && Time.timeScale > 0.01f;
                var at = show ? cc.cam.WorldToViewportPoint(PunchAssist.TargetPoint) : default;
                if (show && at.z <= 0f) show = false;
                if (!show)
                {
                    if (marker != null) marker.gameObject.SetActive(false);
                    shownAt = -1f;
                    return;
                }
                if (marker == null) Build(); // also after the game has thrown the old one away
                marker.gameObject.SetActive(true);
                if (shownAt < 0f) shownAt = Time.unscaledTime;
                float closed = Mathf.Clamp01((Time.unscaledTime - shownAt) / Closing);
                float near = Mathf.Clamp(1.6f / Mathf.Max(PunchAssist.TargetDistance, 1f), 0.08f, 0.17f);
                float size = Screen.height * near * (1f + 1.5f * (1f - closed)) * (1f + 0.05f * MathF.Sin(Time.unscaledTime * 7f));
                var spot = new Vector2(at.x, at.y);
                marker.anchorMin = spot;
                marker.anchorMax = spot;
                marker.anchoredPosition = Vector2.zero;
                marker.sizeDelta = new Vector2(size, size);
                marker.localEulerAngles = new Vector3(0f, 0f, -Time.unscaledTime * 90f);
            }
            catch (Exception e) { failed = true; log.Warning("No target marker: " + e); }
        }

        static void Build()
        {
            root = new GameObject("ThorTargetMarker");
            UnityEngine.Object.DontDestroyOnLoad(root);
            var canvas = root.AddComponent<Canvas>();
            canvas.renderMode = RenderMode.ScreenSpaceOverlay;
            canvas.sortingOrder = 100;

            var child = new GameObject("points");
            child.transform.SetParent(root.transform, false);
            var image = child.AddComponent<RawImage>();
            image.raycastTarget = false;
            image.texture = Draw();
            marker = image.rectTransform;
        }

        static Texture2D Draw()
        {
            var texture = new Texture2D(Pixels, Pixels, TextureFormat.RGBA32, false);
            texture.filterMode = FilterMode.Point;
            texture.hideFlags = HideFlags.HideAndDontSave;
            for (int y = 0; y < Pixels; y++)
                for (int x = 0; x < Pixels; x++)
                {
                    float px = (x + 0.5f) / Pixels * 2f - 1f, py = (y + 0.5f) / Pixels * 2f - 1f;
                    var colour = new Color(0f, 0f, 0f, 0f);
                    for (int k = 0; k < 3; k++)
                    {
                        float angle = (90f + 120f * k) * MathF.PI / 180f;
                        float along = px * MathF.Cos(angle) + py * MathF.Sin(angle);       // out from the centre
                        float across = MathF.Abs(py * MathF.Cos(angle) - px * MathF.Sin(angle));
                        // A triangle pointing inward: tip at 0.45, base at 0.97.
                        float half = (along - 0.45f) * 0.6f;
                        if (along < 0.42f || along > 1f || across > half + 0.05f) continue;
                        bool inside = along > 0.5f && along < 0.94f && across < half - 0.03f;
                        colour = inside ? ThorCompanionMod.Orange : new Color(0f, 0f, 0f, 1f);
                        if (inside) break;
                    }
                    texture.SetPixel(x, y, colour);
                }
            texture.Apply();
            return texture;
        }
    }
}