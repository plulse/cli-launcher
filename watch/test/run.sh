#!/bin/bash
# Builds CLI Watch and tests it: first what needs no watch, then the rest on Pebble's emulator. Pictures land in build/shots.
# Needs pebble-tool and SDK 4.44: uv tool install pebble-tool==5.5.1 && pebble sdk install 4.44
set -eu
cd "$(dirname "$0")/.."
# Two files, because Linux can still be holding on to a program that has just ended, and then refuses to write over it.
OUT=$(mktemp); PROGRAM=$(mktemp); trap 'rm -f "$OUT" "$PROGRAM"' EXIT
gcc -std=c11 -Wall -Wextra -Werror -fsanitize=address,undefined -g test/lines.c src/c/lines.c -o "$PROGRAM"
"$PROGRAM"
# From nothing, because the build doesn't notice a changed font setting.
rm -rf build
pebble build > "$OUT" 2>&1 || { cat "$OUT"; exit 1; }
grep -E "size of resources|footprint" "$OUT"
# The two fonts' licences travel with the app.
APP=build/cli-watch-$(sed -n 's/^  "version": "\(.*\)",$/\1/p' package.json).pbw
mv build/watch.pbw "$APP"
python3 - "$APP" ../licences/Hack.md licences/DotGothic16.md <<'END'
import sys, zipfile
with zipfile.ZipFile(sys.argv[1], 'a') as z: z.writestr('LICENCES.txt', '\n\n'.join(open(f).read() for f in sys.argv[2:]))
END
"$(uv tool dir)/pebble-tool/bin/python" -W ignore test/emulator.py
