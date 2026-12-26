// The bottom screen's orange edge haze and drifting embers, on the main menu.
using System;
using MelonLoader;
using UnityEngine;
using UnityEngine.SceneManagement;
using UnityEngine.UI;

namespace ThorCompanion
{
    static class MenuHaze
    {
        const int Count = 44;

        static GameObject root;
        static Texture2D haze;
        static readonly RectTransform[] embers = new RectTransform[Count];
        static readonly float[] speed = new float[Count], phase = new float[Count];
        static readonly System.Random random = new System.Random();
        static bool failed;

        static float Next(float low, float high) => low + (float)random.NextDouble() * (high - low);

        public static void Update(MelonLogger.Instance log)
        {
            if (failed) return;
            try
            {
                if (!(SceneManager.GetActiveScene().name ?? "").Contains("Menu")) return; // the overlay goes with its scene
                if (root == null) Build();
                float dt = Time.unscaledDeltaTime;
                for (int i = 0; i < Count; i++)
                {
                    phase[i] += dt * 2f;
                    var p = embers[i].anchoredPosition;
                    p.y += speed[i] * dt;
                    p.x += MathF.Sin(phase[i]) * 18f * dt;
                    if (p.y > Screen.height + 8f) p = new Vector2(Next(0f, Screen.width), -8f);
                    embers[i].anchoredPosition = p;
                }
            }
            catch (Exception e) { failed = true; log.Warning("Menu haze: " + e); }
        }

        static void Build()
        {
            root = new GameObject("ThorHaze");
            var canvas = root.AddComponent<Canvas>();
            canvas.renderMode = RenderMode.ScreenSpaceOverlay;
            canvas.sortingOrder = 30000; // above the menu; nothing here takes input

            if (haze == null)
            {
                const int w = 96, h = 54;
                haze = new Texture2D(w, h, TextureFormat.RGBA32, false);
                haze.wrapMode = TextureWrapMode.Clamp;
                haze.hideFlags = HideFlags.HideAndDontSave;
                for (int y = 0; y < h; y++)
                    for (int x = 0; x < w; x++)
                    {
                        float dx = (x + 0.5f) / w - 0.5f, dy = (y + 0.5f) / h - 0.5f;
                        float edge = Mathf.Clamp01((MathF.Sqrt(dx * dx + dy * dy) - 0.3f) / 0.4f);
                        haze.SetPixel(x, y, new Color(1f, 0.33f, 0.04f, edge * edge * 0.55f));
                    }
                haze.Apply();
            }

            var glow = Child("Haze").AddComponent<RawImage>();
            glow.texture = haze;
            glow.raycastTarget = false;
            var full = glow.rectTransform;
            full.anchorMin = Vector2.zero;
            full.anchorMax = Vector2.one;
            full.offsetMin = full.offsetMax = Vector2.zero;

            var colours = new[] { new Color(1f, 0.54f, 0f, 0.9f), new Color(1f, 0.82f, 0.29f, 0.9f), new Color(0.88f, 0.13f, 0.06f, 0.9f) };
            for (int i = 0; i < Count; i++)
            {
                var spark = Child("Ember").AddComponent<Image>();
                spark.color = colours[i % colours.Length];
                spark.raycastTarget = false;
                var rect = spark.rectTransform;
                rect.anchorMin = rect.anchorMax = Vector2.zero;
                float size = Next(4f, 8f);
                rect.sizeDelta = new Vector2(size, size);
                rect.anchoredPosition = new Vector2(Next(0f, Screen.width), Next(0f, Screen.height));
                embers[i] = rect;
                speed[i] = Next(40f, 160f);
                phase[i] = Next(0f, 6.28f);
            }
        }

        static GameObject Child(string name)
        {
            var child = new GameObject(name);
            child.AddComponent<RectTransform>();
            child.transform.SetParent(root.transform, false);
            return child;
        }
    }
}