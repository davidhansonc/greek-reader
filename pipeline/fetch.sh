#!/usr/bin/env bash
# Clone (first run) or update the Perseus and First1KGreek corpora into ../corpora,
# and record each repo's commit in corpora/VERSIONS (saved into greek.db's meta table).
#
# Exit codes: 0 = no upstream changes, 10 = corpora changed (rebuild), other = error.
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
CORPORA="$ROOT/corpora"
mkdir -p "$CORPORA"

REPOS=(
  "canonical-greekLit https://github.com/PerseusDL/canonical-greekLit.git"
  "First1KGreek https://github.com/OpenGreekAndLatin/First1KGreek.git"
)

TMP="$CORPORA/VERSIONS.tmp"
: > "$TMP"
for entry in "${REPOS[@]}"; do
  read -r name url <<<"$entry"
  dir="$CORPORA/$name"
  if [ -d "$dir/.git" ]; then
    echo "Updating $name..."
    git -C "$dir" fetch --depth 1 origin
    git -C "$dir" reset --hard FETCH_HEAD
  else
    echo "Cloning $name (shallow, several hundred MB)..."
    git clone --depth 1 "$url" "$dir"
  fi
  echo "$name $(git -C "$dir" rev-parse --short HEAD) $(git -C "$dir" log -1 --format=%cs)" >> "$TMP"
done

if [ -f "$CORPORA/VERSIONS" ] && cmp -s "$CORPORA/VERSIONS" "$TMP"; then
  mv "$TMP" "$CORPORA/VERSIONS"
  echo "No upstream changes."
  exit 0
fi
mv "$TMP" "$CORPORA/VERSIONS"
echo "Corpora changed:"
cat "$CORPORA/VERSIONS"
exit 10
