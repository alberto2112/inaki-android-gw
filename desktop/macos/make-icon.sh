#!/bin/sh
# Makes Inaki.icns from art/app-icon/inaki_macos.svg. Run it when the drawing changes.
# Needs rsvg-convert (brew install librsvg) and iconutil, which comes with macOS.
set -eu
cd "$(dirname "$0")"
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
set="$work/Inaki.iconset"
mkdir "$set"
for size in 16 32 128 256 512; do
    double=$((size * 2))
    rsvg-convert -w "$size" -h "$size" ../../art/app-icon/inaki_macos.svg -o "$set/icon_${size}x${size}.png"
    rsvg-convert -w "$double" -h "$double" ../../art/app-icon/inaki_macos.svg -o "$set/icon_${size}x${size}@2x.png"
done
iconutil --convert icns --output Inaki.icns "$set"
