package pigpen.host;

import java.lang.reflect.Method;
import wildtangent.webdriver.WTAudioClip;
import wildtangent.webdriver.WTContainer;
import wildtangent.webdriver.WTFile;
import wildtangent.webdriver.WTGroup;
import wildtangent.webdriver.WTLight;
import wildtangent.webdriver.WTModel;
import wildtangent.webdriver.WTOrientation3D;
import wildtangent.webdriver.WTSysInfo;
import wildtangent.webdriver.WTVector3D;
import wildtangent.webdriver.WTVisualizer;

/** Typed no-op objects for the 3D/audio/file surface not needed by the 2D path. */
final class Stubs {
    private Stubs() {}

    private static final class Common implements Handler {
        @Override public Object invoke(Object proxy, Method m, Object[] a) {
            switch (m.getName()) {
                case "getName": return "";
                case "isValid":
                case "getIsValid":
                case "isLoaded":
                case "getIsLoaded": return true;
                case "getVisible": return true;
                case "getAbsolutePosition":
                case "getPosition": return vector(0f, 0f, 0f);
                case "getOrientationVector": return vector(0f, 0f, 1f);
                case "getOrientationUp": return vector(0f, 1f, 0f);
                case "getOrientation": return orientation(0f, 1f, 0f, 0f);
                case "duplicate": return proxy;
                case "getAttached":
                case "getLookAt":
                case "getOwner":
                case "getCreator": return null;
                default: return ProxySupport.defaultValue(m.getReturnType());
            }
        }
    }

    private static final Handler COMMON = new Common();

    static WTModel model() {
        return (WTModel) ProxySupport.proxy(WTModel.class, (proxy, m, a) -> {
            switch (m.getName()) {
                case "getVertex": return vector(0f, 0f, 0f);
                case "hasDxAnimations": return 0;
                case "isDxAnimationPlaying": return false;
                case "getDxAnimationRate":
                case "getDxAnimationLength": return 0;
                default: return COMMON.invoke(proxy, m, a);
            }
        });
    }

    static WTContainer container() {
        return (WTContainer) ProxySupport.proxy(WTContainer.class, COMMON);
    }

    static WTLight light() {
        return (WTLight) ProxySupport.proxy(WTLight.class, COMMON);
    }

    static WTGroup group() {
        return (WTGroup) ProxySupport.proxy(WTGroup.class, (proxy, m, a) -> {
            if ("addObject".equals(m.getName())) return 0;
            return COMMON.invoke(proxy, m, a);
        });
    }

    static WTFile file() {
        return (WTFile) ProxySupport.proxy(WTFile.class, (proxy, m, a) -> {
            switch (m.getName()) {
                case "readAll": return new byte[0];
                case "eof": return true;
                case "status":
                case "length":
                case "readInt":
                case "readShort":
                case "readByte":
                case "readFloat":
                case "readDouble":
                case "getEndian":
                case "setEndian":
                case "move": return 0;
                case "readLine":
                case "readString": return "";
                default: return ProxySupport.defaultValue(m.getReturnType());
            }
        });
    }

    static WTAudioClip audio() {
        return (WTAudioClip) ProxySupport.proxy(WTAudioClip.class, (proxy, m, a) -> {
            switch (m.getName()) {
                case "isPlaying": return false;
                case "getVolume":
                case "getPan":
                case "getFrequency": return 0;
                default: return ProxySupport.defaultValue(m.getReturnType());
            }
        });
    }

    static WTSysInfo sysInfo() {
        return (WTSysInfo) ProxySupport.proxy(WTSysInfo.class, COMMON);
    }

    static WTVisualizer visualizer() {
        return (WTVisualizer) ProxySupport.proxy(WTVisualizer.class, COMMON);
    }

    static WTVector3D vector(float x, float y, float z) {
        float[] v = { x, y, z };
        return (WTVector3D) ProxySupport.proxy(WTVector3D.class, (proxy, m, a) -> {
            switch (m.getName()) {
                case "getX": return v[0];
                case "getY": return v[1];
                case "getZ": return v[2];
                case "setX": v[0] = ProxySupport.f(a, 0); return null;
                case "setY": v[1] = ProxySupport.f(a, 0); return null;
                case "setZ": v[2] = ProxySupport.f(a, 0); return null;
                default: return ProxySupport.defaultValue(m.getReturnType());
            }
        });
    }

    static WTOrientation3D orientation(float x, float y, float z, float angle) {
        float[] v = { x, y, z, angle };
        return (WTOrientation3D) ProxySupport.proxy(WTOrientation3D.class, (proxy, m, a) -> {
            switch (m.getName()) {
                case "getX": return v[0];
                case "getY": return v[1];
                case "getZ": return v[2];
                case "getAngle": return v[3];
                case "setX": v[0] = ProxySupport.f(a, 0); return null;
                case "setY": v[1] = ProxySupport.f(a, 0); return null;
                default: return ProxySupport.defaultValue(m.getReturnType());
            }
        });
    }
}
