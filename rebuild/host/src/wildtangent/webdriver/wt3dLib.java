package wildtangent.webdriver;

import pigpen.host.Backend;
import pigpen.host.ProbeBackend;

/**
 * Shadows the original browser-driver factory. The standalone host installs a
 * Backend first; the old headless probe still works when no Backend exists.
 */
public class wt3dLib {
    public wt3dLib() {}

    public static WT getWT(Object browserObject) {
        Backend backend = Backend.current();
        return backend != null ? backend.wt() : ProbeBackend.wt();
    }
}
