// The script built into the game's package reports to the bottom screen alongside this mod, and re-sends its own,
// older map every couple of seconds. On levels with a prepared layout that map (and states for another level) are
// kept from the screen, which otherwise swaps between the two pictures.
package thorpanel;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.List;

final class Feed implements InvocationHandler {
    private static List<Object> listeners;
    private static Class<?> kind;
    private static boolean failed;
    private static String level; // the level of the last prepared map let through
    private final Object real;

    private Feed(Object real) { this.real = real; }

    // Puts a filter in front of every listener not yet behind one. Cheap enough to call each frame.
    @SuppressWarnings("unchecked")
    static void guard(ClassLoader app) {
        if (failed) return;
        try {
            if (listeners == null) {
                Class<?> hub = app.loadClass("dev.thorcompanion.TelemetryHub");
                kind = app.loadClass("dev.thorcompanion.TelemetryHub$Listener");
                Field f = hub.getDeclaredField("listeners");
                f.setAccessible(true);
                listeners = (List<Object>) f.get(null);
            }
            for (int i = 0; i < listeners.size(); i++) {
                Object l = listeners.get(i);
                if (Proxy.isProxyClass(l.getClass())) continue;
                listeners.set(i, Proxy.newProxyInstance(kind.getClassLoader(), new Class<?>[] { kind }, new Feed(l)));
                android.util.Log.i("ThorPanel", "map feed guarded: " + l.getClass().getName());
            }
        } catch (Exception e) {
            failed = true;
            android.util.Log.w("ThorPanel", "feed", e);
        }
    }

    @Override public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
        String name = method.getName();
        if (name.equals("equals")) return proxy == args[0];
        if (name.equals("hashCode")) return System.identityHashCode(proxy);
        if (name.equals("toString")) return "guarded " + real;
        if (!Explorer.hasLayout()) level = null;
        else if (name.equals("onMap")) {
            float[] quads = (float[]) get(args[0], "quads"), rects = (float[]) get(args[0], "rects");
            if (quads.length > 0 || rects.length == 0) return null;
            level = (String) get(args[0], "level");
        } else if (name.equals("onSnapshot") && level != null && !level.equals(get(args[0], "level"))) return null;
        method.setAccessible(true);
        try { return method.invoke(real, args); }
        catch (InvocationTargetException e) { throw e.getCause(); }
    }

    private static Object get(Object owner, String name) throws Exception {
        Field f = owner.getClass().getDeclaredField(name);
        f.setAccessible(true);
        return f.get(owner);
    }
}