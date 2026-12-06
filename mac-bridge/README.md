# Frame Mac Now Playing bridge

This optional macOS menu bar app shares Apple Music or Spotify playback details with Frame over your local Wi-Fi. Track details and playback commands stay on that network. When Spotify is playing, the helper fetches the album image from the artwork URL Spotify provides; it does not send the track title or artist to an artwork lookup service.

## Build and run

1. On your Mac, open Terminal in this folder and run `sh build.sh`.
2. Open `build/Frame Now Playing.app`. On first use, macOS asks whether it may control Apple Music or Spotify; allow it for the player you use.
3. In the menu bar, copy the bridge address and pairing token.
4. In Frame Settings, choose **Connect Mac Now Playing** and enter both values. Keep the Mac and tablet on the same Wi-Fi network.

The helper supports Apple Music and Spotify through their macOS scripting interfaces. The app must be running on the Mac while Frame is open. Artwork is requested only when the track changes. Apple Music artwork is read locally when the app exposes it; Spotify artwork is fetched directly from Spotify. Frame receives a 512-pixel cover image over the local network. Tablet volume control continues to change the tablet's volume, not the Mac's.

Track metadata and playback commands stay on the local network. The token protects the bridge from other devices on that network. Use the `.local` address shown by the helper rather than a public IP address.
