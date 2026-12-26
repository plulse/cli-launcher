#!/bin/sh
# Go back to an old release:  ./undo.sh 1.0.0 1.0.3
# This makes 1.0.3 with the code of 1.0.0. Nothing is deleted, so the undo can be undone too.
set -eu
cd "$(dirname "$0")"
OLD=${1:?release to go back to}; NEW=${2:?new version number}
git rev-parse -q --verify "refs/tags/v$OLD" >/dev/null || { echo "There is no v$OLD. Releases:"; git tag; exit 1; }
[ -z "$(git status --porcelain)" ] || { echo "Commit or drop your changes first."; exit 1; }
git rm -rq --cached app design && rm -rf app/src app/build.gradle.kts design
# Its tests go with it, or they would look for what the old code doesn't have.
for d in notes-format answers phone; do
  git rm -rq --cached --ignore-unmatch $d; rm -rf $d
  if git cat-file -e "v$OLD:$d" 2>/dev/null; then git checkout -q "v$OLD" -- $d; fi
done
git checkout -q "v$OLD" -- app design build.gradle.kts settings.gradle.kts gradle.properties
grep -q flavorDimensions app/build.gradle.kts || { echo "$OLD was built in another way, so it can't be released with this script as it is."; git reset -q --hard; exit 1; }
# GitHub has not seen this commit yet. The release workflow tests it before it publishes.
UNTESTED=1 exec ./release.sh "$NEW" "Back to $OLD"
