# Frame Mac Now Playing bridge

This optional macOS menu bar app shares Apple Music or Spotify playback details with Frame and can host a virtual Mac display stream for the tablet. Both use the local network. When Spotify is playing, the helper fetches the album image from the artwork URL Spotify provides; it does not send the track title or artist to an artwork lookup service.

## Build and run

1. On your Mac, open Terminal in this folder and run `sh build.sh`.
2. Quit any older Frame Mac helper that is already running, then open `build/Frame Now Playing.app`. Only one helper can listen on port 49780. On first use, macOS asks whether it may control Apple Music or Spotify; allow it for the player you use.
3. In the menu bar, copy the bridge address and pairing token.
4. In Frame Settings, open **Mac connection** and enter both values. Keep the Mac and tablet on the same Wi-Fi network.
5. In Frame, open the **Display** tab and connect. Frame asks the helper to create a 1920 × 1200 virtual display, then starts the authenticated stream. macOS may ask for Screen Recording permission; allow it and retry if the first start fails.

The helper supports Apple Music and Spotify through their macOS scripting interfaces. The app must be running on the Mac while Frame is open. Artwork is requested only when the track changes. Apple Music artwork is read locally when the app exposes it; Spotify artwork is fetched directly from Spotify. Frame receives a 512-pixel cover image over the local network. In Frame Settings, **Mac audio** controls whether the player volume slider changes the Mac or the tablet.

Track metadata, playback commands, and display frames stay on the local network. The existing pairing token protects the bridge, and a separate 32-byte token authenticates the display stream. The stream itself is not encrypted, so use a trusted private network. Use the `.local` address shown by the helper rather than a public IP address.

The display is created using SideScreen's MIT-licensed host pipeline and macOS's undocumented `CGVirtualDisplay` API. This API may change after a macOS update. See [`../third_party/sidescreen/NOTICE.md`](../third_party/sidescreen/NOTICE.md) for attribution and license details.
