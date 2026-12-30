#!/usr/bin/env bash
# Pictures for website/. The app screens come from WebsiteShots (:app:recordRoborazziDebug), map.png from the emulator,
# the flying aircraft from render_site.py: tools/website.sh FRAMES_DIR CLOUDS_DIR (both optional).
set -euo pipefail
cd "$(dirname "$0")/.."
o=website/img; mkdir -p $o/fly $o/fleet
for f in app/src/test/website/*.png; do magick "$f" -crop 1080x2340+0+0 +repage -quality 88 "$o/$(basename "$f" .png).webp" & done; wait
w=app/src/test/screenshots/widget_delayed_dark_1x.png; y=0; i=0
for s in 420x236 420x420 893x210 893x415 893x525 893x1003; do
  magick $w -crop "$s+0+$y" +repage -quality 90 $o/widget$i.webp; y=$((y + ${s#*x} + 24)); i=$((i + 1)); done
for a in a320_DLH a319_EZY b737_RYR b787_KLM a380_UAE a321_DAL a350_AFR a320_plain; do
  [ ! -f app/src/main/assets/aircraft/${a}_angle.webp ] || cp app/src/main/assets/aircraft/${a}_angle.webp $o/fleet/; done
if [ -n "${1:-}" ]; then ls "$1"/*.png | xargs -P 8 -I{} sh -c 'magick "$1" -resize 1200x -define webp:alpha-quality=80 -quality 78 "'$o'/fly/$(basename "$1" .png).webp"' _ {}; fi
if [ -n "${2:-}" ]; then for f in "$2"/*.png; do magick "$f" -resize 900x -quality 70 "$o/cloud$(basename "$f" .png).webp"; done; fi
