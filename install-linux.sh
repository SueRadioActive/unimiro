#!/usr/bin/env bash
# Installs Unimiro for the current user on Linux (tested target: Linux Mint / Cinnamon):
#   - the program   -> ~/.local/share/unimiro
#   - launcher      -> ~/.local/share/applications/unimiro.desktop (shows up in the menu, can be pinned to the panel)
#   - icon          -> ~/.local/share/icons/hicolor/256x256/apps/unimiro.png
#   - config        -> ~/.config/unimiro/unimiro.properties (only if it does not exist yet)
# It does NOT add Unimiro to the autostart.
#
# Usage: ./install-linux.sh [--no-build] | --uninstall
# Quit a running Unimiro first (right-click the tray icon > Quit): replacing the program files under a
# running instance breaks it, so the script refuses to continue while one is running.
set -euo pipefail

usage() { echo "Usage: $0 [--no-build] | --uninstall" >&2; }
case "${1:-}" in
  ""|--no-build|--uninstall) ;;
  -h|--help) usage; exit 0 ;;
  *) usage; exit 2 ;;
esac

cd "$(dirname "$(readlink -f "$0")")"

DATA_HOME="${XDG_DATA_HOME:-$HOME/.local/share}"
CONFIG_HOME="${XDG_CONFIG_HOME:-$HOME/.config}"
PREFIX="$DATA_HOME/unimiro"
DESKTOP_FILE="$DATA_HOME/applications/unimiro.desktop"
ICON_FILE="$DATA_HOME/icons/hicolor/256x256/apps/unimiro.png"
CONFIG_FILE="$CONFIG_HOME/unimiro/unimiro.properties"

refresh_caches() {
  command -v update-desktop-database >/dev/null && update-desktop-database "$DATA_HOME/applications" 2>/dev/null || true
  command -v gtk-update-icon-cache >/dev/null && gtk-update-icon-cache -q -f -t "$DATA_HOME/icons/hicolor" 2>/dev/null || true
}

# Is a Unimiro (tray, camera, console) running from any install or from the build directory?
if pgrep -f 'dev\.unimiro\.MainKt' >/dev/null; then
  echo "Unimiro is running. Quit it first (right-click the tray icon > Quit), then run this script again." >&2
  exit 1
fi

if [[ "${1:-}" == "--uninstall" ]]; then
  rm -rf "$PREFIX"
  rm -f "$DESKTOP_FILE" "$ICON_FILE"
  refresh_caches
  echo "Unimiro removed. The config $CONFIG_FILE was kept."
  exit 0
fi

BUILD=1
[[ "${1:-}" == "--no-build" ]] && BUILD=0

# The program needs Java 17 or newer.
if ! command -v java >/dev/null; then
  echo "Java not found. Install it first, e.g.: sudo apt install default-jre" >&2
  exit 1
fi
JAVA_MAJOR=$(java -version 2>&1 | sed -n '1s/[^"]*"\([0-9]*\).*/\1/p')
if [[ -z "$JAVA_MAJOR" || "$JAVA_MAJOR" -lt 17 ]]; then
  echo "Java 17 or newer is required (found: ${JAVA_MAJOR:-unknown})." >&2
  exit 1
fi

if [[ $BUILD -eq 1 ]]; then
  echo "Building..."
  ./gradlew installDist -q
fi
[[ -x build/install/unimiro/bin/unimiro ]] || { echo "build/install/unimiro not found; run without --no-build." >&2; exit 1; }

echo "Installing to $PREFIX"
rm -rf "$PREFIX"
mkdir -p "$PREFIX"
cp -r build/install/unimiro/. "$PREFIX/"

mkdir -p "$(dirname "$ICON_FILE")" "$(dirname "$DESKTOP_FILE")" "$(dirname "$CONFIG_FILE")"
"$PREFIX/bin/unimiro" --icon-png "$ICON_FILE"

cat > "$DESKTOP_FILE" <<DESKTOP
[Desktop Entry]
Type=Application
Name=Unimiro
Comment=Printer status in the system tray
Exec="$PREFIX/bin/unimiro" --tray
Icon=unimiro
Terminal=false
Categories=Utility;
Keywords=printer;3d;resin;
DESKTOP

if [[ ! -e "$CONFIG_FILE" ]]; then
  cp unimiro.properties.example "$CONFIG_FILE"
  echo "Created $CONFIG_FILE (set printer.ip there if you like)."
fi

refresh_caches
echo "Done. Start 'Unimiro' from the menu; right-click it there to add it to the panel."
if ! command -v mpv >/dev/null && ! command -v ffplay >/dev/null && ! command -v vlc >/dev/null; then
  echo "Note: the camera view needs a video player: sudo apt install mpv"
fi
