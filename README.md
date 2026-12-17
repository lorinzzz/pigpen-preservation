# Pig Pen — standalone Java host

A replacement host/driver for the 1999 WildTangent Java game **Pig Pen**
("[Pig Pen]" is a trademark of its respective owner). The original game ran as
a Java applet inside the WildTangent Web Driver browser plug-in. This project
reimplements that host in plain Java so the original game classes can run on a
modern JDK, without the browser plug-in or the WildTangent DLLs.

> **What this repository contains — and what it does not**
>
> Only the **new host code** written for this project is included here: the
> replacement `wildtangent.webdriver` backend (2D painter, software 3D
> renderer, Java Sound audio, Swing shell) and a `netscape.javascript.JSObject`
> compatibility shim.
>
> It does **not** contain the original game. The original Java classes,
> artwork, audio, mazes, meshes, the WildTangent API JAR and the original
> installer are **not** part of this repository. To run the game you need your
> own legally obtained copy of the original game files.
>
> The original game, its code, artwork, sound and trademarks belong to
> WildTangent and its licensors. This is an independent, unaffiliated
> preservation/interoperability project. See [Rights](#rights).

## Why this exists

The original 1999 game was a Java applet that depended on a Windows-only
browser plug-in (`wildtangent.webdriver`). The plug-in and its DLLs no longer
run on modern systems. This host provides the same API surface that the game
calls, so the original (unmodified) game bytecode can still be executed on a
current JDK.

The host is independently written new code. Its behaviour was derived by
studying the original applet's API usage and testing against the original
bytecode for interoperability; it is not a copy of WildTangent's driver.

## Layout

| Path | What it is |
| --- | --- |
| `rebuild/host/src/pigpen/host/` | The standalone host: WT API backend, 2D painter, software 3D rasterizer, audio, Swing shell, verification tools |
| `rebuild/host/src/wildtangent/webdriver/wt3dLib.java` | Compatibility stub that shadows the original driver factory class |
| `rebuild/host/README.md` | Host overview and implementation notes |
| `rebuild/stub/` | `netscape.javascript.JSObject` compatibility shim for modern JDKs |
| `.gitignore` | Ignore rules for original game files and local build output |

The host expects the following (not included here) when you run it with your
own copy of the game:

- the original game classes (or a JAR built from them),
- the WildTangent API interfaces (`wildtangent.jar`), and
- an asset folder containing the game's assets.

## Requirements

- **JDK 17–25** (the host targets Java 17; the original game classes need
  `java.applet`, removed in JDK 26).

## Using it with your own copy

Copy the host sources next to your own copy of the original game, compile the
host against your `wildtangent.jar` and game classes with `javac`, and run the
game as described in `rebuild/host/README.md`. The repository does not include
the original game classes, API JAR, assets or a working distribution.

## Rights

The original game and all of its assets, code and trademarks remain the
property of WildTangent and/or its licensors. This repository does not
redistribute them and grants no rights to them. Nothing here is legal advice;
if you intend to use this with original game files, make sure you have the
right to do so in your jurisdiction. This project is unaffiliated with and not
endorsed by WildTangent.

Original game files are deliberately absent from this repository's history as
well.
