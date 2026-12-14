#!/bin/sh
# Copies the page to public/ and writes the map key from the environment; the key stays out of the repo.
set -eu
cd "$(dirname "$0")"
case "${GOOGLE_PLACES_KEY:-}" in *[!A-Za-z0-9_-]*) echo "GOOGLE_PLACES_KEY has characters a key can't have" >&2; exit 1;; esac
[ -n "${GOOGLE_PLACES_KEY:-}" ] || echo "warning: GOOGLE_PLACES_KEY is not set, the map won't load" >&2
rm -rf public
mkdir public
cp -R index.html app.js style.css icon.svg duke.webp fonts public/
printf 'window.MAPS_KEY = "%s";\n' "${GOOGLE_PLACES_KEY:-}" > public/config.js
