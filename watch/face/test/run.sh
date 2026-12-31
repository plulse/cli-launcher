#!/bin/bash
# Builds CLI Face and tests it, like ../test/run.sh does for CLI Watch, with the same tools, node and Chrome. Pictures land in build/shots.
set -eu
cd "$(dirname "$0")/.."
OUT=$(mktemp); PROGRAM=$(mktemp); trap 'rm -f "$OUT" "$PROGRAM"' EXIT
gcc -std=c11 -Wall -Wextra -Werror -fsanitize=address,undefined -g test/text.c src/c/text.c -o "$PROGRAM"
"$PROGRAM"
rm -rf build
pebble build > "$OUT" 2>&1 || { cat "$OUT"; exit 1; }
grep -E "size of resources|footprint" "$OUT"
# The font's licence travels with the face.
APP=build/cli-face-$(sed -n 's/^  "version": "\(.*\)",$/\1/p' package.json).pbw
mv build/face.pbw "$APP"
python3 - "$APP" ../../licences/Hack.md <<'END'
import sys, zipfile
with zipfile.ZipFile(sys.argv[1], 'a') as z: z.writestr('LICENCES.txt', open(sys.argv[2]).read())
END
node test/settings.js
"$(uv tool dir)/pebble-tool/bin/python" -W ignore test/emulator.py
