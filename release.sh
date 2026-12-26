#!/bin/sh
# Build, commit and tag a release:  ./release.sh 1.0.1 "What changed"
# The tests are not run here. GitHub runs them on every push, and won't publish anything that has not passed.
# Without the signing files it only writes the version and notes, and GitHub does the building and signing.
set -eu
cd "$(dirname "$0")"
V=${1:?version, such as 1.0.1}; NOTES=${2:?what changed}
echo "$V" | grep -Eq '^[0-9]+\.[0-9]+\.[0-9]+$' || { echo "Version must look like 1.0.1"; exit 1; }
if git rev-parse -q --verify "refs/tags/v$V" >/dev/null; then echo "v$V already exists"; exit 1; fi
# New features go up by 0.1, fixes by 0.0.1.
LAST=$(git tag -l 'v*' | sed 's/^v//' | sort -V | tail -1)
IFS=. read -r X Y Z <<END
$LAST
END
case "$V" in "$X.$((Y + 1)).0" | "$X.$Y.$((Z + 1))") ;; *) echo "After $LAST comes $X.$((Y + 1)).0 for new features or $X.$Y.$((Z + 1)) for fixes."; exit 1 ;; esac
B=$(($(git log --all --format= -p -- BUILD | sed -n 's/^+\([0-9][0-9]*\)$/\1/p' | sort -n | tail -1) + 1))
git add -A && git diff --cached --quiet || git commit -qm "$NOTES"
# Set UNTESTED=1 to go on anyway: the release workflow still won't publish anything that fails.
if [ -z "${UNTESTED:-}" ]; then
  T=$(gh api "repos/{owner}/{repo}/actions/workflows/test.yml/runs?branch=main&event=push&per_page=1" --jq '.workflow_runs[0].conclusion' 2>/dev/null || true)
  [ "$T" = success ] || { echo "The newest Test of main on GitHub has not passed. Push, wait for Test, then try again."; exit 1; }
fi
echo "$V" > VERSION; echo "$B" > BUILD
printf '## %s (build %s), %s\n%s\n\n' "$V" "$B" "$(date +%F)" "$NOTES" | cat - CHANGELOG.md > CHANGELOG.new
if [ -f signing.properties ] && ! gradle -q --parallel --configuration-cache assembleFullRelease; then rm CHANGELOG.new; git checkout -q VERSION BUILD; echo "Not released: the build failed."; exit 1; fi
mv CHANGELOG.new CHANGELOG.md
mkdir -p dist
[ ! -f signing.properties ] || cp app/build/outputs/apk/full/release/app-full-release.apk "dist/cli-launcher-$V-full.apk"
git add -A && git commit -qm "Release $V" ${TRAILER:+-m "$TRAILER"} && git tag -a "v$V" -m "$NOTES"
git bundle create -q dist/cli-launcher-history.bundle --all
echo "$V, build $B, is ready. Push main and run the Release workflow."
