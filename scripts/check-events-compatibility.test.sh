#!/usr/bin/env bash
# Shows that check-events-compatibility.sh passes a safe change and fails a breaking one.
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
