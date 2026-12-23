#!/bin/sh
# Test, build, commit and tag a release:  ./release.sh 1.0.1 "What changed"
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
[ -f signing.properties ] || { echo "signing.properties is missing. Restore the signing key backup first: an APK signed with a new key can't update the installed app."; exit 1; }
B=$(($(git log --all --format= -p -- BUILD | sed -n 's/^+\([0-9][0-9]*\)$/\1/p' | sort -n | tail -1) + 1))
git add -A && git diff --cached --quiet || git commit -qm "$NOTES"
echo "$V" > VERSION; echo "$B" > BUILD
printf '## %s (build %s), %s\n%s\n\n' "$V" "$B" "$(date +%F)" "$NOTES" | cat - CHANGELOG.md > CHANGELOG.new
if ! gradle -q --parallel --configuration-cache testFullDebugUnitTest testBasicDebugUnitTest assembleRelease; then rm CHANGELOG.new; git checkout -q VERSION BUILD; echo "Not released: tests or build failed."; exit 1; fi
mv CHANGELOG.new CHANGELOG.md
mkdir -p dist && for E in full basic; do cp "app/build/outputs/apk/$E/release/app-$E-release.apk" "dist/cli-launcher-$V-$E.apk"; done
git add -A && git commit -qm "Release $V" ${TRAILER:+-m "$TRAILER"} && git tag -a "v$V" -m "$NOTES"
git bundle create -q dist/cli-launcher-history.bundle --all
echo "Released $V, build $B: dist/cli-launcher-$V-full.apk and -basic.apk"
