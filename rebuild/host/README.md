# Standalone WildTangent host

This directory contains an independent Java implementation of the
`wildtangent.webdriver` API used by the 1999 WildTangent game Pig Pen. It lets
the game's original applet classes run on a modern JDK without the old browser
plug-in or the WildTangent DLLs.

**The original game is not included in this repository.** To use the host you
must supply your own legally obtained copy of the original game: its Java
classes (or a JAR built from them), the `wildtangent.jar` API interfaces it was
compiled against, and the game's asset folder.

## Source layout

| File | Role |
| --- | --- |
| `src/pigpen/host/Backend.java` | WT proxy, stateful object handlers, event dispatch, frame timer |
| `src/pigpen/host/Model.java` | shared bitmap/drop/camera/stage state |
| `src/pigpen/host/ProxySupport.java` | typed proxy helper |
| `src/pigpen/host/Assets.java` | logical asset-name to image/audio file mapping |
| `src/pigpen/host/BitmapOps.java` | color key, fills, copyRect, text, lines |
| `src/pigpen/host/RenderSupport.java` | camera/viewport/drop painter |
| `src/pigpen/host/Scene3D.java` | scene graph, vectors and matrices |
| `src/pigpen/host/MeshData.java` | binary mesh loader and plane primitive |
| `src/pigpen/host/Render3D.java` | software 3D rasterizer (z-buffer, textures, lighting) |
| `src/pigpen/host/AudioClipBackend.java` | Java Sound audio clip backend |
| `src/pigpen/host/Stubs.java` | remaining no-op objects |
| `src/pigpen/host/BackendEvent.java` | WTEvent implementation |
| `src/pigpen/host/GameHost.java` | Swing window, menus, scaling, applet lifecycle |
| `src/pigpen/host/Settings.java` | user settings persistence |
| `src/pigpen/host/ProbeBackend.java`, `ProbeHost.java` | headless test helpers |
| `src/pigpen/host/Snapshot.java`, `HostPage.java` | deterministic snapshot and page helpers |
| `src/wildtangent/webdriver/wt3dLib.java` | shadows the original driver factory class |

## Building with your own game copy

The host compiles with JDK 17 (and runs through JDK 25; JDK 26 removed
`java.applet`, which the original game needs). Supply paths for your own
`wildtangent.jar` and game classes:

```powershell
javac --release 17 -cp "wildtangent.jar;pigpen-game.jar" -d host-classes `
  (Get-ChildItem rebuild/host/src -Recurse -Filter *.java).FullName
```

Run the host with the game classes, the API JAR, the `JSObject` compatibility
shim (`rebuild/stub`) and your asset folder on the class path. The exact Java
command depends on how you built the original game classes; see `GameHost`'s
`main` for its arguments. The window is resizable and shows the game in its
original 640×480 layout, scaled without changing the layout or mouse mapping.

## Notes

- The host draws the 2D game with Java2D and a software 3D rasterizer and plays
  audio through Java Sound; it performs no network access, telemetry or
  updates.
- The window has View (window size / full screen) and Level menus, and the
  original on-screen buttons work.
- 3D/audio/high-score settings are stored in `pigpen.properties`.
- `Snapshot` writes PNGs to a `snapshots/` folder in the working directory.
