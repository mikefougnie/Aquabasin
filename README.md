# Aquabasin

A 3D falling-piece water puzzle for Android: build walls, catch water, boil lakes for points.

Native Kotlin with OpenGL ES 2.0. No game engine and no third-party libraries in the app.

## Get the app

Every push builds an APK on GitHub. Open the **Actions** tab, pick the latest successful
run, and download **aquabasin-debug-apk** (a zip containing `app-debug.apk`). Android will ask
you to allow installs from your browser or file manager.

These are debug builds, and each run signs with a fresh key. Uninstall the old copy before
installing a newer one (this also clears high scores).

## Build it yourself

Open the folder in Android Studio, or run `./gradlew assembleDebug` with JDK 17 and the
Android SDK (API 35).

## Layout

| Path | What it holds |
| --- | --- |
| `app/src/main/java/.../Game.kt` | Rules, water flow, scoring |
| `.../GameRenderer.kt`, `Meshes.kt`, `Shaders.kt` | 3D graphics |
| `.../Controls.kt`, `MainActivity.kt` | Sliding stick, buttons, menus, high scores |
| `app/src/test` | Rule tests |
| `web/aquabasin.html` | The browser version this was ported from |
