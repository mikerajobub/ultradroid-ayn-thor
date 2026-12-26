// The player's sliders: aim assist strength and look speed. They are drawn on the bottom screen by a small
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
        public static float Aim = 0.4f, LookX = 1f, LookY = 1f;

        static readonly Java java = new Java();
        static readonly List<JObject> refs = new List<JObject>();
        static JClass panel;
        static float next;
        static bool failed;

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
                Aim = Read("aim") / 100f;
                LookX = Read("sensX") / 100f;
                LookY = Read("sensY") / 100f;
            }
            catch (Exception e) { failed = true; log.Warning("Sliders unavailable: " + e); }
            finally { RadarStyle.Release(refs); java.Release(); }
        }

        static int Read(string name) =>
            JNI.CallStaticMethod<int>(panel, JNI.GetStaticMethodID(panel, name, "()I"));

        static bool Load(MelonLogger.Instance log)
        {
            var file = Path.Combine(MelonLoader.Utils.MelonEnvironment.ModsDirectory, "thorpanel.dex");
            if (!File.Exists(file)) { failed = true; log.Warning("thorpanel.dex is missing: no sliders"); return false; }
            // Loaded from memory: newer Android refuses to run code straight from a writable file.
            var app = java.Static("android/app/ActivityThread", "currentApplication", "()Landroid/app/Application;");
            var parent = java.Keep(JNI.CallObjectMethod<JObject>(app,
                Java.Method("android/content/Context", "getClassLoader", "()Ljava/lang/ClassLoader;")));
            var source = java.New("java/io/File", "(Ljava/lang/String;)V", new JValue(java.Text(file)));
            var path = java.Keep(JNI.CallObjectMethod<JObject>(source,
                Java.Method("java/io/File", "toPath", "()Ljava/nio/file/Path;")));
            var bytes = java.Static("java/nio/file/Files", "readAllBytes", "(Ljava/nio/file/Path;)[B", new JValue(path));
            var buffer = java.Static("java/nio/ByteBuffer", "wrap", "([B)Ljava/nio/ByteBuffer;", new JValue(bytes));
            var loader = java.New("dalvik/system/InMemoryDexClassLoader",
                "(Ljava/nio/ByteBuffer;Ljava/lang/ClassLoader;)V", new JValue(buffer), new JValue(parent));
            var loaded = JNI.CallObjectMethod<JClass>(loader,
                Java.Method("java/lang/ClassLoader", "loadClass", "(Ljava/lang/String;)Ljava/lang/Class;"),
                new JValue(java.Text("thorpanel.ThorPanel")));
            panel = JNI.NewGlobalRef<JClass>(loaded);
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
