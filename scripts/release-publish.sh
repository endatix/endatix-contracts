#!/usr/bin/env bash
# Push every artifact produced by release-prepare.sh.
# All artifacts go to GitHub Packages — one registry, one credential.
# Called by semantic-release (stable) and by the canary workflow step.
#
# Usage: scripts/release-publish.sh <version>
# Expects env vars:
#   NUGET_SOURCE   GitHub NuGet feed (e.g. https://nuget.pkg.github.com/endatix/index.json)
#   DOCKER_IMAGE   image name (e.g. ghcr.io/endatix/api-contracts); GHCR docker login done by workflow
#   HELM_OCI_REPO  OCI repo for charts (e.g. oci://ghcr.io/endatix/charts)
#   GH_PACKAGES_USER / GH_PACKAGES_TOKEN
#                  job token with packages:write — used for the NuGet push, npm publish,
#                  and `helm registry login` (helm does not reuse the Docker credential store)
#   RELEASE_CHANNEL
#                  optional: "stable" (default), "canary", "hotfix", or "maintenance"
#                  — set by the shared release workflows (endatix/release-workflows).
#                  Only "stable" moves floating pointers (docker `latest`, npm
#                  `latest`); the others publish under their own npm dist-tag
#                  (canary / hotfix / maintenance) and leave docker `latest` alone.
set -euo pipefail

VERSION="${1:?usage: release-publish.sh <version>}"
CHANNEL="${RELEASE_CHANNEL:-stable}"
: "${NUGET_SOURCE:?NUGET_SOURCE env var is required}"
: "${DOCKER_IMAGE:?DOCKER_IMAGE env var is required}"
: "${HELM_OCI_REPO:?HELM_OCI_REPO env var is required}"
: "${GH_PACKAGES_USER:?GH_PACKAGES_USER env var is required}"
: "${GH_PACKAGES_TOKEN:?GH_PACKAGES_TOKEN env var is required}"

echo "──── Publishing ${VERSION} (${CHANNEL} channel) ────"

echo "──── Checking for older packages with version ${VERSION} ────"
# The pushes below skip a version that exists, so that a half-finished release can be re-run. A version
# published before this commit was made has other content, and skipping it would hide that.
# Not caught: a version published later than this commit, but from another commit.
COMMIT_TIME="$(git show -s --format=%ct HEAD)"
refuse_older() { # <nuget|npm> <package name without scope>
  local versions older
  if ! versions="$(GH_TOKEN="$GH_PACKAGES_TOKEN" gh api --paginate "orgs/endatix/packages/$1/$2/versions" 2>&1)"; then
    if grep -q "HTTP 404" <<< "$versions"; then
      echo "$1 $2: no package yet"
      return 0
    fi
    echo "$versions" >&2
    return 1
  fi
  older="$(jq -s --arg version "$VERSION" --argjson commit "$COMMIT_TIME" \
    'add | any(.[]; .name == $version and (.created_at | fromdateiso8601) < $commit)' <<< "$versions")"
  if [ "$older" = true ]; then
    echo "::error::$1 $2 ${VERSION} already exists with older content. Delete that version on GitHub Packages, then re-run." >&2
    return 1
  fi
  echo "$1 $2: OK"
}
for nupkg in build/packages/nuget/*."${VERSION}".nupkg; do
  refuse_older nuget "$(basename "$nupkg" ".${VERSION}.nupkg")"
done
for tarball in build/packages/npm/*-"${VERSION}".tgz; do
  refuse_older npm "$(tar -xzOf "$tarball" package/package.json | jq -r '.name | sub("^@[^/]+/"; "")')"
done

echo "──── Pushing NuGet packages to ${NUGET_SOURCE} ────"
# Globs are pinned to the release version: release-prepare.sh cleans the output
# dirs, but never trust a wildcard not to pick up a stale artifact.
dotnet nuget push "build/packages/nuget/*.${VERSION}.nupkg" \
  -k "$GH_PACKAGES_TOKEN" \
  -s "$NUGET_SOURCE" \
  --skip-duplicate

echo "──── Publishing npm package(s) to npm.pkg.github.com ────"
# Auth goes to the user npmrc, never committed. The registry comes from the
# package's publishConfig (see typescript/client/*/package.json).
# Floating dist-tag rule: only the stable channel may own `latest` (npm's
# default tag). Canaries → `canary`; hotfix prerelease builds → `hotfix`;
# maintenance releases (stables of an older line) → `maintenance`.
# `latest` is spelled out: npm refuses to move it by default when a higher version exists.
NPM_TAG_ARGS=(--tag latest)
case "$CHANNEL" in
  canary) NPM_TAG_ARGS=(--tag canary) ;;
  hotfix) NPM_TAG_ARGS=(--tag hotfix) ;;
  maintenance) NPM_TAG_ARGS=(--tag maintenance) ;;
esac
echo "//npm.pkg.github.com/:_authToken=${GH_PACKAGES_TOKEN}" >> ~/.npmrc
for tarball in build/packages/npm/*-"${VERSION}".tgz; do
  # npm refuses to publish a version twice, which would stop a re-run of a half-finished release here.
  package="$(tar -xzOf "$tarball" package/package.json | jq -r .name)"
  if npm view "${package}@${VERSION}" version --registry https://npm.pkg.github.com > /dev/null 2>&1; then
    echo "${package}@${VERSION} is already published, skipping"
    continue
  fi
  npm publish "$tarball" "${NPM_TAG_ARGS[@]}"
done

echo "──── Pushing Docker image ${DOCKER_IMAGE}:${VERSION} ────"
docker push "${DOCKER_IMAGE}:${VERSION}"
# Only stable releases move the `latest` tag.
if [ "$CHANNEL" = "stable" ]; then
  docker push "${DOCKER_IMAGE}:latest"
fi

echo "──── Pushing Helm chart to ${HELM_OCI_REPO} ────"
echo "$GH_PACKAGES_TOKEN" | helm registry login ghcr.io --username "$GH_PACKAGES_USER" --password-stdin
helm push "build/packages/helm/endatix-contracts-${VERSION}.tgz" "$HELM_OCI_REPO"
