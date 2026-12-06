git: warning: confstr() failed with code 5: couldn't get path of DARWIN_USER_TEMP_DIR; using /tmp instead
git: error: couldn't create cache file '/tmp/xcrun_db-9Q5H2xTr' (errno=Operation not permitted)
git: warning: confstr() failed with code 5: couldn't get path of DARWIN_USER_TEMP_DIR; using /tmp instead
git: error: couldn't create cache file '/tmp/xcrun_db-aETaaaTL' (errno=Operation not permitted)
# Frame

Frame is an Android tablet smart-display launcher with an Echo Show-inspired home screen. It brings a photo backdrop, clock, weather, media controls, app shortcuts, and user-added web apps into one interface.

Frame is an independent project and is not affiliated with or endorsed by Amazon.

## Features

- Full-screen home screen with a clock and a rotating photo backdrop.
- Reads photos from the device's `Pictures/Frame/` folder after photo access is granted.
- Optional current weather for a city entered in Settings. Weather data comes from Open-Meteo; the entered city is sent to Open-Meteo's geocoding service and forecast API.
- Media controls for active Android media sessions, including play/pause, previous/next, seek, and system media volume. Notification access is needed to discover media sessions.
- A configurable app grid with long-press removal.
- User-added web app shortcuts that open in a full-screen WebView. Web app icons use the site's `/favicon.ico` when available, with an optional uploaded image.
- Optional 12-hour clock display and a setting to show or hide the weather card.

## AirPlay receiver companion

Frame does not implement the AirPlay protocol or include another project's code. For AirPlay receiving, see [AirPlay Receiver for Android](https://github.com/jqssun/android-airplay-server), a separate public project licensed under GPL-3.0. Linking to that project does not change Frame's license; its code is not bundled here. Frame is not affiliated with Apple or the AirPlay Receiver project.

## Build

1. Open this project in Android Studio.
2. Install the Android SDK platform and build tools required by the project (compile SDK 37).
3. Build the `app` debug variant, or run `./gradlew :app:assembleDebug` from the project root.

The minimum Android version is API 24 (Android 7.0). Gradle downloads the Android Gradle Plugin and library dependencies on the first build.

## Permissions and data

- **Photos and videos:** used to find and display images in `Pictures/Frame/`. Photos remain on the device.
- **Internet:** used to load web apps and retrieve weather conditions from Open-Meteo. The city entered for weather is sent to Open-Meteo for geocoding and forecasting. Websites opened as web apps receive their normal WebView network requests.
- **Notification access:** used to read active media session metadata and expose playback controls. It is optional and can be granted in Android Settings.

Frame does not require an account or an API key.

## License

Frame is available under the MIT License. See [LICENSE](LICENSE).
