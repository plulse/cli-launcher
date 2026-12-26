#!/bin/bash
# Says whether GitHub has already tested the code that is here:
#   passed <commit>   that commit has the same code, and passed on some branch
#   running <run>     the same code is being tested now
#   (nothing)         neither
# The code itself is compared, so it doesn't matter how a commit got here. Text, VERSION and BUILD don't count,
# and neither does CLI Watch, which watch.yml tests.
# It looks at the last 100 runs. Older code is simply tested again. Needs the full history, and gh.
set -eu
cd "$(dirname "$0")/.."
REPO=${GITHUB_REPOSITORY:-}; [ -n "$REPO" ] || REPO='{owner}/{repo}'
RUNS=$(gh api "repos/$REPO/actions/workflows/test.yml/runs?event=push&per_page=100" --jq '.workflow_runs[] | "\(if .status == "completed" then .conclusion else "running" end) \(.id) \(.head_sha)"')
same() { git cat-file -e "$1^{commit}" 2>/dev/null && git diff --quiet "$1" HEAD -- . ':(exclude,glob)**/*.md' ':(exclude)VERSION' ':(exclude)BUILD' ':(exclude)watch' ':(exclude).github/workflows/watch.yml'; }
while read -r S ID C; do if [ "$S" = success ] && same "$C"; then echo "passed $C"; exit; fi; done <<< "$RUNS"
while read -r S ID C; do if [ "$S" = running ] && same "$C"; then echo "running $ID"; exit; fi; done <<< "$RUNS"
