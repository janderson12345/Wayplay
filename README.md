# Video Player

An Android app, in Kotlin, that shows an OpenStreetMap map of where you are on Android Auto, and plays the films and
shows on your own Plex and Jellyfin servers, on the phone and on the Android Auto screen while parked.

## What it does

- **Map on Android Auto:** an OpenStreetMap map centered on the phone's location, registered with Android Auto as a
  navigation app. Pan, pinch or double-tap to zoom, zoom buttons and recenter. It asks for location permission on the
  car screen, or in the phone app when Android won't show the prompt from the car; the map picks it up as soon as it is
  granted.
- **Two windows, switched by motion:** while the car is moving, the map fills the car screen. Once the phone has been
  still for a few seconds, the car screen switches to the video side: the library on the head unit when nothing is
  loaded (servers, what was left halfway, folders and films, with posters), or the film already loaded shown over the
  map surface. A button on the video window reopens the library to choose another film. If the car starts moving, the
  location goes missing or stale, or location permission is turned off, the map comes straight back and the video
  pauses; stopping brings the video back and it carries on. A film started on the phone shows in the same window.
- **Start screen:** a tile for each server added and one to add a server.
- **Signing in** is by code, so no password is typed in the app: Quick Connect for Jellyfin, plex.tv/link for Plex.
- **Library:** what was left halfway, then the film and series libraries, with posters.
- **Player:** ExoPlayer, full screen, with subtitles, the next episode, and the place kept on the server.
  With the app off the screen the sound goes on, with its buttons among the notifications; Back stops it.
  A file the phone can play comes as it is; otherwise the server converts it. At most 8 Mbps, about 3.5 GB an hour.

## Good to know

- **Video is parked only.** Android Auto closes the video screens when the car moves. That is its safety rule, and
  the video player doesn't work around it. The map is a navigation app, so it is meant to stay open while driving.
  The car library and the video shown in place of the map are gated the same way: they need fresh location fixes below
  about 5 km/h for a few seconds, and the map comes back and playback pauses as soon as the car moves or its location
  is lost, stale or not permitted. Screens that run the app themselves, such as a tablet, aren't affected.
- **The map needs location and internet.** Without location permission the map still shows, but not where you are.
  Map tiles come from OpenStreetMap's public tile servers as you drive and are cached in the app's folders; the map
  credits OpenStreetMap on screen.
- **Android Auto and video apps:** Google's pages list [games as the only parked category](https://developer.android.com/training/cars/parked/auto),
  with [video in beta](https://developer.android.com/training/cars/parked/video). In the Desktop Head Unit, with a phone
  on Android 17, the app is listed and plays. In a real car it's untested, and may need installing from Google Play.
- **Plain http only at home.** `Address.kt` refuses it for internet addresses, and Plex servers are only reached
  over https. The sign-ins are kept in the app's private storage and left out of backups.
- **Removing a Plex server** only takes it off the app. To end the sign-in too: plex.tv > Authorized Devices.

## The code

`Source.kt` is what the screens know of a server; `Jellyfin.kt` and `Plex.kt` implement it. `Servers.kt` keeps the
servers added. `CustomAutoService.kt` owns the one player; `PlayerActivity.kt` is its screen.

For the map, `MapCarAppService.kt` is Android Auto's way in; `MapSession.kt` keeps the surface and location alive
across screens and asks for location permission; `MapScreen.kt` switches between the map, video and library windows
and adds the map's pan, recenter, zoom and library buttons; `CarLibrary.kt` is the head unit's server, folder and
film browser; `MapLocationTracker.kt` reads the phone's location; and `MapSurfaceRenderer.kt` draws the osmdroid map
on the car's surface, starts the chosen film in `CustomAutoService` and switches the surface to the player's video
while `ParkedVideoGate.kt` says the car is safely parked.

## Build

Open this folder in Android Studio, plug in the phone and press **Run**. From PowerShell, with `JAVA_HOME` set to
a JDK 17 and the Android SDK's folder in `local.properties` (`sdk.dir=...`):

```
.\gradlew.bat assembleDebug lintDebug testDebugUnitTest
```

To run the same checks before each push: `git config core.hooksPath .githooks`

## How changes are made

Each change gets its own branch and pull request, and is merged into `main` once CI passes.
