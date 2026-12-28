// Flies the map and HUD tiles into place. The app's views are animated with Android's own view animations,
// which are handed over here and then run by the screen's thread: attaching one does not touch the view tree.
using System;
using JNISharp.NativeInterface;
using MelonLoader;

namespace ThorCompanion
{
    static class Deploy
    {
        const int ToParent = 2, ToSelf = 1;
        static readonly Java java = new Java();
        static bool failed;

        public static void Assemble(MelonLogger.Instance log)
        {
            if (failed) return;
            var refs = new System.Collections.Generic.List<JObject>();
            try
            {
                var screen = RadarStyle.Screen(refs);
                if (screen == null) return;
                var host = RadarStyle.Field(refs, screen, "host", "Ldev/thorcompanion/WidgetHost;");
                var map = RadarStyle.Field(refs, screen, "map", "Ldev/thorcompanion/MapView;");
                const string group = "android/view/ViewGroup", view = "android/view/View";
                int count = JNI.CallMethod<int>(host, Java.Method(group, "getChildCount", "()I"));
                float middle = JNI.CallMethod<int>(host, Java.Method(view, "getWidth", "()I")) / 2f;
                int order = 0;
                for (int i = 0; i < count; i++)
                {
                    var child = java.Keep(JNI.CallObjectMethod<JObject>(host,
                        Java.Method(group, "getChildAt", "(I)Landroid/view/View;"), new JValue(i)));
                    if (!RadarStyle.Missing(map) && JNI.IsSameObject(child, map))
                    {
                        // the radar grows out of its centre
                        var grow = java.New("android/view/animation/ScaleAnimation", "(FFFFIFIF)V",
                            new JValue(0.05f), new JValue(1f), new JValue(0.05f), new JValue(1f),
                            new JValue(ToSelf), new JValue(0.5f), new JValue(ToSelf), new JValue(0.5f));
                        Run(child, grow, 0, 550, "android/view/animation/DecelerateInterpolator");
                    }
                    else
                    {
                        // tiles slide in from their own side of the screen, one after another
                        float left = JNI.CallMethod<int>(child, Java.Method(view, "getLeft", "()I"));
                        float wide = JNI.CallMethod<int>(child, Java.Method(view, "getWidth", "()I"));
                        float from = left + wide / 2f < middle ? -1f : 1f;
                        var slide = java.New("android/view/animation/TranslateAnimation", "(IFIFIFIF)V",
                            new JValue(ToParent), new JValue(from), new JValue(ToParent), new JValue(0f),
                            new JValue(ToParent), new JValue(0f), new JValue(ToParent), new JValue(0f));
                        Run(child, slide, 300 + 110 * order++, 380, "android/view/animation/OvershootInterpolator");
                    }
                }
                Settings.MapDeploy(); // the panel's own button and label
                log.Msg($"Minimap deployed: {count} elements");
            }
            catch (Exception e) { failed = true; log.Warning("Could not animate the minimap: " + e); }
            finally { java.Release(); RadarStyle.Release(refs); }
        }

        static void Run(JObject view, JObject animation, long delay, long length, string easing)
        {
            const string a = "android/view/animation/Animation";
            JNI.CallVoidMethod(animation, Java.Method(a, "setStartOffset", "(J)V"), new JValue(delay));
            JNI.CallVoidMethod(animation, Java.Method(a, "setDuration", "(J)V"), new JValue(length));
            JNI.CallVoidMethod(animation, Java.Method(a, "setInterpolator", "(Landroid/view/animation/Interpolator;)V"),
                new JValue(java.New(easing, "()V")));
            JNI.CallVoidMethod(view, Java.Method("android/view/View", "setAnimation", "(Landroid/view/animation/Animation;)V"),
                new JValue(animation));
            JNI.CallVoidMethod(view, Java.Method("android/view/View", "postInvalidate", "()V"));
        }
    }
}
