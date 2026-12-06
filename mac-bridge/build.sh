#!/bin/sh
set -eu

ROOT="$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)"
ARCH="$(uname -m)"
APP="$ROOT/build/Frame Now Playing.app"
CONTENTS="$APP/Contents"
mkdir -p "$CONTENTS/MacOS"
cp "$ROOT/Info.plist" "$CONTENTS/Info.plist"
swiftc -parse-as-library -swift-version 5 -O \
  -target "$ARCH-apple-macosx13.0" \
  -module-cache-path "$ROOT/build/ModuleCache" \
  -I "$ROOT/SideScreenHost" \
  -Xcc "-fmodule-map-file=$ROOT/SideScreenHost/module.modulemap" \
  -framework AppKit -framework Network -framework SwiftUI -framework ScreenCaptureKit \
  -framework VideoToolbox -framework CoreMedia -framework CoreVideo -framework IOSurface \
  -framework IOKit -framework Security \
  "$ROOT/FrameNowPlaying/FrameNowPlayingApp.swift" \
  "$ROOT/FrameNowPlaying/FrameDisplayHost.swift" \
  "$ROOT/FrameNowPlaying/FrameTouchController.swift" \
  "$ROOT"/SideScreenHost/*.swift \
  -o "$CONTENTS/MacOS/FrameNowPlaying"
printf 'Built %s\n' "$APP"
