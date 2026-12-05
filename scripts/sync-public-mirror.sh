#!/bin/bash
# Sync the committed HEAD of this private repo into the public mirror
# github.com/ech2corrosionrrd/w3ir-notepad-app (a separate checkout next to this one).
#
#   bash scripts/sync-public-mirror.sh "Commit message"      # commit in the mirror, no push
#   bash scripts/sync-public-mirror.sh "Commit message" --push
#
# Not copied: w3ir_notepad_tz.txt (internal spec). The mirror's CI runs automatically
# (public repo: Actions minutes are free), so the workflow triggers are rewritten.
set -euo pipefail
SRC="$(cd "$(dirname "$0")/.." && pwd)"
MIRROR="${W3IR_MIRROR_DIR:-$SRC/../w3ir-notepad-public}"
MSG="${1:?commit message required}"
EXCLUDE=(w3ir_notepad_tz.txt)

[ -d "$MIRROR/.git" ] || { echo "no mirror checkout at $MIRROR" >&2; exit 1; }
if [ -n "$(git -C "$SRC" status --porcelain)" ]; then
  echo "commit your changes first: the mirror gets HEAD, not the working tree" >&2; exit 1
fi

# Replace everything except .git with the tracked files of HEAD
find "$MIRROR" -mindepth 1 -maxdepth 1 ! -name .git -exec rm -rf {} +
git -C "$SRC" archive HEAD | tar -x -C "$MIRROR"
for f in "${EXCLUDE[@]}"; do rm -rf "${MIRROR:?}/$f"; done

python - "$MIRROR/.github/workflows/android.yml" <<'PY'
import sys, re, pathlib
p = pathlib.Path(sys.argv[1]); t = p.read_text(encoding="utf-8")
new = ("# Public mirror: CI runs on every push and pull request (free for public repos).\n"
       "on:\n  push:\n    branches: [main]\n  pull_request:\n  workflow_dispatch:\n")
t2, n = re.subn(r"(?ms)^name: Android CI\n.*?^on:\n  workflow_dispatch:\n", "name: Android CI\n\n" + new, t)
assert n == 1, "workflow header changed: update sync-public-mirror.sh"
p.write_text(t2, encoding="utf-8", newline="\n")
PY

cd "$MIRROR"
git add -A
git update-index --chmod=+x gradlew
if git diff --cached --quiet; then echo "mirror already up to date"; exit 0; fi
git commit -q -m "$MSG"
git log --oneline -1
if [ "${2:-}" = "--push" ]; then git push -q origin main; echo "pushed"; fi
