package pigpen.host;

import java.util.function.Consumer;
import netscape.javascript.JSObject;

/**
 * Local replacement for the browser's LiveConnect page object. The original
 * game only uses it for local cookie/quit/help calls; those are handled here
 * or ignored, and no browser or network is involved (help opens a local file).
 */
public final class HostPage extends JSObject {
    private final Consumer<String> action;
    private final Consumer<String> evalAction;
    private final Navigator navigator;

    public HostPage(Runnable quitAction) {
        this(quitAction, null, null);
    }

    public HostPage(Runnable quitAction, Runnable saveAction) {
        this(quitAction, saveAction, null);
    }

    public HostPage(Runnable quitAction, Runnable saveAction, Consumer<String> evalAction) {
        this.evalAction = evalAction;
        this.action = name -> {
            if ("Quit".equals(name) && quitAction != null) {
                javax.swing.SwingUtilities.invokeLater(quitAction);
            } else if (("SaveUICookies".equals(name) || "SaveHighScoreCookies".equals(name))
                    && saveAction != null) {
                javax.swing.SwingUtilities.invokeLater(saveAction);
            }
        };
        this.navigator = new Navigator();
    }

    @Override
    public Object call(String methodName, Object... args) {
        action.accept(methodName);
        return null;
    }

    @Override
    public Object eval(String expression) {
        // The original page's Help button runs window.open('Web/help.html').
        if (expression != null && expression.contains("help.html") && evalAction != null) {
            evalAction.accept("help.html");
        }
        return null;
    }

    @Override
    public Object getMember(String name) {
        return "navigator".equals(name) ? navigator : null;
    }

    @Override
    public void setMember(String name, Object value) {}

    @Override
    public void removeMember(String name) {}

    @Override
    public Object getSlot(int index) {
        return null;
    }

    @Override
    public void setSlot(int index, Object value) {}

    private static final class Navigator extends JSObject {
        @Override public Object call(String methodName, Object... args) { return null; }
        @Override public Object eval(String expression) { return null; }
        @Override public Object getMember(String name) {
            return "appVersion".equals(name) ? "MSIE 6.0" : null;
        }
        @Override public void setMember(String name, Object value) {}
        @Override public void removeMember(String name) {}
        @Override public Object getSlot(int index) { return null; }
        @Override public void setSlot(int index, Object value) {}
    }
}
