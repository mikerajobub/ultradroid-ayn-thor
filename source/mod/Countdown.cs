// Leaving the pause menu counts 3, 2, 1 before the level starts moving again. Also: the weapon wheel slows time to
// half of what the game itself slows it to.
using System;
using HarmonyLib;
using Il2Cpp;
using MelonLoader;
using UnityEngine;
using UnityEngine.UI;

namespace ThorCompanion
{
    static class Countdown
    {
        const float Step = 0.4f;        // seconds per number
        const string Key = "thor-countdown";

        static float ends;              // 0: not counting
        static GameObject root;
        static RawImage image;
        static readonly Texture2D[] digits = new Texture2D[3];
        static bool failed, locked;

        static float slowed = -1f;      // the time scale the wheel was last left at
        static float told = -1f;

        public static void Start()
        {
            if (failed) return;
            var options = OptionsManager.Instance;
            var player = NewMovement.Instance;
            if (options == null || options.mainMenu || options.paused || player == null || player.dead) return;
            if ((SceneHelper.CurrentScene ?? "").Contains("Menu")) return;
            try
            {
                if (root == null) Build();
                root.SetActive(true);
                ends = Time.unscaledTime + 3f * Step;
                Time.timeScale = 0f;
                MelonLogger.Msg("Unpause countdown");
            }
            catch (Exception e)
            {
                failed = true;
                End();
                MelonLogger.Warning("No unpause countdown: " + e);
            }
        }

        static void Lock()
        {
            var pad = UnityEngine.InputSystem.Gamepad.current;
            if (locked || (pad != null && pad.startButton.isPressed)) return;
            var state = new GameState(Key, root);
            state.playerInputLock = LockMode.Lock;
            state.cameraInputLock = LockMode.Lock;
            state.priority = 100;
            GameStateManager.Instance?.RegisterState(state);
            locked = true;
        }

        // Paused again, or the level is gone: stop counting and leave time to whoever stopped it.
        public static void Cancel()
        {
            if (ends == 0f) return;
            ends = 0f;
            if (root != null) root.SetActive(false);
            if (locked) GameStateManager.Instance?.PopState(Key);
            locked = false;
        }

        static void End()
        {
            Cancel();
            var time = TimeController.Instance;
            if (time != null) time.RestoreTime();
            else Time.timeScale = 1f;
        }

        // Last in the frame, so that it has the say over anything that set the time scale earlier.
        public static void LateUpdate(MelonLogger.Instance log)
        {
            if (ends != 0f)
            {
                float left = ends - Time.unscaledTime;
                if (left <= 0f) { End(); return; }
                Time.timeScale = 0f;
                Lock();
                int number = Mathf.Clamp(Mathf.CeilToInt(left / Step), 1, 3);
                image.texture = digits[number - 1];
                float into = number - left / Step; // 0 as the number appears
                float size = Screen.height * (0.3f - 0.06f * Mathf.Clamp01(into * 4f));
                image.rectTransform.sizeDelta = new Vector2(size * 0.6f, size);
                return;
            }

            var wheel = WeaponWheel.Instance;
            if (wheel == null || !wheel.gameObject.activeSelf)
            {
                // give back the game's own speed if it did not do so itself
                if (slowed > 0f && Mathf.Abs(Time.timeScale - slowed) < 0.0001f) Time.timeScale = slowed * 2f;
                slowed = -1f;
                return;
            }
            float now = Time.timeScale;
            if (now <= 0f || Mathf.Abs(now - slowed) < 0.0001f) return; // stopped, or already halved
            slowed = now * 0.5f;
            Time.timeScale = slowed;
            if (Mathf.Abs(told - now) > 0.01f)
            {
                told = now;
                log.Msg($"Weapon wheel: time {now:0.###} halved to {slowed:0.###}");
            }
        }

        static void Build()
        {
            root = new GameObject("ThorCountdown");
            UnityEngine.Object.DontDestroyOnLoad(root);
            var canvas = root.AddComponent<Canvas>();
            canvas.renderMode = RenderMode.ScreenSpaceOverlay;
            canvas.sortingOrder = 200;
            var child = new GameObject("number");
            child.transform.SetParent(root.transform, false);
            image = child.AddComponent<RawImage>();
            image.raycastTarget = false;
            string[] art = { "..#..|.##..|..#..|..#..|..#..|..#..|.###.",
                             ".###.|#...#|....#|...#.|..#..|.#...|#####",
                             "####.|....#|....#|.###.|....#|....#|####." };
            for (int n = 0; n < 3; n++) digits[n] = Draw(art[n].Split('|'));
        }

        // Pixel digit, orange with a black rim; one art pixel is 4 x 4, with a 2 pixel margin for the rim.
        static Texture2D Draw(string[] art)
        {
            const int Dot = 4, Margin = 2;
            int w = 5 * Dot + 2 * Margin, h = 7 * Dot + 2 * Margin;
            var texture = new Texture2D(w, h, TextureFormat.RGBA32, false);
            texture.filterMode = FilterMode.Point;
            texture.hideFlags = HideFlags.HideAndDontSave;
            bool On(int x, int y) // y counts from the bottom
            {
                int column = (x - Margin) / Dot, row = 6 - (y - Margin) / Dot;
                return x >= Margin && y >= Margin && column < 5 && row >= 0 && art[row][column] == '#';
            }
            for (int y = 0; y < h; y++)
                for (int x = 0; x < w; x++)
                {
                    bool rim = false;
                    for (int dy = -Margin; dy <= Margin && !rim; dy++)
                        for (int dx = -Margin; dx <= Margin && !rim; dx++) rim = On(x + dx, y + dy);
                    texture.SetPixel(x, y, On(x, y) ? new Color(1f, 0.42f, 0.1f, 1f)
                        : new Color(0f, 0f, 0f, rim ? 1f : 0f));
                }
            texture.Apply();
            return texture;
        }
    }

    [HarmonyPatch(typeof(OptionsManager), "UnPause")]
    static class UnPausePatch
    {
        static void Prefix(OptionsManager __instance, out bool __state) =>
            __state = __instance.paused && __instance.pauseMenu != null && __instance.pauseMenu.activeSelf;
        static void Postfix(bool __state) { if (__state) Countdown.Start(); }
    }

    [HarmonyPatch(typeof(OptionsManager), "Pause")]
    static class PausePatch
    {
        static void Prefix() => Countdown.Cancel();
    }
}
