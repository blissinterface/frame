on run argv
	tell application "Finder"
		activate
		delay 1
		set layoutWindow to front window
		set current view of layoutWindow to icon view
		set toolbar visible of layoutWindow to false
		set statusbar visible of layoutWindow to false
		set bounds of layoutWindow to {100, 100, 820, 560}
		set arrangement of icon view options of layoutWindow to not arranged
		set icon size of icon view options of layoutWindow to 96
		set position of item "Frame Now Playing.app" of layoutWindow to {240, 260}
		set position of item "Applications" of layoutWindow to {590, 260}
		close layoutWindow
	end tell
end run
