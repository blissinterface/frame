#!/bin/sh
set -eu

ROOT="$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)"
APP="$ROOT/build/Frame Now Playing.app"
CONTENTS="$APP/Contents"
mkdir -p "$CONTENTS/MacOS"
cp "$ROOT/Info.plist" "$CONTENTS/Info.plist"
swiftc -parse-as-library -swift-version 5 -O -framework AppKit -framework Network -framework SwiftUI \
  "$ROOT/FrameNowPlaying/FrameNowPlayingApp.swift" \
  -o "$CONTENTS/MacOS/FrameNowPlaying"
printf 'Built %s\n' "$APP"
