# YouTube Player

An Android app, in Kotlin, for watching YouTube on the Android Auto screen while parked.

**Status:** the project is set up and builds. It shows an empty screen; there is no player yet.

## Plan

1. Basic Kotlin project. *Done.*
2. Choose how to play the video (see below) and add it.
3. The screen: the video, with play and pause, fitting any car screen shape.
4. Load and play a video.
5. Full screen.
6. Try it in Android Auto: first the Desktop Head Unit, then the car.

## Limits to design around (checked December 2026)

- **ExoPlayer can't play a YouTube link.** It needs the address of a video stream, and YouTube only gives out web
  pages. Digging the stream out breaks [YouTube's developer policies](https://developers.google.com/youtube/terms/developer-policies)
  (no scraping, no undocumented APIs). The allowed way is YouTube's own embedded player in a WebView. ExoPlayer
  is right for videos we host or own.
- **Android Auto doesn't officially take video apps yet.** Parked apps need Android 15 or higher on the phone, and
  [games are the only category supported](https://developer.android.com/training/cars/parked/auto).
  [Video is in beta](https://developer.android.com/training/cars/parked/video), for partners Google picks.
  The app declares itself to Android Auto, but whether a car lists it is untested.
- **Parked only.** Video has to stop when the car moves.

## Build

Open this folder in Android Studio, plug in the phone and press **Run**. From PowerShell, with `JAVA_HOME` set to
a JDK 17 and the Android SDK's folder in `local.properties` (`sdk.dir=...`):

```
.\gradlew.bat assembleDebug lintDebug testDebugUnitTest
```

To run the same checks before each push: `git config core.hooksPath .githooks`

## How changes are made

Each change gets its own branch and pull request, and is merged into `main` once CI passes.
