#!/usr/bin/env bash
set -euo pipefail
# Give the .deb jpackage builds a packaged menu entry and a `bangnidraw`
# command. Gradle runs this at the end of packageDeb. Usage:
#   scripts/finish-deb.sh path/to.deb
#
# jpackage's installation script registers the menu entry with
# xdg-desktop-menu instead. That needs /usr/share/desktop-directories, which
# GNOME, KDE and Xfce bring along. With only Sway, Hyprland or i3 the folder is
# missing, the script fails and the package cannot be installed. Needs dpkg-deb.

die() { echo "finish-deb.sh: $*" >&2; exit 1; }

(($# == 1)) || die "usage: scripts/finish-deb.sh path/to.deb"
[[ -f "$1" ]] || die ".deb not found: $1"
DEB="$(realpath "$1")"

WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT
dpkg-deb -R "$DEB" "$WORK/root"
cd "$WORK/root"

# The entry keeps its file name, because launchers remember pinned apps by it.
shopt -s nullglob
entries=(opt/bangnidraw/lib/*.desktop)
launchers=(opt/bangnidraw/bin/*)
((${#entries[@]} == 1)) || die "expected one menu entry in the .deb, found ${#entries[@]}"
((${#launchers[@]} == 1)) || die "expected one launcher in the .deb, found ${#launchers[@]}"
install -d -m 0755 usr usr/bin usr/share usr/share/applications
mv "${entries[0]}" usr/share/applications/
ln -s "/${launchers[0]}" usr/bin/bangnidraw

for script in DEBIAN/postinst DEBIAN/prerm; do
  grep -q '^xdg-desktop-menu ' "$script" || die "$script no longer calls xdg-desktop-menu"
  sed -i '/^xdg-desktop-menu /d' "$script"
done

dpkg-deb --root-owner-group -b "$WORK/root" "$WORK/finished.deb" >/dev/null
cat "$WORK/finished.deb" > "$DEB"
echo "Finished ${DEB##*/}"
