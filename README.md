# Aquabasin

A 3D falling-piece water puzzle for Android: build walls, catch water, boil lakes for points.

Native Kotlin with OpenGL ES 2.0. No game engine and no third-party libraries in the app.

## Get the app

**[Download the latest version](https://github.com/mikefougnie/Aquabasin/releases/latest/download/Aquabasin.apk)** (Android 8.0 or newer)

Open the downloaded file and allow the install if Android asks.

Every push to `main` that passes its tests publishes a new release.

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
