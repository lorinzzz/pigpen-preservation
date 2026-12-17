package netscape.javascript;

import java.applet.Applet;

/**
 * Compile-time compatibility surface for the Java 1.1 LiveConnect class.
 * The modern JDK ships netscape.javascript.JSObject in jdk.jsobject but no
 * longer has the old static Applet bridge. A standalone host can return null;
 * the original Main catches that and degrades to local-only behavior.
 */
public abstract class JSObject {
    public static JSObject getWindow(Applet applet) {
        return null;
    }

    public abstract Object call(String methodName, Object... args);

    public abstract Object eval(String expression);

    public abstract Object getMember(String name);

    public abstract void setMember(String name, Object value);

    public abstract void removeMember(String name);

    public abstract Object getSlot(int index);

    public abstract void setSlot(int index, Object value);
}
