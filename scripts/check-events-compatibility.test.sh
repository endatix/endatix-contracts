#!/usr/bin/env bash
# Shows that check-events-compatibility.sh passes a safe change, fails a breaking one, and tells a repo
# without a stable release from a clone that lacks the tags.
set -euo pipefail

cd "$(dirname "$0")/.."
WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT
EVENT="events/submission.updated.v1.yaml"

# expect <exit code> <name> <sed expression>
expect() {
  local copy="$WORK/$2" status=0
  cp -r specifications "$copy"
  sed "$3" "specifications/$EVENT" > "$copy/$EVENT"
  if cmp -s "specifications/$EVENT" "$copy/$EVENT"; then
    echo "FAIL $2: the test changed nothing" >&2
    exit 1
  fi
  scripts/check-events-compatibility.sh specifications/events-api.yaml "$copy/events-api.yaml" \
    > "$WORK/output" 2>&1 || status=$?
  if [ "$status" -ne "$1" ]; then
    cat "$WORK/output" >&2
    echo "FAIL $2: exit code $status, expected $1" >&2
    exit 1
  fi
  echo "OK $2"
}

expect 0 optional-field-added 's/^      properties:/&\n        note: { type: string }/'
expect 1 list-value-added 's/^      enum: \[/&added, /'
grep -q "add a new version of the event" "$WORK/output"

# expect_without_base <exit code> <name> <clone>
expect_without_base() {
  local status=0
  mkdir -p "$3/scripts"
  cp scripts/check-events-compatibility.sh "$3/scripts/"
  "$3/scripts/check-events-compatibility.sh" > "$WORK/output" 2>&1 || status=$?
  if [ "$status" -ne "$1" ]; then
    cat "$WORK/output" >&2
    echo "FAIL $2: exit code $status, expected $1" >&2
    exit 1
  fi
  echo "OK $2"
}

REMOTE="$WORK/remote"
git init -q "$REMOTE"
for message in one two; do
  git -C "$REMOTE" -c user.name=test -c user.email=test@example.com commit -q --allow-empty -m "$message"
done
git -C "$REMOTE" tag v1.0.0-canary.1
git clone -q "$REMOTE" "$WORK/clone"
expect_without_base 0 no-stable-release "$WORK/clone"
grep -q "skipped" "$WORK/output"
git -C "$REMOTE" tag v1.0.0
expect_without_base 1 stable-tag-not-fetched "$WORK/clone"
git -C "$WORK/clone" fetch -q --tags
expect_without_base 0 build-of-the-first-stable-release "$WORK/clone"
git clone -q --depth 1 --branch v1.0.0 "file://$REMOTE" "$WORK/shallow" 2> /dev/null
expect_without_base 1 shallow-clone "$WORK/shallow"
git -C "$WORK/clone" tag -d v1.0.0 > /dev/null
git -C "$WORK/clone" remote set-url origin "$WORK/missing"
expect_without_base 1 remote-not-reachable "$WORK/clone"
grep -q "git fetch" "$WORK/output"
