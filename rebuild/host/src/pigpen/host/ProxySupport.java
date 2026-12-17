package pigpen.host;

import java.lang.reflect.Array;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;

/** Small helper for typed, stateful proxies over the WildTangent interfaces. */
interface Handler {
    Object invoke(Object proxy, Method method, Object[] args) throws Throwable;
}

final class ProxySupport {
    private ProxySupport() {}

    static Object proxy(Class<?> type, Handler handler) {
        InvocationHandler ih = (proxy, method, args) -> {
            if (method.getDeclaringClass() == Object.class) {
                return switch (method.getName()) {
                    case "toString" -> "PigPen." + type.getSimpleName();
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "equals" -> proxy == args[0];
                    default -> null;
                };
            }
            return handler.invoke(proxy, method, args == null ? new Object[0] : args);
        };
        return Proxy.newProxyInstance(ProxySupport.class.getClassLoader(), new Class<?>[] { type }, ih);
    }

    static Object defaultValue(Class<?> type) {
        if (type == void.class) return null;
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
        return null;
    }

    static int i(Object[] a, int n) {
        return n < a.length ? ((Number) a[n]).intValue() : 0;
    }

    static float f(Object[] a, int n) {
        return n < a.length ? ((Number) a[n]).floatValue() : 0f;
    }

    static String s(Object[] a, int n) {
        return n < a.length && a[n] != null ? a[n].toString() : "";
    }

    static Object o(Object[] a, int n) {
        return n < a.length ? a[n] : null;
    }
}
