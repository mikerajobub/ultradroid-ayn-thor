// Small helpers over the Java bridge. Every reference a pass receives is collected and released at its end;
// class lookups are cached by the bridge and must not be released.
using System.Collections.Generic;
using JNISharp.NativeInterface;

namespace ThorCompanion
{
    sealed class Java
    {
        readonly List<JObject> held = new List<JObject>();

        public T Keep<T>(T o) where T : JObject { if (o != null) held.Add(o); return o; }
        public void Release() => RadarStyle.Release(held);

        public static JMethodID Method(string type, string name, string signature) =>
            JNI.GetMethodID(JNI.FindClass(type), name, signature);

        public JObject New(string type, string signature, params JValue[] args) =>
            Keep(JNI.NewObject<JObject>(JNI.FindClass(type), Method(type, "<init>", signature), args));

        public JObject Static(string type, string name, string signature, params JValue[] args)
        {
            var owner = JNI.FindClass(type);
            return Keep(JNI.CallStaticObjectMethod<JObject>(owner, JNI.GetStaticMethodID(owner, name, signature), args));
        }

        public JObject Constant(string type, string name)
        {
            var owner = JNI.FindClass(type);
            return Keep(JNI.GetStaticObjectField<JObject>(owner, JNI.GetStaticFieldID(owner, name, "L" + type + ";")));
        }

        public JObject Text(string value) => Keep(JNI.NewString(value));

        public JObject Bitmap(int w, int h) => Static("android/graphics/Bitmap", "createBitmap",
            "(IILandroid/graphics/Bitmap$Config;)Landroid/graphics/Bitmap;",
            new JValue(w), new JValue(h), new JValue(Constant("android/graphics/Bitmap$Config", "ARGB_8888")));

        public JObject Canvas(JObject bitmap) =>
            New("android/graphics/Canvas", "(Landroid/graphics/Bitmap;)V", new JValue(bitmap));

        public JObject Load(string path) => Static("android/graphics/BitmapFactory", "decodeFile",
            "(Ljava/lang/String;)Landroid/graphics/Bitmap;", new JValue(Text(path)));
    }
}