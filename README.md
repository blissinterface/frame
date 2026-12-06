# Frame

Frame is an Android tablet smart-display launcher with an Echo Show-inspired home screen. It brings a photo backdrop, clock, weather, media controls, app shortcuts, and user-added web apps into one interface.

Frame is an independent project and is not affiliated with or endorsed by Amazon.

## Features

- Full-screen home screen with a clock and a rotating photo backdrop.
- Reads photos from the device's `Pictures/Frame/` folder after photo access is granted.
- Optional current weather for a city entered in Settings. Weather data comes from Open-Meteo; the entered city is sent to Open-Meteo's geocoding service and forecast API.
- Media controls for active Android media sessions, including play/pause, previous/next, seek, and system media volume. Notification access is needed to discover media sessions.
- Optional local network companion for Apple Music and Spotify on macOS. The Mac bridge sends track details and album art to Frame and accepts playback commands while both devices are on the same Wi-Fi.
- A Mac Display tab that receives an authenticated, hardware-decoded stream from a virtual Mac display hosted by the Frame companion.
- Optional Mac audio volume routing and a setting to hide the Mac display tab.
- A configurable app grid with long-press removal.
- User-added web app shortcuts that open in a full-screen WebView. Web app icons use the site's `/favicon.ico` when available, with an optional uploaded image.
- Optional 12-hour clock display and a setting to show or hide the weather card.

## Roadmap

- Home Assistant integration.
- Virtual display gestures.

## Prerequisites

- Android 7.0 (API 24) or later for Frame; the virtual display receiver requires Android 8.0 (API 26) or later.
- [Pixel Weather](https://www.apkmirror.com/apk/google-inc/pixel-weather/pixel-weather-1-0-20250421-759240413-release-release/) installed to open the weather app from Frame's home weather card. The linked APKMirror page provides a Google-signed APK; choose a variant compatible with your device. This is needed only for that launch action; Frame's own current-conditions widget uses Open-Meteo. The [Google Play listing](https://play.google.com/store/apps/details?id=com.google.android.apps.weather) may offer the app on supported devices.
- Optional: [AirPlay Receiver for Android](https://github.com/jqssun/android-airplay-server) to receive AirPlay streams. This is a separate app and is not bundled with Frame.

Frame does not implement the AirPlay protocol or include code from the AirPlay Receiver project, which is licensed under GPL-3.0. Frame is not affiliated with Apple or that project.

## Download

Download the latest Frame APK from [GitHub Releases](https://github.com/blissinterface/frame/releases).

## Android app source and build

1. Open this project in Android Studio.
2. Install the Android SDK platform and build tools required by the project (compile SDK 37).
3. Build the `app` debug variant, or run `./gradlew :app:assembleDebug` from the project root.

Gradle downloads the Android Gradle Plugin and library dependencies on the first build.

## Optional Mac Now Playing helper

The companion macOS helper has its own source code and build instructions in [`mac-bridge/`](mac-bridge/README.md). It supports Apple Music and Spotify playback controls, and can create a virtual display for Frame over the local network. macOS requires Screen Recording permission for the display stream. The virtual display uses macOS's undocumented `CGVirtualDisplay` API, which Apple can change in future system updates.

## Permissions and data

- **Photos and videos:** used to find and display images in `Pictures/Frame/`. Photos remain on the device.
- **Internet:** used to load web apps and retrieve weather conditions from Open-Meteo. The city entered for weather is sent to Open-Meteo for geocoding and forecasting. Websites opened as web apps receive their normal WebView network requests.
- **Notification access:** used to read active media session metadata and expose playback controls. It is optional and can be granted in Android Settings.
- **Local network:** used when the optional Mac companion is configured, to read playback details, send controls, and stream the virtual display over your home network. The display stream uses the paired token for authentication; stream contents are not encrypted. See [`mac-bridge/README.md`](mac-bridge/README.md) for setup.

Frame does not require an account or an API key.

## Screenshots

### Home

![Frame home screen](images/home.png)

### Apps

![Frame apps screen](images/apps.png)

### Media player

![Frame media player](images/media.png)

### Settings

![Frame settings screen](images/settings.png)

### Mac display

![Frame Mac display screen](images/mac-display.jpg)

## Acknowledgements

Frame includes and adapts Android protocol, codec, and utility code, plus the macOS virtual display and streaming pipeline, from [SideScreen](https://github.com/tranvuongquocdat/SideScreen) (Copyright (c) 2025 Side Screen), licensed under the MIT License. See [`third_party/sidescreen/NOTICE.md`](third_party/sidescreen/NOTICE.md) and [`third_party/sidescreen/LICENSE`](third_party/sidescreen/LICENSE) for attribution and license details.

## License

Frame is available under the MIT License. See [LICENSE](LICENSE).
