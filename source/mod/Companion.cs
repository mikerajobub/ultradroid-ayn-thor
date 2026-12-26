// Starts the bottom screen on installs where the companion app is not merged into the game (no PC): its code is
// companion.dex beside the mod, loaded into the game's process, and the HUD font is copied out of the installed
// game on first start. Without companion.dex this does nothing and the app built into the APK is used.
using System;
using System.Collections.Generic;
using System.IO;
using JNISharp.NativeInterface;
using MelonLoader;
using UnityEngine;

namespace ThorCompanion
{
    static class Companion
    {
        const string ClassLoader = "java/lang/ClassLoader", LoadClass = "(Ljava/lang/String;)Ljava/lang/Class;";

        /// <summary>The loader holding the companion's classes, or null when they are part of the game's APK.</summary>
        public static JObject Loader;

        public static string FontPath => Path.Combine(MelonLoader.Utils.MelonEnvironment.ModsDirectory, "vcr_osd_mono.ttf");

        public static void Start(MelonLogger.Instance log)
        {
            var mods = MelonLoader.Utils.MelonEnvironment.ModsDirectory;
            var dex = Path.Combine(mods, "companion.dex");
            if (!File.Exists(dex)) return;
            try
            {
                if (!File.Exists(FontPath) && !FontExtract.Run(Application.dataPath, FontPath))
                    log.Warning("The HUD font was not found in this copy of the game: using a plain one");
            }
            catch (Exception e) { log.Warning("Could not copy the HUD font, using a plain one: " + e.Message); }

            var java = new Java();
            var refs = new List<JObject>();
            try
            {
                var loader = Load(java, dex);
                var embedded = JNI.CallObjectMethod<JClass>(loader, Java.Method(ClassLoader, "loadClass", LoadClass),
                    new JValue(java.Text("dev.thorcompanion.Embedded")));
                var app = java.Static("android/app/ActivityThread", "currentApplication", "()Landroid/app/Application;");
                JNI.CallStaticVoidMethod(embedded,
                    JNI.GetStaticMethodID(embedded, "start", "(Landroid/app/Application;Ljava/lang/String;)V"),
                    new JValue(app), new JValue(java.Text(FontPath)));
                Loader = JNI.NewGlobalRef<JObject>(loader);
                log.Msg("Bottom screen loaded from the Mods folder");
            }
            catch (Exception e) { log.Warning("Could not start the bottom screen: " + e); }
            finally { RadarStyle.Release(refs); java.Release(); }
        }

        /// <summary>Loads a dex file. From memory: newer Android refuses to run code straight from a writable file.</summary>
        public static JObject Load(Java java, string file)
        {
            var app = java.Static("android/app/ActivityThread", "currentApplication", "()Landroid/app/Application;");
            var parent = java.Keep(JNI.CallObjectMethod<JObject>(app,
                Java.Method("android/content/Context", "getClassLoader", "()Ljava/lang/ClassLoader;")));
            var source = java.New("java/io/File", "(Ljava/lang/String;)V", new JValue(java.Text(file)));
            var path = java.Keep(JNI.CallObjectMethod<JObject>(source,
                Java.Method("java/io/File", "toPath", "()Ljava/nio/file/Path;")));
            var bytes = java.Static("java/nio/file/Files", "readAllBytes", "(Ljava/nio/file/Path;)[B", new JValue(path));
            var buffer = java.Static("java/nio/ByteBuffer", "wrap", "([B)Ljava/nio/ByteBuffer;", new JValue(bytes));
            return java.New("dalvik/system/InMemoryDexClassLoader",
                "(Ljava/nio/ByteBuffer;Ljava/lang/ClassLoader;)V", new JValue(buffer), new JValue(parent));
        }
    }
}
