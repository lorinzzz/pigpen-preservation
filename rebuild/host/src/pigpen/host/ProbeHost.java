package pigpen.host;

import java.applet.Applet;
import java.applet.AppletContext;
import java.applet.AppletStub;
import java.lang.reflect.Method;
import java.net.URL;

/**
 * Boots the original/rebuilt Main applet with a headless WT backend.
 * This validates the Java layer; it does not render yet.
 */
public final class ProbeHost {
    private ProbeHost() {}

    public static void main(String[] args) throws Exception {
        Class<?> mainClass = Class.forName("Main");
        Applet applet = (Applet) mainClass.getDeclaredConstructor().newInstance();
        applet.setStub(new Stub());

        Method begin = mainClass.getMethod("Begin", Object.class);
        Object began = begin.invoke(applet, new Object[] { null });
        System.out.println("Begin -> " + began);

        Method defaults = mainClass.getMethod("ApplyDefaults", int.class, int.class, String.class);
        defaults.invoke(applet, 0, 0, null);

        Class<?> eventType = Class.forName("wildtangent.webdriver.WTEvent");
        Object event = ProbeBackend.proxy(eventType);
        Method render = mainClass.getMethod("onRenderEvent", eventType);
        for (int i = 0; i < 3; i++) render.invoke(applet, event);

        Method end = mainClass.getMethod("End");
        end.invoke(applet);
        System.out.println("End -> ok");
    }

    private static final class Stub implements AppletStub {
        private final URL base;
        Stub() throws Exception {
            base = new URL("file", "", System.getProperty("user.dir") + "/");
        }
        public boolean isActive() { return true; }
        public URL getDocumentBase() { return base; }
        public URL getCodeBase() { return base; }
        public String getParameter(String name) {
            return "productcode".equals(name) ? "pigp-10-060600-wildt" : null;
        }
        public AppletContext getAppletContext() { return null; }
        public void appletResize(int width, int height) {}
    }
}
