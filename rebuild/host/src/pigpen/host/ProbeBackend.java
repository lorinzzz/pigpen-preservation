package pigpen.host;

import java.lang.reflect.Array;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import wildtangent.webdriver.WT;

/**
 * Headless WT backend. Every interface method gets a typed no-op proxy so the
 * original game classes can be booted before the real renderer exists.
 */
public final class ProbeBackend {
    private ProbeBackend() {}

    private static final InvocationHandler HANDLER = (proxy, method, args) -> {
        if (method.getDeclaringClass() == Object.class) {
            return switch (method.getName()) {
                case "toString" -> "Probe(" + proxy.getClass().getInterfaces()[0].getSimpleName() + ")";
                case "hashCode" -> System.identityHashCode(proxy);
                case "equals" -> proxy == args[0];
                default -> null;
            };
        }
        Class<?> type = method.getReturnType();
        if (type == void.class) return null;
        // Loadbar and Sprite poll these before continuing; a false no-op would
        // spin forever in the original game code.
        if (method.getName().equals("isLoaded") || method.getName().equals("getIsUsable")) {
            return true;
        }
        if (type == boolean.class) return false;
        if (type == int.class) return 0;
        if (type == long.class) return 0L;
        if (type == float.class) return 0.0f;
        if (type == double.class) return 0.0d;
        if (type == short.class) return (short) 0;
        if (type == byte.class) return (byte) 0;
        if (type == char.class) return (char) 0;
        if (type == String.class) return "";
        if (type.isArray()) return Array.newInstance(type.getComponentType(), 0);
        if (type.isInterface()) return proxy(type);
        return null;
    };

    public static Object proxy(Class<?> type) {
        return Proxy.newProxyInstance(
            ProbeBackend.class.getClassLoader(),
            new Class<?>[] { type },
            HANDLER
        );
    }

    public static WT wt() {
        return (WT) proxy(WT.class);
    }
}
