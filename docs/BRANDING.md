# DumbyLuba identity — 0.9.0

Gradle project name and Android display name: **DumbyLuba**. The Android application ID is kept as `fr.luba.poc`, so the existing installation is updated and its data preserved. Internal class names, the working folder and the historical APK archives keep their existing paths.

## Visual identity

A smiling robot with a tuft of grass, built from native vectors. Forest background `#10291F`, mint shell `#A7F3B9`, green sprout `#68D991` and cream details. No external bitmap and no extra dependency.

- `app/src/main/res/drawable/dumby_mark.xml`: symbol shared by the launcher icon, the launch background before Android 12 and the intro.
- `mipmap-anydpi/ic_launcher.xml`: adaptive icon, with the monochrome mask of the Android 13 themed icons (ignored before).
- `drawable/dumby_splash_animated.xml`: animated grass and blinking eyes on the Android 12+ system splash screen.
- `ui/brand/DumbyBrand.kt`: Compose intro on the forest background (redrawn on 2026-11-04). Its first frame is the system splash: the mascot at the same place and size (288 dp box on Android 12+, the 200 dp of the launch background before), so the hand-over does not jump. The mascot then rises and shrinks to 224 dp (480 ms), the name "DumbyLuba" (34 sp semi-bold) and the tagline "Your garden, simply." fade in 8 dp under it, and a mower route crosses the lower third of the screen in five back-and-forth passes, each leaving its lawn stripe tone behind a mint dot, the robot (820 ms). About 1.3 s in all (980 ms of animation, 120 ms pause, 200 ms fade-out), then a 220 ms crossfade to the home screen. A tap anywhere skips it; no "Tap to continue" prompt, since the intro never waits. When animations are disabled in Android (animator duration scale 0), the app goes straight to the home screen. A recreation with saved state does not replay the intro. The tagline and the skip action label follow the [interface language](features/interface.md#language).
- Brand colors in code: `DumbyBrand.Forest` `#10291F`, `DumbyBrand.Mint` `#A7F3B9`, `DumbyBrand.Cream` `#F0FFF3`; lawn stripes of the intro `#1B3F2E` and `#153426`, just above the forest green.

<img src="images/startup-intro.png" alt="Startup intro: the DumbyLuba mascot above its name, a mower pass striping the lawn at the bottom" width="280">

The intro does not command the robot and waits for no network call.

## Validation

Validation at the time of 0.9.0 (the current version is the `versionName` in `app/build.gradle.kts`).


Debug build, 103 JVM tests and lint without errors. Installed and launched on the Fold SM-F971B, versionCode 28, version `0.9.0-dumbyluba`.

The home screen shows DumbyLuba and restores the cached map (7 zones). A cold start was recorded to check the animation steps and the arrival on the home screen. Local screenshots and video in `artifacts/ui/0.9.0/` (not versioned). Older Android versions and the various launchers were not checked on a device; reduced animations and recreation rely on the code guards, without a dedicated instrumented test.

Reference for the system splash resources and constraints: [Android documentation](https://developer.android.com/develop/ui/views/launch/splash-screen).
