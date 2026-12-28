// ThorCompanion in-game mod for ULTRADROID (ULTRAKILL Android port, IL2CPP, Unity 2022.3.29f1).
//  1) Recolours the menu highlight to radar orange (#FFAA00).
//  2) Streams player + enemy positions to the companion app's radar (UDP 127.0.0.1:47800).
// MelonLoader 0.6.x (LemonLoader on Android).
//
// Game types come from the Il2CppInterop assemblies MelonLoader generates on the device.
// Types without a namespace in the game (see dump.cs) live in the "Il2Cpp" namespace there,
// and game fields are exposed as properties.
using System;
using System.Collections.Generic;
using System.Globalization;
using System.Net.Sockets;
using System.Text;
using HarmonyLib;
using Il2Cpp;
using MelonLoader;
using UnityEngine;
using UnityEngine.EventSystems;
using UnityEngine.UI;

[assembly: MelonInfo(typeof(ThorCompanion.ThorCompanionMod), "Thor Companion", "0.3.0", "community build")]
[assembly: MelonGame]

namespace ThorCompanion
{
    public class ThorCompanionMod : MelonMod
    {
        internal static readonly Color Orange = new Color(1f, 170f / 255f, 0f, 1f);
        const float SendHz = 20f;

        UdpClient udp;
        ThorLink link;
        GameObject lastSelected;
        float nextSend;
        string lastError;
        readonly Dictionary<int, float> maxHp = new Dictionary<int, float>();
        readonly StringBuilder sb = new StringBuilder(4096);

        // MelonLoader applies the [HarmonyPatch] classes in this assembly by itself.
        public override void OnInitializeMelon()
        {
            udp = new UdpClient();
            udp.Connect("127.0.0.1", 47800);
            link = new ThorLink(LoggerInstance);
            Companion.Start(LoggerInstance); // before anything looks for the bottom screen
            ScreenCurtain.Close(LoggerInstance);
        }

        public override void OnSceneWasLoaded(int buildIndex, string sceneName)
        {
            maxHp.Clear();
            Countdown.Cancel();
            MapPause.Cancel();
            link?.NewScene();
        }

        public override void OnUpdate()
        {
            link?.Update();
            MenuTheme.Update(LoggerInstance);
            MenuHaze.Update(LoggerInstance);
            Settings.Update(LoggerInstance);
            SharpText.Update(LoggerInstance);
            PunchAssist.Update();
            WeaponButton.Update(LoggerInstance);
            WheelControl.Update(LoggerInstance);
            RecolorSelected();
            if (udp == null || Time.unscaledTime < nextSend) return;
            nextSend = Time.unscaledTime + 1f / SendHz;
            try { Send(); }
            catch (Exception e) // never break the game loop, but report each new failure once
            {
                if (e.Message != lastError) LoggerInstance.Warning("Radar send failed: " + e);
                lastError = e.Message;
            }
        }

        // After the camera has moved, so the marker does not trail behind it.
        public override void OnLateUpdate()
        {
            TargetMarker.Update(LoggerInstance);
            MapPause.LateUpdate(LoggerInstance);
            Countdown.LateUpdate(LoggerInstance);
        }

        public override void OnDeinitializeMelon() { udp?.Close(); link?.Stop(); }

        // Menus that build or restyle their buttons after OnEnable (level select) are caught when focused.
        void RecolorSelected()
        {
            var events = EventSystem.current;
            var selected = events != null ? events.currentSelectedGameObject : null;
            if (selected == lastSelected) return;
            lastSelected = selected;
            if (selected != null) Recolor(selected.GetComponent<Selectable>());
        }

        void Send()
        {
            var player = NewMovement.Instance;
            if (player == null) return; // menus / loading: radar shows NO SIGNAL
            var cam = Camera.main;
            Vector3 pp = player.transform.position;
            float yaw = cam != null ? cam.transform.eulerAngles.y : player.transform.eulerAngles.y;
            // Computed here: Camera.VerticalToHorizontalFieldOfView may be stripped from the IL2CPP build.
            float fov = cam != null
                ? 2f * MathF.Atan(MathF.Tan(cam.fieldOfView * MathF.PI / 360f) * cam.aspect) * 180f / MathF.PI
                : 105f;

            var ci = CultureInfo.InvariantCulture;
            sb.Length = 0;
            sb.Append("{\"px\":").Append(pp.x.ToString("F2", ci))
              .Append(",\"pz\":").Append(pp.z.ToString("F2", ci))
              .Append(",\"yaw\":").Append(yaw.ToString("F1", ci))
              .Append(",\"fov\":").Append(fov.ToString("F0", ci))
              .Append(",\"enemies\":[");

            var tracker = EnemyTracker.Instance;
            var enemies = tracker != null ? tracker.GetCurrentEnemies() : null;
            int count = enemies != null ? enemies.Count : 0;
            bool first = true;
            for (int i = 0; i < count; i++)
            {
                var e = enemies[i];
                if (e == null || e.dead || !e.gameObject.activeInHierarchy) continue;
                Vector3 ep = e.transform.position;
                float hp = e.health;
                int id = e.GetInstanceID();
                if (!maxHp.TryGetValue(id, out var mx) || hp > mx) maxHp[id] = mx = Mathf.Max(hp, 0.01f);

                if (!first) sb.Append(',');
                first = false;
                sb.Append("{\"x\":").Append(ep.x.ToString("F2", ci))
                  .Append(",\"z\":").Append(ep.z.ToString("F2", ci))
                  .Append(",\"y\":").Append((ep.y - pp.y).ToString("F1", ci))
                  .Append(",\"t\":\"").Append(e.enemyType.ToString()).Append('"')
                  .Append(",\"hp\":").Append(Mathf.Clamp01(hp / mx).ToString("F2", ci))
                  .Append(",\"big\":").Append(e.bigEnemy ? "true" : "false").Append('}');
                if (sb.Length > 15000) break; // stay under the app's 16 KB packet buffer
            }
            sb.Append("]}");
            var bytes = Encoding.UTF8.GetBytes(sb.ToString());
            udp.Send(bytes, bytes.Length);
        }

        internal static void Recolor(Selectable s)
        {
            if (s == null || s.transition != Selectable.Transition.ColorTint) return;
            var c = s.colors;
            // The colour setters are stripped from the game build, so write the fields.
            c.m_HighlightedColor = Orange;
            c.m_SelectedColor = Orange;        // controller focus
            c.m_PressedColor = new Color(0.8f, Orange.g * 0.8f, 0f, 1f);
            c.colorMultiplier = 1f;            // above 1 the green channel clips and orange turns yellow
            s.colors = c;
        }
    }

    [HarmonyPatch(typeof(Selectable), "OnEnable")]
    static class SelectableOnEnable
    {
        static void Postfix(Selectable __instance) => ThorCompanionMod.Recolor(__instance);
    }
}
