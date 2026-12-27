![Sliver: A quiet Android launcher.](docs/banner.png)

# Sliver

Sliver (`app.sliver.launcher`) is a minimal open source home launcher for Android 9 and newer, built with Kotlin, Jetpack Compose, and Material 3. It is about 3.7 MB, comes in English and Romanian, and has no ads, analytics, or accounts.

## Features

- **Home screen**: clock, date (tap the date for the calendar), alignment, pinned favorites, optional weather (manual city search or opt-in automatic location, with a saved locations list you can rearrange; tap the weather line for the 5-day forecast), and optional device stats (battery, free RAM, free storage, uptime).
- **Updates** (optional, off by default): checks GitHub releases for a newer Sliver and, in Automatic mode, downloads and installs it; a small line on the home screen tells you when an update is available. Every downloaded APK is checked by SHA-256 and by its signing certificate before installing.
- **App list**: list or grid layout, four presets (Text, Circles, Squares, Terminal), letter icons (one or two letters, custom glyph, shape, border, fill), alphabetical or recent-install sort, letter index, recent or new top row, automatic folders, and work profile apps.
- **Search**: diacritic-insensitive search with optional auto-keyboard, auto-open on a single result, or auto-open on a clear best match after 3, 4, or 5 characters.
- **Typography and theme**: bundled Inter variable font plus system, monospace, and serif; per-surface size, weight, and spacing; light, dark, or system theme; wallpaper dimming; and Material You colors on Android 12+.
- **Gestures**: 5 zones and 12 single- and two-finger gestures for apps, drawer, search, hidden apps, notifications, screen lock, settings, clock, or flashlight.
- **App menu**: long-press any app to pin to home, rename, change its icon letters, hide, open App info, or uninstall.
- **Hidden apps**: separate drawer opened by gesture or secret word, optional biometric or device credential lock, and screenshot blocking while open. Hiding keeps apps out of sight and is not a security measure.
- **Daily wallpaper** (optional, off by default): daily rotation from Wikimedia Commons, Openverse, Metropolitan Museum of Art, a local folder, or offline generated art, with styles, tone matching, Wi-Fi only mode, and image credits; the same image can be used on the home and lock screens.

## Install and setup

Sideload the APK (about 3.7 MB) or build from source on Android 9 or newer.

On first launch, a 6-step setup guide covers default Home app, style preset, optional weather city, optional screen lock, optional notification dots, and default gestures. You can run it again from Settings -> Access.

- **Screen lock (Accessibility, optional)**: lets a gesture lock the screen while keeping fingerprint unlock working, and serves as a fallback for opening the notification shade. Sliver cannot read screen content.
- **Notification dots (Notification access, optional)**: shows a dot on apps with active notifications, using only app package and profile info without reading notification text.
- **Android 13+ restricted settings**: for sideloaded APKs, Android blocks Accessibility and Notification access by default. Tap the blocked switch, close the warning, open Sliver's App info, tap the corner menu, choose **Allow restricted settings**, then return and turn the switch on.

## Privacy

Sliver collects no analytics, telemetry, or crash reports, shows no ads, and disables cloud backup and device transfer. `ACCESS_COARSE_LOCATION` is optional and is requested only when automatic location is turned on. Location is read only while Sliver's home screen or settings are visible, and it is rounded to about 1 km before being sent to Open-Meteo. Android's own geocoder supplies the city name and may contact its provider (often Google). The saved locations history stays on the device.

All network traffic is opt-in, HTTPS-only, and limited to fixed host allowlists with no user identifiers or cookies:

- **Weather** (only after choosing a city or turning on automatic location): `geocoding-api.open-meteo.com`, `api.open-meteo.com`
- **Updates** (off by default; requests happen when turned on in Settings or when you tap Check now): `api.github.com`, `github.com`, and `release-assets.githubusercontent.com` for the APK itself. No identifiers are sent.
- **Daily wallpaper** (off by default, Wi-Fi only by default, online sources only):
  - APIs: `commons.wikimedia.org`, `api.openverse.org`, `collectionapi.metmuseum.org`
  - Images: `upload.wikimedia.org`, `thumb.wikimedia.org`, `cdn.stocksnap.io`, `images.rawpixel.com`, `live.staticflickr.com`, `images.metmuseum.org`
  - Local folder and generated wallpapers work offline.

When a secret word is set, drawer search asks the keyboard not to learn or suggest what you type.

## Permissions

- `INTERNET`: optional weather and online daily wallpaper requests.
- `SET_WALLPAPER`: applies daily wallpapers when enabled.
- `ACCESS_NETWORK_STATE`: checks connectivity and unmetered Wi-Fi for daily wallpaper.
- `EXPAND_STATUS_BAR`: opens the notification shade from a gesture.
- `REQUEST_DELETE_PACKAGES`: asks Android to show its uninstall dialog from the app menu.
- `REQUEST_INSTALL_PACKAGES`: lets you allow Sliver to install updates yourself in Android settings, and lets Android confirm an update install.
- `UPDATE_PACKAGES_WITHOUT_USER_ACTION`: on Android 12 and newer, lets a downloaded update install silently while the device is idle in Automatic mode, after its SHA-256 checksum and signing certificate have been verified.
- `USE_BIOMETRIC`, `USE_FINGERPRINT`: merged in by `androidx.biometric`, used only for the optional unlock of hidden apps.
- `ACCESS_COARSE_LOCATION`: optional, requested only when automatic location is turned on, read only while Sliver's home screen or settings are visible, and rounded to about 1 km before being sent to Open-Meteo.
- Optional Accessibility and Notification access: screen lock, notification shade fallback, and notification dots.

No camera, contacts, or storage permissions are requested.

## Build

Build with JDK 21, Android SDK Platform 37.0 and Build Tools 37.0.0:

```sh
./gradlew :core:test :app:testDebugUnitTest :app:lintRelease :app:assembleRelease
```

Release is minified and resource-shrunk. It is unsigned unless `~/.config/sliver/signing.properties` supplies `storeFile` (absolute or relative to that directory), `storePassword`, `keyAlias`, and `keyPassword`. Do not put keys or credentials in the checkout.

## Author

Dan Mutu, [adcelerum.ro](https://adcelerum.ro).

## License and credits

Sliver is GPL-3.0-or-later. See [LICENSE](LICENSE).

Inter is distributed under the [SIL Open Font License](app/src/main/res/raw/inter_ofl.txt). Weather data is provided by Open-Meteo.
