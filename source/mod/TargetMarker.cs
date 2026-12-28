// The marker on the enemy the aim assist is following. It closes in on the target; the player picks its shape,
// colour and size on the bottom screen.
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
        static RawImage image;
        static int style, colour;         // what the current picture shows
        static float shownAt = -1f;
        static bool failed;

        public static void Update(MelonLogger.Instance log)
        {
            if (failed) return;
            try
            {
                var cc = CameraController.Instance;
                bool usable = Settings.MarkerOn && cc != null && cc.cam != null && cc.activated && Time.timeScale > 0.01f;
                bool show = usable && PunchAssist.HasTarget;
                var point = PunchAssist.TargetPoint;
                float distance = PunchAssist.TargetDistance;
                // Further out than the camera helps, shots are still bent by the game's own lock: mark that too, as far
                // as the game lets it reach.
                var game = CameraFrustumTargeter.Instance;
                if (!show && usable && Settings.Aim > 0f && game != null && game.IsAutoAimed && game.CurrentTarget != null)
                {
                    point = game.CurrentTargetAimPosition;
                    distance = Vector3.Distance(cc.cam.transform.position, point);
                    show = distance <= game.maximumRange;
                }
                var at = show ? cc.cam.WorldToViewportPoint(point) : default;
                if (show && at.z <= 0f) show = false;
                if (!show)
                {
                    if (marker != null) marker.gameObject.SetActive(false);
                    shownAt = -1f;
                    return;
                }
                if (marker == null) Build(); // also after the game has thrown the old one away
                if (style != Settings.MarkerStyle || colour != Settings.MarkerColor) Repaint();
                marker.gameObject.SetActive(true);
                if (shownAt < 0f) shownAt = Time.unscaledTime;
                float closed = Mathf.Clamp01((Time.unscaledTime - shownAt) / Closing);
                float near = Mathf.Clamp(1.6f / Mathf.Max(distance, 1f), 0.08f, 0.17f);
                float size = Screen.height * near * (1f + 1.5f * (1f - closed)) * (1f + 0.05f * MathF.Sin(Time.unscaledTime * 7f)) * Settings.MarkerSize;
                var spot = new Vector2(at.x, at.y);
                marker.anchorMin = spot;
                marker.anchorMax = spot;
                marker.anchoredPosition = Vector2.zero;
                marker.sizeDelta = new Vector2(size, size);
                // brackets and the diamond stay upright
                float turn = style == 0 ? 90f : style == 2 ? 45f : 0f;
                marker.localEulerAngles = new Vector3(0f, 0f, -Time.unscaledTime * turn);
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
            image = child.AddComponent<RawImage>();
            image.raycastTarget = false;
            marker = image.rectTransform;
            Repaint();
        }

        static void Repaint()
        {
            style = Settings.MarkerStyle;
            colour = Settings.MarkerColor;
            var old = image.texture;
            image.texture = Draw();
            if (old != null) UnityEngine.Object.Destroy(old);
        }

        // The same shapes the bottom screen previews (panel/ThorPanel.java): keep the two in step.
        static bool Filled(float x, float y)
        {
            float ax = MathF.Abs(x), ay = MathF.Abs(y);
            if (style == 1)
                return ax <= 0.86f && ay <= 0.86f && ((ax >= 0.64f && ay >= 0.34f) || (ay >= 0.64f && ax >= 0.34f));
            if (style == 2)
            {
                float d = MathF.Sqrt(x * x + y * y);
                return (d >= 0.58f && d <= 0.74f && MathF.Min(ax, ay) > 0.18f)
                    || (MathF.Min(ax, ay) < 0.07f && MathF.Max(ax, ay) >= 0.52f && MathF.Max(ax, ay) <= 0.92f);
            }
            if (style == 3) return ax + ay >= 0.70f && ax + ay <= 0.90f;
            for (int k = 0; k < 3; k++)
            {
                float angle = (90f + 120f * k) * MathF.PI / 180f;
                float along = x * MathF.Cos(angle) + y * MathF.Sin(angle);       // out from the centre
                float across = MathF.Abs(y * MathF.Cos(angle) - x * MathF.Sin(angle));
                if (along > 0.5f && along < 0.94f && across < (along - 0.45f) * 0.6f - 0.03f) return true;
            }
            return false;
        }

        static Texture2D Draw()
        {
            var texture = new Texture2D(Pixels, Pixels, TextureFormat.RGBA32, false);
            texture.filterMode = FilterMode.Point;
            texture.hideFlags = HideFlags.HideAndDontSave;
            var inside = new bool[Pixels, Pixels];
            for (int y = 0; y < Pixels; y++)
                for (int x = 0; x < Pixels; x++)
                    inside[x, y] = Filled((x + 0.5f) / Pixels * 2f - 1f, (y + 0.5f) / Pixels * 2f - 1f);
            Color fill = new Color32((byte)(colour >> 16), (byte)(colour >> 8), (byte)colour, 255);
            for (int y = 0; y < Pixels; y++)
                for (int x = 0; x < Pixels; x++)
                {
                    bool edge = false; // a black rim, so it reads against any background
                    for (int dy = -2; dy <= 2; dy++)
                        for (int dx = -2; dx <= 2; dx++)
                        {
                            int a = x + dx, b = y + dy;
                            if (Math.Abs(dx) + Math.Abs(dy) <= 2 && a >= 0 && b >= 0 && a < Pixels && b < Pixels && inside[a, b]) edge = true;
                        }
                    var pixel = inside[x, y] ? fill : edge ? new Color(0f, 0f, 0f, 1f) : new Color(0f, 0f, 0f, 0f);
                    texture.SetPixel(x, y, pixel);
                }
            texture.Apply();
            return texture;
        }
    }
}