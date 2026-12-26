// Gives the menus the bottom screen's colours: white outlines become the pentagram's blood red, the screen
// frame and divider lines its ring orange, and the focused control stays bright orange. Level tiles have no
// colour transition of their own, so their highlight is drawn here.
using System;
using System.Collections.Generic;
using MelonLoader;
using UnityEngine;
using UnityEngine.EventSystems;
using UnityEngine.SceneManagement;
using UnityEngine.UI;

namespace ThorCompanion
{
    static class MenuTheme
    {
        static readonly Color Red = new Color(224f / 255f, 32f / 255f, 16f / 255f, 1f);
        static readonly Color Ring = new Color(1f, 106f / 255f, 26f / 255f, 1f);

        static float next;
        static GameObject focused;
        static readonly List<(Image image, Color color)> lit = new List<(Image, Color)>();
        static bool reported;

        public static void Update(MelonLogger.Instance log)
        {
            try
            {
                // Menus only (main menu or paused), so the in-game HUD keeps its own colours.
                var scene = SceneManager.GetActiveScene().name ?? "";
                if (!scene.Contains("Menu") && Time.timeScale > 0.01f) return;
                if (Time.unscaledTime >= next) { next = Time.unscaledTime + 0.2f; Paint(); }
                Highlight();
            }
            catch (Exception e)
            {
                if (!reported) log.Warning("Menu colours: " + e);
                reported = true;
            }
        }

        static bool White(Color c) => c.r > 0.9f && c.g > 0.9f && c.b > 0.9f && c.a > 0.05f;

        static Color With(Color colour, float alpha) => new Color(colour.r, colour.g, colour.b, alpha);

        static void Paint()
        {
            foreach (var image in UnityEngine.Object.FindObjectsOfType<Image>())
            {
                if (image == null || !White(image.color)) continue;
                var sprite = image.sprite != null ? image.sprite.name : null;
                bool outline = sprite != null && sprite.StartsWith("Round_Border");
                bool line = sprite == null && image.rectTransform.rect.height <= 8f;
                if (!outline && !line) continue;

                var colour = line || image.name == "Border" ? Ring : Red;
                var button = image.GetComponent<Selectable>();
                if (button != null && button.transition == Selectable.Transition.ColorTint && button.targetGraphic == image)
                {
                    var block = button.colors; // tint the resting state, so the orange highlight still shows true
                    if (!White(block.normalColor)) continue;
                    block.m_NormalColor = With(colour, block.normalColor.a);
                    button.colors = block;
                }
                else image.color = With(colour, image.color.a);
            }
        }

        static void Highlight()
        {
            var events = EventSystem.current;
            var selected = events != null ? events.currentSelectedGameObject : null;
            if (selected == focused) return;
            focused = selected;

            foreach (var (image, color) in lit)
                if (image != null) image.color = color;
            lit.Clear();

            if (selected == null) return;
            var control = selected.GetComponent<Selectable>();
            if (control == null || control.transition != Selectable.Transition.None) return;
            foreach (var image in selected.GetComponentsInChildren<Image>())
            {
                var sprite = image.sprite != null ? image.sprite.name : null;
                bool frame = sprite != null && sprite.StartsWith("Round_Border")
                             || sprite == null && image.rectTransform.rect.height <= 8f;
                bool backing = image.gameObject == selected;
                if (!frame && !backing) continue;
                lit.Add((image, frame ? image.color : image.color));
                image.color = frame ? ThorCompanionMod.Orange : With(ThorCompanionMod.Orange, 0.45f);
            }
        }
    }
}