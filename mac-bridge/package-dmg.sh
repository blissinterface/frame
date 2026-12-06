#!/bin/sh
set -eu

ROOT="$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)"
APP="$ROOT/build/Frame Now Playing.app"
OUTPUT="$ROOT/build/Frame Now Playing.dmg"
VOLUME="Frame Companion"
WORK_DIR="$(mktemp -d "${TMPDIR:-/tmp}/frame-dmg.XXXXXX")"
WORK_DIR="$(cd "$WORK_DIR" && pwd -P)"
STAGING="$WORK_DIR/staging"
MOUNT="$WORK_DIR/mount"
READ_WRITE_DMG="$WORK_DIR/Frame Companion Read Write.dmg"

cleanup() {
	if mount | grep -Fq "$MOUNT"; then
		hdiutil detach -force "$MOUNT" || true
	fi
	rm -rf "$WORK_DIR" || true
}
trap cleanup EXIT HUP INT TERM

if [ ! -d "$APP" ]; then
	printf 'Build the Mac app first with sh mac-bridge/build.sh\n' >&2
	exit 1
fi

mkdir -p "$STAGING" "$MOUNT" "$(dirname "$OUTPUT")"
ditto "$APP" "$STAGING/Frame Now Playing.app"
ln -s /Applications "$STAGING/Applications"
hdiutil create -volname "$VOLUME" -srcfolder "$STAGING" -ov -format UDRW "$READ_WRITE_DMG"
hdiutil attach -readwrite -noverify -noautoopen -mountpoint "$MOUNT" "$READ_WRITE_DMG"
open "$MOUNT"
osascript "$ROOT/dmg-layout.applescript"
sync
hdiutil detach "$MOUNT"
hdiutil convert "$READ_WRITE_DMG" -format UDZO -imagekey zlib-level=9 -o "$OUTPUT"
printf 'Built %s\n' "$OUTPUT"
