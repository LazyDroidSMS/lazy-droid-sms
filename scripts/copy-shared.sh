#!/bin/sh
# design/, backup/ and updater/ have their home in this repository. LDS Companion has identical copies.
# Run this after a change, with the folder of its repository. Its checks compare the copies with the commit that is noted there.
set -eu
target=$(cd "${1:?Usage: scripts/copy-shared.sh <folder of lds-companion>}" && pwd)
cd "$(dirname "$0")/.."
if ! grep -q '"lds-companion"' "$target/settings.gradle.kts" 2>/dev/null; then
  echo "$target isn't the repository of LDS Companion." >&2
  exit 1
fi
if [ -n "$(git status --porcelain -- design backup updater)" ]; then
  echo "Commit the changes in design/, backup/ and updater/ first." >&2
  exit 1
fi
for folder in design backup updater; do
  rm -rf "${target:?}/$folder"
  mkdir "$target/$folder"
  git archive "HEAD:$folder" | tar -x -C "$target/$folder"
done
git log -1 --format=%H -- design backup updater > "$target/shared-commit.txt"
echo "Copied design/, backup/ and updater/ as of $(cat "$target/shared-commit.txt")."
