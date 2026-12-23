#!/usr/bin/env bash
# semantic-release prepareCmd: rebuild every artifact stamped with the release version.
#
# Usage: scripts/release-prepare.sh <version>
# Expects: DOCKER_IMAGE env var (e.g. ghcr.io/endatix/api-contracts)
set -euo pipefail

VERSION="${1:?usage: release-prepare.sh <version>}"
: "${DOCKER_IMAGE:?DOCKER_IMAGE env var is required}"

# The gating CI build step already packed artifacts at the DEFAULT version into
# these directories. Clean them so the publish step only ever sees packages
# stamped with the release version (a stale 0.1.0 next to the new one would get
# pushed too — that's exactly what happened in the v1.0.0 release).
rm -rf build/packages/nuget build/packages/npm build/packages/helm

echo "──── Checking events compatibility ────"
scripts/check-events-compatibility.test.sh
scripts/check-events-compatibility.sh

echo "──── Repacking all packages at version ${VERSION} ────"
# Regenerates code and packs:
#   build/packages/nuget/*.nupkg   (.NET server contract + client)
#   build/packages/npm/*.tgz       (TypeScript client, version stamped by npmVersion task)
./gradlew build -Pversion="${VERSION}" --no-daemon --console=plain

echo "──── Building Docker image ${DOCKER_IMAGE}:${VERSION} ────"
docker build \
  -t "${DOCKER_IMAGE}:${VERSION}" \
  -t "${DOCKER_IMAGE}:latest" \
  -f Dockerfile .

echo "──── Packaging Helm chart at version ${VERSION} ────"
# Chart version == app version == Docker image tag: the deployment template
# defaults the image tag to .Chart.Version, so everything stays in lockstep.
helm package helm \
  --destination build/packages/helm \
  --version "${VERSION}" \
  --app-version "${VERSION}"
