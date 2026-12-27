# Video Player

An Android app, in Kotlin, that plays the films and shows on your own Plex and Jellyfin servers, on the phone and
on the Android Auto screen while parked. It also has a tile for YouTube.

## What it does

- **Start screen:** a tile for each server added, one for YouTube, and one to add a server.
- **Signing in** is by code, so no password is typed in the app: Quick Connect for Jellyfin, plex.tv/link for Plex.
- **Library:** what was left halfway, then the film and series libraries, with posters.
- **Player:** ExoPlayer, full screen, with subtitles, the next episode, and the place kept on the server.
  With the app off the screen the sound goes on, with its buttons among the notifications; Back stops it.
  A file the phone can play comes as it is; otherwise the server converts it. At most 8 Mbps, about 3.5 GB an hour.

## Good to know

- **Parked only.** Android Auto closes the app when the car moves. That is its safety rule, and the app doesn't work
  around it. Screens that run the app themselves, such as a tablet, aren't affected.
- **Android Auto and video apps:** Google's pages list [games as the only parked category](https://developer.android.com/training/cars/parked/auto),
  with [video in beta](https://developer.android.com/training/cars/parked/video). In the Desktop Head Unit, with a phone
  on Android 17, the app is listed and plays. In a real car it's untested, and may need installing from Google Play.
- **YouTube opens in Google's app on the phone, and as its site in the car.** Android Auto doesn't let one app open
  another, so there the tile opens YouTube's mobile site inside this app, without signing in. ExoPlayer can't play
  YouTube links, and digging out the stream breaks
  [YouTube's policies](https://developers.google.com/youtube/terms/developer-policies).
- **Plain http only at home.** `Address.kt` refuses it for internet addresses, and Plex servers are only reached
  over https. The sign-ins are kept in the app's private storage and left out of backups.
- **Removing a Plex server** only takes it off the app. To end the sign-in too: plex.tv > Authorized Devices.

## The code

`Source.kt` is what the screens know of a server; `Jellyfin.kt` and `Plex.kt` implement it. `Servers.kt` keeps the
servers added. `CustomAutoService.kt` owns the one player; `PlayerActivity.kt` is its screen.

## Build

Open this folder in Android Studio, plug in the phone and press **Run**. From PowerShell, with `JAVA_HOME` set to
a JDK 17 and the Android SDK's folder in `local.properties` (`sdk.dir=...`):

```
.\gradlew.bat assembleDebug lintDebug testDebugUnitTest
```

To run the same checks before each push: `git config core.hooksPath .githooks`

## How changes are made

Each change gets its own branch and pull request, and is merged into `main` once CI passes.
