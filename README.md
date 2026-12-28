# Wayplay

An Android app, in Kotlin, that plays the films and shows on your own Plex and Jellyfin servers, on the phone and on
the Android Auto screen.

> [!WARNING]
> **This version does not check whether the car is parked.** Film can stay on the car's screen while you drive. The
> parked check (`ParkedVideoGate.kt`) and location updates are commented out, and the app treats the car as always
> parked. Because Wayplay registers with Android Auto as a navigation app, not a video app, don't count on Android
> Auto to hide the film either.
>
> **Do not use it on the car's screen while driving.** Video in the driver's view is distracting enough to kill
> someone, and is illegal in many places. Start a film there only when parked, and stop it before you move.
>
> For passengers on the move, use a phone or tablet that the driver can't see.

## What it does

- **Servers:** add or remove as many Plex and Jellyfin servers as you like, from the phone or the car screen.
- **Signing in** is by code, so no password is typed in the app: Quick Connect for Jellyfin, plex.tv/link for Plex.
- **Library:** what was left halfway, then the film and series libraries, with posters. With one server saved, the
  phone opens its library directly, and Back returns to the servers.
- **Phone player:** ExoPlayer, full screen, with subtitles, the next episode, and the place kept on the server. With
  the app off the screen the sound goes on, with its buttons among the notifications.
- **Car player:** pause, skip back and forward, audio and subtitle tracks, and a button to reopen the library.
- **Formats:** a file the phone can play comes as it is; otherwise the server converts it. At most 8 Mbps, about
  3.5 GB an hour.

## Good to know

- **The map is not in use.** Wayplay still contains an OpenStreetMap map and asks Android Auto for a navigation app's
  place, but the app doesn't ask for the phone's location, so it doesn't show where you are or give directions.
- **Streaming needs a connection.** There are no downloads, so a film stops where there's no signal. Away from home,
  the server has to be reachable from the internet.
- **Real cars:** tried in Google's Desktop Head Unit simulator. No results from a real car are recorded here.
- **Plain http only at home.** `Address.kt` refuses it for internet addresses, and Plex servers are only reached
  over https. A Jellyfin server on plain http has to give the same id as before on each network the phone joins, or
  the sign-in isn't sent; someone copying that id could still get it, so https is safer. The sign-ins are kept in
  the app's private storage and left out of backups.
- **Removing a Plex server** only takes it off the app. To end the sign-in too: plex.tv > Authorized Devices.

## The code

- **Servers:** `Source.kt` is what the screens know of a server; `Jellyfin.kt` and `Plex.kt` implement it, and
  `Servers.kt` keeps the ones added.
- **Playback:** `CustomAutoService.kt` owns the one player; `PlayerActivity.kt` is its screen on the phone.
- **Car:** `MapCarAppService.kt` is Android Auto's way in, `MapSession.kt` starts the screen and `MapScreen.kt`
  chooses what it shows. `CarLibrary.kt` is the library, `CarServerSetup.kt` adds a server, `PlaybackMenu.kt` and
  `MovieOverlay.kt` are the controls, and `MapSurfaceRenderer.kt` draws on the car's surface.
- **Commented out:** `ParkedVideoGate.kt` (is the car parked?) and `MapLocationTracker.kt` (where is the phone?).

## Build

Open this folder in Android Studio, plug in the phone and press **Run**. From PowerShell, with `JAVA_HOME` set to
a JDK 17 and the Android SDK's folder in `local.properties` (`sdk.dir=...`):

```
.\gradlew.bat assembleDebug lintDebug testDebugUnitTest
```

To run the same checks before each push: `git config core.hooksPath .githooks`

## How changes are made

Each change gets its own branch and pull request, and is merged into `main` once CI passes.
