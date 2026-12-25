#!/usr/bin/env bash
# Fails when a published event version changed in a way that can break its consumers.
#
# Usage:
#   scripts/check-events-compatibility.sh                    last stable release vs the working tree
#   scripts/check-events-compatibility.sh <base> <revision>  two events-api.yaml files
#
# OASDIFF: optional path of an installed oasdiff, used instead of the pinned download.
set -euo pipefail

OASDIFF_VERSION="1.46.0"
SPEC="specifications/events-api.yaml"

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
TOOL_DIR="${ROOT}/build/tools/oasdiff-${OASDIFF_VERSION}"
WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT

stable_tags() { sed -nE 's#^(.*refs/tags/)?(v[0-9]+\.[0-9]+\.[0-9]+)$#\2#p'; }

install_oasdiff() {
  local platform sha
  platform="$(uname -s)_$(uname -m)"
  case "$platform" in
    Linux_x86_64) platform=linux_amd64 sha=f426537c8798109d096d2b72e63b02bfcc1de03f3b732c215032b872f76b39c9 ;;
    Linux_aarch64) platform=linux_arm64 sha=10b4eaab5e1f43021a9963b9087710b0603c430cb14b24c5897568cffce275a9 ;;
    *) echo "No pinned oasdiff for ${platform}. Set OASDIFF to an installed oasdiff ${OASDIFF_VERSION}." >&2; return 1 ;;
  esac
  curl -fsSL --retry 3 -o "$WORK/oasdiff.tar.gz" \
    "https://github.com/oasdiff/oasdiff/releases/download/v${OASDIFF_VERSION}/oasdiff_${OASDIFF_VERSION}_${platform}.tar.gz"
  echo "${sha}  ${WORK}/oasdiff.tar.gz" | sha256sum -c --quiet -
  mkdir -p "$TOOL_DIR"
  tar -xzf "$WORK/oasdiff.tar.gz" -C "$TOOL_DIR" oasdiff
}

if [ $# -eq 2 ]; then
  BASE="$1" REVISION="$2" BASE_NAME="$1"
elif [ $# -eq 0 ]; then
  cd "$ROOT"
  # A release build runs on its own tag, so a tag on this commit is not the previous release.
  TAG="$(git tag --merged HEAD --no-contains HEAD --sort=-v:refname | stable_tags | sed -n 1p)"
  if [ -z "$TAG" ]; then
    # Either there is no earlier stable release, or this clone lacks its tag or history.
    REMOTE_TAGS="$(git ls-remote --tags origin)" || REMOTE_TAGS="refs/tags/v0.0.0" # unknown counts as missing
    MISSING="$(stable_tags <<< "$REMOTE_TAGS" | grep -vxF -f <(git tag) || true)"
    if [ -n "$MISSING" ] || [ "$(git rev-parse --is-shallow-repository)" = true ]; then
      echo "This clone lacks release tags or history. Run: git fetch --unshallow --tags (in a full clone: git fetch --tags)." >&2
      exit 1
    fi
    echo "Events compatibility: skipped, there is no stable release before this commit."
    exit 0
  fi
  if ! git cat-file -e "${TAG}:${SPEC}" 2>/dev/null; then
    echo "Events compatibility: skipped, ${TAG} has no ${SPEC}."
    exit 0
  fi
  git archive "$TAG" specifications | tar -x -C "$WORK"
  BASE="$WORK/$SPEC" REVISION="$SPEC" BASE_NAME="$TAG"
else
  echo "usage: $0 [<base> <revision>]" >&2
  exit 2
fi

if [ -z "${OASDIFF:-}" ]; then
  OASDIFF="${TOOL_DIR}/oasdiff"
  [ -x "$OASDIFF" ] || install_oasdiff
fi

STATUS=0
"$OASDIFF" breaking --fail-on WARN "$BASE" "$REVISION" || STATUS=$?
case "$STATUS" in
  0) echo "Events compatibility: OK against ${BASE_NAME}." ;;
  1)
    cat >&2 <<EOF

A published event version changed in a way that can break its consumers (compared with ${BASE_NAME}).
Undo the change and add a new version of the event instead: ARCHITECTURE.md, "Changing an event".
EOF
    exit 1
    ;;
  *)
    echo "oasdiff could not compare the events (exit code ${STATUS})." >&2
    exit "$STATUS"
    ;;
esac
