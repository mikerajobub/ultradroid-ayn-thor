// The player's sliders: aim assist strength, look speed, map zoom, enemy dot size and the look of the target marker. They are drawn on the bottom screen by a small
// Java helper (panel/ThorPanel.java, shipped as thorpanel.dex beside the mod) and read back here. Look speed
// is applied by scaling how far the game's own camera moved the view in a frame.
using System;
using System.Collections.Generic;
using System.IO;
using HarmonyLib;
using Il2Cpp;
using JNISharp.NativeInterface;
using MelonLoader;
using UnityEngine;

namespace ThorCompanion
{
    static class Settings
    {
        public static float Aim = 0.4f, LookX = 1f, LookY = 1f, MapZoom = 1f, DotSize = 1f, MarkerSize = 1f;
        public static int MarkerStyle, MarkerColor = unchecked((int)0xFFFFAA00);
        public static bool MapRotate = true, MarkerOn = true;

        static readonly Java java = new Java();
        static readonly List<JObject> refs = new List<JObject>();
        static JClass panel;
        static float next;
        static bool failed;

        public static bool Unavailable => failed; // no thorpanel.dex: nothing restyles the map

        public static void Update(MelonLogger.Instance log)
        {
            if (failed || Time.unscaledTime < next) return;
            next = Time.unscaledTime + 0.25f;
            try
            {
                if (panel == null && !Load(log)) return;
                var screen = RadarStyle.Screen(refs);
                if (screen != null)
                    JNI.CallStaticVoidMethod(panel,
                        JNI.GetStaticMethodID(panel, "attach", "(Ljava/lang/Object;)V"), new JValue(screen));
                JNI.CallStaticVoidMethod(panel, JNI.GetStaticMethodID(panel, "cover", "(I)V"),
                    new JValue(ScreenCurtain.Covered ? 1 : 0));
                JNI.CallStaticVoidMethod(panel, JNI.GetStaticMethodID(panel, "mapBase", "(F)V"),
                    new JValue(RadarStyle.BaseZoom));
                Aim = Read("aim") / 100f;
                LookX = Read("sensX") / 100f;
                LookY = Read("sensY") / 100f;
                MapZoom = Read("mapZoom") / 100f;
                DotSize = Read("dotSize") / 100f;
                MarkerSize = Read("markSize") / 100f;
                MarkerStyle = Read("markStyle");
                MarkerColor = Read("markColor");
                MapRotate = Read("mapRotate") != 0;
                MarkerOn = Read("markShow") != 0;
            }
            catch (Exception e) { failed = true; log.Warning("Sliders unavailable: " + e); }
            finally { RadarStyle.Release(refs); java.Release(); }
        }

        // Shows the top screen's Unity card on the bottom one, or takes it away again.
        public static void Card(bool on, MelonLogger.Instance log)
        {
            if (failed) return;
            try
            {
                if (panel == null && !Load(log)) return;
                if (!on)
                {
                    log.Msg($"Unity card: {Read("cardFrames")} frames mirrored");
                    JNI.CallStaticVoidMethod(panel, JNI.GetStaticMethodID(panel, "cardEnd", "()V"));
                    return;
                }
                var screen = RadarStyle.Screen(refs);
                if (screen != null)
                    JNI.CallStaticVoidMethod(panel,
                        JNI.GetStaticMethodID(panel, "cardStart", "(Ljava/lang/Object;)V"), new JValue(screen));
            }
            catch (Exception e) { log.Warning("Could not mirror the Unity card: " + e.Message); }
            finally { RadarStyle.Release(refs); java.Release(); }
        }

        static JClass explorer;

        static void Tell(string method, string signature, params JValue[] args)
        {
            if (explorer != null)
                JNI.CallStaticVoidMethod(explorer, JNI.GetStaticMethodID(explorer, method, signature), args);
        }

        public static void MapForget() => Tell("forget", "()V");
        public static void MapExplore(float x, float z, float radius) =>
            Tell("explore", "(FFF)V", new JValue(x), new JValue(z), new JValue(radius));
        public static void MapPlayer(float x, float z, float yaw) =>
            Tell("player", "(FFF)V", new JValue(x), new JValue(z), new JValue(yaw));
        public static void MapIcons(List<(float x, float z, int kind)> icons)
        {
            Tell("clearIcons", "()V");
            foreach (var (x, z, kind) in icons)
                Tell("addIcon", "(IFF)V", new JValue(kind), new JValue(x), new JValue(z));
        }

        public static void MapDoors(List<(float x0, float z0, float x1, float z1)> doors,
            List<(float x0, float z0, float x1, float z1)> sills)
        {
            Tell("clearSills", "()V");
            foreach (var d in sills) Tell("addSill", "(FFFF)V", new JValue(d.x0), new JValue(d.z0), new JValue(d.x1), new JValue(d.z1));
            Tell("showSills", "()V");
            Tell("clearDoors", "()V");
            foreach (var d in doors) Tell("addDoor", "(FFFF)V", new JValue(d.x0), new JValue(d.z0), new JValue(d.x1), new JValue(d.z1));
        }

        public static bool MapSeen(float x, float z) => explorer != null && JNI.CallStaticMethod<bool>(explorer,
            JNI.GetStaticMethodID(explorer, "isSeen", "(FF)Z"), new JValue(x), new JValue(z));

        public static void MapLayers(string lines)
        {
            if (explorer == null) return;
            var text = JNI.NewString(lines);
            Tell("setLayers", "(Ljava/lang/String;)V", new JValue(text));
            text.Dispose();
        }

        public static void MapPits(string lines)
        {
            if (explorer == null) return;
            var text = JNI.NewString(lines);
            Tell("setPits", "(Ljava/lang/String;)V", new JValue(text));
            text.Dispose();
        }

        public static void MapFluids(string lines)
        {
            if (explorer == null) return;
            var text = JNI.NewString(lines);
            Tell("setFluids", "(Ljava/lang/String;)V", new JValue(text));
            text.Dispose();
        }

        public static void MapWalls(string lines)
        {
            if (explorer == null) return;
            var text = JNI.NewString(lines);
            Tell("setWalls", "(Ljava/lang/String;)V", new JValue(text));
            text.Dispose();
        }

        public static void MapStructs(string lines)
        {
            if (explorer == null) return;
            var text = JNI.NewString(lines);
            Tell("setStructs", "(Ljava/lang/String;)V", new JValue(text));
            text.Dispose();
        }

        // Whether the overview is unfolded over the game.
        public static bool MapOpen() => explorer != null
            && JNI.CallStaticMethod<int>(explorer, JNI.GetStaticMethodID(explorer, "holds", "()I")) != 0;
        public static void MapFold() => Tell("fold", "()V");
        public static void MapDeploy() => Tell("deploy", "()V");
        public static void MapLoading(bool on) => Tell("loading", "(I)V", new JValue(on ? 1 : 0));
        public static void MapSecrets(int found, int total) => Tell("setSecrets", "(II)V", new JValue(found), new JValue(total));

        public static void MapLayer(int index) => Tell("setLayer", "(I)V", new JValue(index));

        // The picture of a map icon; the caller releases it.
        public static JObject MapIcon(int kind) => explorer == null ? null : JNI.CallStaticObjectMethod<JObject>(explorer,
            JNI.GetStaticMethodID(explorer, "icon", "(I)Landroid/graphics/Bitmap;"), new JValue(kind));

        static int Read(string name) =>
            JNI.CallStaticMethod<int>(panel, JNI.GetStaticMethodID(panel, name, "()I"));

        static bool Load(MelonLogger.Instance log)
        {
            var file = Path.Combine(MelonLoader.Utils.MelonEnvironment.ModsDirectory, "thorpanel.dex");
            if (!File.Exists(file)) { failed = true; log.Warning("thorpanel.dex is missing: no sliders"); return false; }
            var loader = Companion.Load(java, file);
            var loaded = JNI.CallObjectMethod<JClass>(loader,
                Java.Method("java/lang/ClassLoader", "loadClass", "(Ljava/lang/String;)Ljava/lang/Class;"),
                new JValue(java.Text("thorpanel.ThorPanel")));
            panel = JNI.NewGlobalRef<JClass>(loaded);
            explorer = JNI.NewGlobalRef<JClass>(JNI.CallObjectMethod<JClass>(loader,
                Java.Method("java/lang/ClassLoader", "loadClass", "(Ljava/lang/String;)Ljava/lang/Class;"),
                new JValue(java.Text("thorpanel.Explorer"))));
            log.Msg("Sliders loaded");
            return true;
        }
    }

    [HarmonyPatch(typeof(CameraController), "LateUpdate")]
    static class LookSpeed
    {
        static void Prefix(CameraController __instance, out Vector2 __state) =>
            __state = new Vector2(__instance.rotationX, __instance.rotationY);

        static void Postfix(CameraController __instance, Vector2 __state)
        {
            var cc = __instance;
            if (!cc.activated || Time.deltaTime <= 0f) return;
            float pitch = cc.rotationX - __state.x, yaw = Mathf.DeltaAngle(__state.y, cc.rotationY);
            // A large jump in one frame is the game placing the camera, not the player looking.
            if (MathF.Abs(pitch) > 60f || MathF.Abs(yaw) > 90f) return;
            if (pitch == 0f && yaw == 0f) return;
            cc.rotationY = __state.y + yaw * Settings.LookX;
            cc.rotationX = Mathf.Clamp(__state.x + pitch * Settings.LookY, cc.minimumX, cc.maximumX);
            cc.ApplyRotations(false);
        }
    }
}
