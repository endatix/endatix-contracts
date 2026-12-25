# Build Architecture

This document describes the Gradle build system for the Endatix Contract repository.

## Overview

The build is **convention-driven**: each API contract is materialized into a leaf Gradle project that applies a single custom plugin (`endatix.openapi-codegen`). Adding a new client or server is a one-line `build.gradle` plus an `include(...)` in `settings.gradle`.

The custom plugin lives in [`buildSrc/`](buildSrc/) and is implemented in plain Java.

## Folder Structure

```
├── build.gradle                            ← Root: aggregators, .NET build/pack tasks
├── settings.gradle                         ← Project includes
├── gradle/
│   └── libs.versions.toml                 ← Version catalog (plugins + dependencies)
│
├── buildSrc/                               ← Custom Gradle plugin (Java)
│   ├── build.gradle                        ← java-gradle-plugin + openapi-generator + node-gradle deps
│   ├── settings.gradle                     ← shares parent libs.versions.toml
│   └── src/main/java/com/endatix/gradle/
│       ├── OpenApiCodegenPlugin.java       ← The plugin
│       ├── OpenApiCodegenExtension.java    ← Typed `openapi { ... }` DSL
│       ├── ProjectCoords.java              ← Path → (lang, role, api) parser
│       └── Defaults.java                   ← Per-language config-option defaults
│
├── .github/workflows/                      ← Thin callers of endatix/release-workflows
│   ├── ci.yml                              ← one shared-pipeline call: PR build check + canary/hotfix release
│   ├── release-start.yml                   ← manual: draft a stable release for review
│   ├── release-hotfix.yml                  ← manual: draft a hotfix release (one input: the line branch)
│   └── release-artifacts.yml               ← publish stable artifacts on draft publish
├── scripts/                                ← The release "contract" (repo-specific part)
│   ├── release-prepare.sh                  ← repack all artifacts at the release version
│   ├── check-events-compatibility.sh       ← fails on a breaking change to a published event (+ .test.sh)
│   └── release-publish.sh                  ← push NuGet + npm + Docker image + Helm chart
│
├── specifications/                         ← All API specifications
│   ├── endatix-api.yaml                    ← Active OpenAPI YAML spec
│   ├── events-api.yaml                     ← Lists the platform events (see Platform Events)
│   ├── events-asyncapi.yaml                ← The same events for AsyncAPI viewers
│   ├── events/                             ← Schema and example of each event version
│   └── common/                             ← Shared $ref components
│       ├── errors.yaml
│       └── pagination.yaml
│
├── kotlin/
│   ├── client/{endatix}/build.gradle       ← Each: ~8-line leaf
│   └── server/{endatix}/build.gradle       ← Each: ~12-line leaf
│
├── dotnet/
│   ├── client/{endatix}/build.gradle       ← Each: 1–3-line leaf
│   ├── client/events/                      ← Event models: own project file and tests
│   └── server/{endatix}/build.gradle
│
├── typescript/
│   └── client/{endatix}/                    ← TypeScript React Query client leaves
│       ├── build.gradle                    ← 1-line leaf applying endatix.openapi-codegen
│       ├── orval.config.ts                 ← Orval generation config (react-query, split mode)
│       ├── package.json                    ← npm package identity + @tanstack/react-query dep
│       ├── tsconfig.json / tsconfig.build.json
│       ├── .npmrc                          ← Registry scope mapping (no credentials committed)
│       └── src/
│           ├── index.ts                    ← Public barrel export
│           ├── axios-instance.ts           ← Configurable Axios mutator
│           └── generated/                  ← Orval output (gitignored)
│
├── helm/                                   ← Helm chart
├── Dockerfile                              ← Docker image for OpenAPI spec hosting (Swagger UI)
└── Dockerfile.build                        ← Build validation image (all tools pre-installed)
```

## Convention Plugin

`endatix.openapi-codegen` is applied on every leaf project at path `:<lang>:<role>:<api>`. It infers the codegen target from the project path:

| Project path                  | Generator       | Output                                           |
|-------------------------------|-----------------|--------------------------------------------------|
| `:kotlin:client:<api>`        | `kotlin`        | Kotlin client (OkHttp + Jackson)                 |
| `:kotlin:server:<api>`        | `kotlin-spring` | Kotlin Spring Boot 3 server interfaces           |
| `:dotnet:client:<api>`        | `csharp`        | C# client                                        |
| `:dotnet:server:<api>`        | `aspnetcore`    | ASP.NET Core 8 server                            |
| `:typescript:client:<api>`    | Orval           | TypeScript React Query client (npm package)      |

It registers tasks on every leaf. For Kotlin/dotnet leaves:

| Task                                  | Type           | Purpose                                  |
|---------------------------------------|----------------|------------------------------------------|
| `:<lang>:<role>:<api>:validate`       | `ValidateTask` | Validate the leaf's OpenAPI spec         |
| `:<lang>:<role>:<api>:generate`       | `GenerateTask` | Generate code for the leaf               |

For TypeScript leaves (Orval-based — no `ValidateTask`/`GenerateTask`):

| Task                                       | Type          | Purpose                                              |
|--------------------------------------------|---------------|------------------------------------------------------|
| `:typescript:client:<api>:nodeSetup`       | `NodeSetupTask` | Download Node 22 LTS into Gradle cache (auto)      |
| `:typescript:client:<api>:npmInstall`      | `NpmInstallTask` | Install node_modules (up-to-date checked)         |
| `:typescript:client:<api>:generate`        | `NpxTask`     | Run `orval` to generate React Query hooks + types    |
| `:typescript:client:<api>:tscBuild`        | `NpxTask`     | Compile TypeScript → `dist/`                         |
| `:typescript:client:<api>:npmVersion`      | `NpmTask`     | Stamp Gradle project version into `package.json`     |
| `:typescript:client:<api>:npmPack`         | `NpmTask`     | Pack tarball → `build/packages/npm/`                 |
| `:typescript:client:<api>:npmPublish`      | `NpmTask`     | Publish to Azure Artifacts npm feed                  |

> **Note:** Node.js is **not** required on the host machine or CI container. The `com.github.node-gradle.node` plugin downloads and caches Node 22 LTS automatically as part of the build.

Generated code is written into the leaf's own `build/generated/` directory.

For Kotlin leaves the plugin additionally:

- Applies `org.jetbrains.kotlin.jvm` (and `kotlin.spring` + `spring-boot` for servers).
- Applies `maven-publish` and configures the Azure Artifacts Maven repo + Maven publication identity.
- Sets the Java toolchain to 21.
- Wires `build/generated/src/main/kotlin/` into the `main` source set.
- Wires `compileKotlin` to depend on `generate`.
- Disables `bootJar` (servers publish a contract jar, not an executable).

For .NET leaves the plugin additionally registers:

| Task                                  | Type   | Purpose                                                  |
|---------------------------------------|--------|----------------------------------------------------------|
| `:<dotnet>:<role>:<api>:dotnetBuild`  | `Exec` | `dotnet build -c Release` on the generated solution      |
| `:<dotnet>:<role>:<api>:dotnetPack`   | `Exec` | `dotnet pack -c Release` → `.nupkg` to `build/packages/nuget/` |

These are wired into the leaf's `assemble` lifecycle, so `./gradlew :dotnet:server:endatix:build` runs the full generate → compile → pack chain.

For TypeScript leaves, the plugin:

- Downloads and manages Node 22 LTS via the `com.github.node-gradle.node` plugin.
- Runs Orval to generate React Query hooks + types.
- Compiles TypeScript to JavaScript.
- Stamps the Gradle project version into `package.json`.
- Packs and publishes npm packages to Azure Artifacts.

The plugin **does not** declare runtime dependencies. Each Kotlin leaf declares its own `dependencies { ... }` block — kept explicit at the call site.

### Package Naming (defaults)

| Language          | Role   | Package / namespace                                 | Artifact ID / package name          |
|-------------------|--------|-----------------------------------------------------|-------------------------------------|
| Kotlin client     | client | `com.endatix.cloud.${api}.api.client.{apis,models}` | `${api}-api-client`                 |
| Kotlin server     | server | `com.endatix.cloud.${api}.api.server.{apis,models}` | `${api}-api-server-contract`        |
| .NET server       | server | `Endatix.Cloud.${Api}.Api.Server.Contract`          | (NuGet packageName)                 |
| .NET client       | client | `Endatix.Cloud.${Api}.Api.Client`                   | (NuGet packageName)                 |
| TypeScript client | client | —                                                   | `@endatix/${api}-api-client` (npm)  |

All defaults can be overridden via the typed `openapi { ... }` extension.

## Adding a New API

### 1. Add the spec
Drop `specifications/${apiName}-api.yaml`.

### 2. Create leaf project(s)

`kotlin/client/${apiName}/build.gradle`:
```groovy
plugins { id 'endatix.openapi-codegen' }

dependencies {
    implementation libs.jackson.module.kotlin
    implementation libs.jackson.datatype.jsr310
    implementation libs.okhttp
}
```

`kotlin/server/${apiName}/build.gradle`:
```groovy
plugins { id 'endatix.openapi-codegen' }

dependencies {
    implementation platform(libs.spring.boot.bom)
    implementation 'org.springframework.boot:spring-boot-starter-web'
    implementation 'com.fasterxml.jackson.core:jackson-databind'
    implementation 'com.fasterxml.jackson.module:jackson-module-kotlin'
    implementation 'com.fasterxml.jackson.datatype:jackson-datatype-jsr310'
    implementation 'jakarta.validation:jakarta.validation-api'
    implementation 'org.jetbrains.kotlin:kotlin-stdlib'
    implementation 'org.jetbrains.kotlin:kotlin-reflect'
}
```

`dotnet/{client|server}/${apiName}/build.gradle`:
```groovy
plugins { id 'endatix.openapi-codegen' }
```

`typescript/client/${apiName}/build.gradle`:
```groovy
plugins { id 'endatix.openapi-codegen' }
```

Then copy the following files from an existing TypeScript leaf (e.g. `typescript/client/endatix/`) and update references to the API name:
- `orval.config.ts` — change `input.target` to `../../../specifications/${apiName}-api.yaml`
- `package.json` — change `name` to `@endatix/${apiName}-api-client`
- `tsconfig.json`, `tsconfig.build.json` — no changes needed
- `.npmrc` — no changes needed (registry config is shared)
- `src/axios-instance.ts` — no changes needed
- `src/index.ts` — update re-exports after running `orval` once to see the generated tag directories

### 3. Wire it into the build
Add to `settings.gradle`:
```groovy
include("kotlin:client:${apiName}")
include("kotlin:server:${apiName}")
include("dotnet:client:${apiName}")
include("dotnet:server:${apiName}")
include("typescript:client:${apiName}")
```

That's it. The aggregators (`generateAll`, `validateAllSpecs`, `generateAllTypescript`, etc.) discover the new tasks automatically.

## Adding a TypeScript Client for an Existing API

If there is already a Kotlin/dotnet leaf for the API but no TypeScript leaf yet, you only need steps 2 (TypeScript leaf only) and 3 (`typescript:client:${apiName}` include only) from the section above.

## Platform Events

The events Endatix sends through its message broker are CloudEvents 1.0 JSON messages. This repo defines the `data` of each event version and generates the C# types in the package `Endatix.Contracts`, namespace `Endatix.Contracts.Events`.

| File | Content |
|------|---------|
| `specifications/events-api.yaml` | One entry per event version, named by the CloudEvents `type` and the version |
| `specifications/events/<type>.v<N>.yaml` | The schemas of that version |
| `specifications/events/<type>.v<N>.example.json` | A full example message |
| `specifications/events-asyncapi.yaml` | Refers to the same schemas and examples, for AsyncAPI viewers; describes the message around `data` |

The entries sit under `paths` although no HTTP endpoint exists. OpenAPI 3.1 has `webhooks` for this, but with 3.1 the generator copies schemas from other files into the referring type, and the fixed lists lose their own C# type and converter.

The `dataschema` of a message ends with the schema's file name. Treat it as an identifier: the schemas are not published at that address yet.

The leaf `:dotnet:client:events` generates models only. It has its own project file because the generated one depends on the HTTP client packages. `src/EventJson.cs` is hand-written and finds every generated converter by itself. The leaf's `check` task tests each example against its schema, the message around it, and the generated type.

### Rules

- A body holds ids and simple non-personal facts. Never answers, names or email addresses.
- Ids are strings.
- A published version only changes in ways that keep its consumers working. Adding an optional field is allowed. Removing, renaming, retyping or requiring a field, or adding a value to a fixed list, needs a new version.

[`scripts/check-events-compatibility.sh`](scripts/check-events-compatibility.sh) enforces the last rule against the last stable release, and is skipped when there is none. `release-prepare.sh` runs it on every PR and release; `./gradlew build` does not. It uses [oasdiff](https://github.com/oasdiff/oasdiff), pinned by version and checksum.

### Adding an event

Two new files and one entry in two others. No C# or Gradle edits.

1. Create `specifications/events/<type>.v1.yaml`. Name the schema after the file: `submission.updated.v1` becomes `SubmissionUpdatedV1`. Give each fixed list its own schema with the same prefix; a list written inline gets no converter.
2. Create the example next to it, `<type>.v1.example.json`.
3. Add an entry to `specifications/events-api.yaml`.
4. Add a message to `specifications/events-asyncapi.yaml`.
5. Run `./gradlew :dotnet:client:events:build`. It fails when one of the four is missing or does not match.

### Changing an event

Add an optional field to the version's file and to its example. For anything else, add the next version with the steps above and keep the old one while a consumer reads it. To remove a version, mark its entry in `events-api.yaml` `deprecated: true`, publish a stable release, and remove it after that.

## Per-Leaf Overrides

Leaves expose a typed extension for fine-grained customization:

```groovy
plugins { id 'endatix.openapi-codegen' }

openapi {
    spec.set("custom-name.yaml")              // default: "${project.name}-api.yaml"
    apiPackage.set("com.example.api")
    modelPackage.set("com.example.model")
    packageName.set("Custom.Package.Name")    // .NET only
    reservedWordsMappings.set([off: 'Off'])
    configOptions.set([extraKey: 'value'])    // merged on top of language defaults
}
```

| Property                | Type                          | Description |
|-------------------------|-------------------------------|-------------|
| `spec`                  | `Property<String>`            | Spec filename relative to `specifications/`. Default: `${project.name}-api.yaml`. |
| `apiPackage`            | `Property<String>`            | Override generated API package/namespace. |
| `modelPackage`          | `Property<String>`            | Override generated model package/namespace. |
| `packageName`           | `Property<String>`            | Override Maven artifactId / NuGet packageName. |
| `reservedWordsMappings` | `MapProperty<String,String>`  | Reserved-word remappings passed to the generator. |
| `configOptions`         | `MapProperty<String,String>`  | Extra generator config options, merged last (highest precedence). |

## Key Gradle Tasks

| Task                              | Description |
|-----------------------------------|-------------|
| `./gradlew generateAll`           | Generate all code (Kotlin + .NET + TypeScript) |
| `./gradlew generateAllKotlin`     | Generate only Kotlin code |
| `./gradlew generateAllNetcore`    | Generate only .NET code |
| `./gradlew generateAllTypescript` | Generate only TypeScript clients (Orval) |
| `./gradlew validateAllSpecs`      | Validate every leaf's spec |
| `./gradlew build`                 | Generate + compile + package all languages |
| `./gradlew publishAll`            | Publish all packages (CI only) |
| `./gradlew clean`                 | Delete all build outputs across the tree |

### Per-leaf tasks

| Example                                                    | What it does |
|------------------------------------------------------------|--------------|
| `./gradlew :kotlin:client:endatix:validate`                | Validate the spec used by the endatix Kotlin client |
| `./gradlew :kotlin:client:endatix:generate`                | Generate Kotlin client code |
| `./gradlew :kotlin:client:endatix:build`                   | Generate + compile + jar the Kotlin client |
| `./gradlew :dotnet:server:endatix:generate`                | Generate ASP.NET Core server stubs for Endatix |
| `./gradlew :dotnet:server:endatix:build`                   | Generate + compile + pack the .NET server  |
| `./gradlew :dotnet:server:endatix:dotnetBuild`             | Compile the generated .NET solution        |
| `./gradlew :dotnet:server:endatix:dotnetPack`              | Pack the .NET project into a NuGet package |
| `./gradlew :dotnet:server:endatix:dotnetPublish`           | Push NuGet package to Azure Artifacts      |
| `./gradlew :typescript:client:endatix:generate`            | Run Orval to generate TypeScript hooks + models |
| `./gradlew :typescript:client:endatix:tscBuild`            | Compile TypeScript to `dist/`              |
| `./gradlew :typescript:client:endatix:npmPack`             | Pack npm tarball to `build/packages/npm/`  |
| `./gradlew :typescript:client:endatix:npmPublish`          | Publish to Azure Artifacts npm feed        |

## TypeScript Build Pipeline

Each TypeScript leaf uses [Orval](https://orval.dev) to generate React Query hooks directly from the OpenAPI spec. **No system Node.js installation is required** — the `com.github.node-gradle.node` plugin downloads and manages Node 22 LTS inside the Gradle cache.

1. `nodeSetup` — downloads Node 22 LTS (cached; skipped on subsequent runs)
2. `npmInstall` — installs `node_modules`; up-to-date checked against `package-lock.json`
3. `generate` — runs `orval`; outputs hooks + model types into `src/generated/`
4. `tscBuild` — runs `tsc --project tsconfig.build.json`; outputs compiled JS + declarations into `dist/`
5. `npmVersion` — stamps the Gradle project version into `package.json`
6. `npmPack` — runs `npm pack`; outputs `.tgz` to `build/packages/npm/`
7. `npmPublish` — runs `npm publish`; pushes to Azure Artifacts (`~/.npmrc` auth required)

### Orval config pattern

Each TypeScript leaf has an `orval.config.ts`. Key settings used across all leaves:

```ts
export default defineConfig({
  [apiName]: {
    input: {
      target: "../../../specifications/${apiName}-api.yaml",
    },
    output: {
      target: "./src/generated/${apiName}.ts",
      schemas: "./src/generated/models",
      client: "react-query",   // generates useQuery / useMutation hooks
      mode: "split",           // one file per tag + per-model type files
      override: {
        mutator: {
          path: "./src/axios-instance.ts",
          name: "customInstance",
        },
      },
    },
  },
});
```

### Local development: npm auth

The `.npmrc` in each TypeScript leaf contains only the scope→registry mapping. Auth is **not** committed. To install or publish locally:

```bash
# One-time setup in your home directory
echo "//endatix.pkgs.visualstudio.com/_packaging/Endatix.NuGet/npm/registry/:_authToken=<YOUR_PAT>" \
  >> ~/.npmrc
```

Your PAT needs `Packaging (Read & write)` scope in Azure DevOps.

## .NET Build Pipeline

Each .NET leaf is self-contained. The plugin registers `dotnetBuild`, `dotnetPack`, and `dotnetPublish` tasks:

1. `:<dotnet leaf>:generate` writes generated C# into `dotnet/<role>/<api>/build/generated/`.
2. `:<dotnet leaf>:dotnetBuild` runs `dotnet build -c Release` on the generated solution.
3. `:<dotnet leaf>:dotnetPack` runs `dotnet pack -c Release --no-build` and outputs `.nupkg` to `build/packages/nuget/`.
4. `:<dotnet leaf>:dotnetPublish` runs `dotnet nuget push` to Azure Artifacts.

## Docker & Helm

The Swagger UI spec-hosting image (`Dockerfile`) and the Helm chart (`helm/`) are built **directly by the CI pipeline** as plain shell steps, not by Gradle:

```bash
docker build -t ghcr.io/endatix/api-contracts:${VERSION} -f Dockerfile .
helm package helm --destination build/packages/helm --version ${VERSION} --app-version ${VERSION}
```

This keeps Gradle focused on the codegen/compile/package pipeline. The chart's deployment template defaults the image tag to `.Chart.Version`, so chart version and image tag stay in lockstep — both are pushed to GHCR (`ghcr.io/endatix/api-contracts` and `oci://ghcr.io/endatix/charts/endatix-contracts`).

## CI/CD

The release machinery is centralized in **[endatix/release-workflows](https://github.com/endatix/release-workflows)** (reusable workflows, pinned `@v1` — see its README for the model and the adoption guide). This repo carries only three thin caller workflows plus the two release scripts (the consumer "contract"). A dormant `stable` branch exists solely to satisfy semantic-release's branch validation — never touch it.

### Every PR — build validation (shared pipeline, non-main path)

The shared pipeline runs [`scripts/release-prepare.sh`](scripts/release-prepare.sh) at the throwaway version `0.0.0-ci`: validates all OpenAPI specs, generates all code (C# server/client + TypeScript), compiles, packs `.nupkg`/`.tgz`, builds the Swagger UI docker image, and packages the Helm chart (JDK 21 + .NET 10 SDK on the runner; Node is provisioned by the Gradle node plugin). Nothing is published.

Each event builds exactly once: on PRs via this validation path, on pushes to `main` inside the canary release (its prepare step *is* the build — a broken build fails the release before any tag or artifact exists). The job's `GITHUB_TOKEN` is read-only for repo contents.

### Canary (`vX.Y.Z-canary.N`) — every push to `main`

On main, the shared pipeline switches to release mode: semantic-release (config lives in release-workflows) computes the next canary from existing tags — dense numbering (`.1, .2, .3 …`), collision-free, re-runs on the same commit release nothing, resets after each stable. It then runs the repo's release scripts:
1. **prepare** — [`scripts/release-prepare.sh`](scripts/release-prepare.sh): `./gradlew build -Pversion=<next>` (repacks all packages with the release version), `docker build` tagged `<next>` and `latest`, and `helm package` at chart/app version `<next>`.
2. **git tag** — written with a short-lived GitHub App installation token (the job token stays read-only for repo contents).
3. **publish** — [`scripts/release-publish.sh`](scripts/release-publish.sh): everything goes to **GitHub Packages** with the job token (`packages:write`) as the single credential — `dotnet nuget push` → `nuget.pkg.github.com`, `npm publish` → `npm.pkg.github.com`, `docker push` + `helm push` → `ghcr.io`. On the canary channel (`RELEASE_CHANNEL=canary`) npm gets the `canary` dist-tag and the docker `latest` tag does **not** move.
4. **GitHub prerelease** — written with the same App token.

If **publish** fails, some artifacts of that version are missing, and a re-run publishes nothing, because the tag exists. The next merge to `main` publishes a complete canary.

### Stable (`vX.Y.Z`) — manual, human-reviewed

Stable releases never happen from a push. To cut one:
1. Actions → **Start Stable Release** ([`release-start.yml`](.github/workflows/release-start.yml)) → choose the bump (major/minor/patch) and optionally a specific canary tag (default: newest). This creates a **draft** GitHub release pinned to that canary's commit, with aggregated notes covering everything since the last stable.
2. Review and edit the notes in the GitHub UI — no tag or artifacts exist yet. (Deleting the draft abandons the release.)
3. Click **Publish release** — GitHub creates the `vX.Y.Z` tag and [`release-artifacts.yml`](.github/workflows/release-artifacts.yml) rebuilds at that commit (`promotion: rebuild` — NuGet/npm bake the version into the artifact, so unlike a docker image they can't be digest-retagged) and publishes all artifacts as stable: docker `latest` and the npm `latest` dist-tag move.
4. The `publish-nuget-org` job in the same workflow pushes `Endatix.Contracts` to nuget.org, and no other package. A version on nuget.org is final: it can be unlisted but not deleted or replaced, so a correction needs a new patch release. Canaries and hotfix builds never go there. If a job fails, use **Re-run failed jobs**: versions that are already published are skipped, unless one on GitHub Packages is older than the released commit: then the release stops and names the version to delete. That works for 7 days, while the built packages are kept. After that use **Re-run all jobs**, which builds them again. GitHub allows re-runs for 30 days; later, publish a new patch release.

### Published Packages

All packages live in **GitHub Packages** under the `endatix` org:

| Package                                   | Registry |
|-------------------------------------------|----------|
| `Endatix.Api.Server.Contract` (NuGet)     | `nuget.pkg.github.com/endatix` |
| `Endatix.Api.Client` (NuGet)              | `nuget.pkg.github.com/endatix` |
| `Endatix.Contracts` (NuGet)               | `nuget.pkg.github.com/endatix`, stable versions also on nuget.org |
| `@endatix/api-client` (npm)               | `npm.pkg.github.com` |
| `ghcr.io/endatix/api-contracts` (Docker)  | GitHub Container Registry |
| `oci://ghcr.io/endatix/charts/endatix-contracts` (Helm) | GitHub Container Registry (OCI) |

### Consuming the packages

GHCR images/charts are anonymously pullable when public. **NuGet and npm downloads require auth even for public packages** — consumers need a PAT with `read:packages` (inside GitHub Actions, `GITHUB_TOKEN` works):

```xml
<!-- nuget.config -->
<packageSources>
  <add key="endatix-github" value="https://nuget.pkg.github.com/endatix/index.json" />
</packageSources>
<packageSourceCredentials>
  <endatix-github>
    <add key="Username" value="YOUR_GITHUB_USERNAME" />
    <add key="ClearTextPassword" value="YOUR_PAT_WITH_READ_PACKAGES" />
  </endatix-github>
</packageSourceCredentials>
```

```ini
# ~/.npmrc
@endatix:registry=https://npm.pkg.github.com
//npm.pkg.github.com/:_authToken=YOUR_PAT_WITH_READ_PACKAGES
```

### Required secrets (Infisical project `github-actions-for-endatix`)

| Secret | Used for |
|--------|----------|
| `ENDATIX_PROJECT_AUTOMATIONS_APP_ID` / `ENDATIX_PROJECT_AUTOMATIONS_PRIVATE_KEY` | GitHub App token for tags/releases |

Pushes to GitHub Packages use the workflow's own `GITHUB_TOKEN`. The nuget.org push uses a short-lived key from trusted publishing; the repository secret `ENDATIX_NUGET_ORG_USERNAME` holds the nuget.org profile name for that login. No registry key is stored.

### Hotfixes

Each maintenance line gets **one long-lived branch `hotfix/X.Y.x`**, cut from the line's stable tag (`git checkout -b hotfix/2.1.x v2.1.0`). Fixes arrive by PR targeting the branch (tests + build validation run — `hotfix/**` is in the CI triggers) or by cherry-pick from `main`; **every push to the branch publishes a prerelease build** `2.1.1-hotfix.N` (npm dist-tag `hotfix`; nothing floating moves). To release: **Start Hotfix Release** → enter `hotfix/2.1.x` (bump is always patch) → review the draft → publish. The tag lands on the *branch's* commit — the release never contains anything from `main`. Repeated patches just work: after `v2.1.1`, pushes build `2.1.2-hotfix.N`, the next promotion gives `v2.1.2`. Hotfixing an *older* line (a newer stable exists) automatically becomes a **maintenance** release: not marked "Latest", docker `latest` stays put, npm gets `maintenance` instead of `latest`. Carry the fix to `main` by cherry-pick (squash-merge makes repeated whole-branch merges messy) — it must land there or it regresses in the next release. See the `endatix/release-workflows` README for the full write-up.

### Versioning

- **One version for everything**: every release publishes all packages, the image and the chart under the same version, so a change to any one of them raises the version of all. A new version of `Endatix.Contracts` does not mean that an event changed.
- **Canary**: every push to `main` publishes `<last stable + patch>-canary.<N>` (e.g. `2.1.1-canary.3` after `v2.1.0`), N derived from existing tags. A canary version names the release it's *heading toward*, which is why it's based on the next patch — semver orders `2.1.0 < 2.1.1-canary.1 < 2.1.1`.
- **Stable**: the bump (major/minor/patch) is chosen by the human starting the release in the **Start Stable Release** workflow — commit messages never trigger or size a release.
- Conventional Commit style (`feat:`, `fix:`, …) is still used for the generated draft release notes — non-conforming messages land in an "Other Changes" section for the reviewer to prune. Squash-merge PRs so each change is one conventional commit (a merge commit reusing a `feat:`-style PR title would double-count in the notes).

## Generator Config Defaults

Defined in [`buildSrc/.../Defaults.java`](buildSrc/src/main/java/com/endatix/gradle/Defaults.java).

### Kotlin client
- Library: `jvm-okhttp4`
- Serialization: Jackson; date library: `java8`
- Serializable models, camelCase enum naming

### Kotlin server
- Interface only (no controller implementations)
- Spring Boot 3, delegate pattern
- No documentation provider, no generated Gradle build file

### .NET server (ASP.NET Core)
- .NET 8.0 library, Newtonsoft.Json 8.0
- Async operations, `DateTimeOffset`, nullable references off

### .NET client (C#)
- Target: `net8.0`, NuGet-compatible csproj

### TypeScript client (Orval)
- Client: `react-query` (generates `useQuery` / `useMutation` hooks)
- Mode: `split` (one `.ts` file per API + per-model type files with barrel `index.ts`)
- Custom Axios mutator via `src/axios-instance.ts` — consumers configure `baseURL`, auth headers, and interceptors at runtime without touching generated files
- Node version: `22.18.0` LTS (managed by `com.github.node-gradle.node`)

## Build Validation Docker Image

`Dockerfile.build` provides a self-contained environment with all build tools pre-installed (JDK 21, .NET 10 SDK). It's intended for local validation — no need to install anything on the host machine except Docker. (CI installs its tools directly via `setup-java`/`setup-dotnet`; it does not use this image.)

> Node.js is intentionally **excluded** from this image. The `com.github.node-gradle.node` Gradle plugin downloads Node automatically. If you need to run npm commands manually inside the container, install Node from the shell.

### Usage

```bash
# Build the image (one-time, subsequent runs use layer cache)
docker build -f Dockerfile.build -t endatix-contract-builder .

# Run the full build (default CMD = ./gradlew build)
docker run --rm \
  -u "$(id -u):$(id -g)" \
  -v "${PWD}:/workspace" \
  -e NUGET_USERNAME="<your-username>" \
  -e NUGET_PASSWORD="<your-pat>" \
  endatix-contract-builder
```

### How credentials work

NuGet feed authentication is required for `dotnet restore`. Pass `NUGET_USERNAME` and `NUGET_PASSWORD` as environment variables. The entrypoint (`scripts/docker-entrypoint.sh`) writes them to a **user-level** NuGet config inside the ephemeral `.dotnet-home/` directory — the workspace `nuget.config` is **never modified**.

For local use, read them from `~/.gradle/gradle.properties`:

```bash
-e NUGET_USERNAME="$(grep endatix.nugetUsername ~/.gradle/gradle.properties | cut -d= -f2)" \
-e NUGET_PASSWORD="$(grep endatix.nugetPassword ~/.gradle/gradle.properties | cut -d= -f2)"
```

### File ownership

Running with `-u "$(id -u):$(id -g)"` ensures all generated files retain the host user's UID/GID. Writable caches (`.gradle-home/`, `.dotnet-home/`, `.home/`) are created inside the workspace and `.gitignore`d.

### Artifacts produced

| Path | Content |
|------|---------|
| `build/packages/nuget/*.nupkg` | All .NET NuGet packages |
| `build/packages/npm/*.tgz`     | TypeScript npm packages |
| `kotlin/**/build/libs/*.jar`   | Kotlin client/server JARs |
| `dotnet/**/build/generated/`   | Generated C# source |

### Custom commands

```bash
# Run only OpenAPI generation
docker run --rm -u "$(id -u):$(id -g)" -v "${PWD}:/workspace" \
  endatix-contract-builder ./gradlew generateAll --no-daemon --console=plain

# Validate specs only
docker run --rm -u "$(id -u):$(id -g)" -v "${PWD}:/workspace" \
  endatix-contract-builder ./gradlew validateAllSpecs --no-daemon --console=plain

# Interactive shell for debugging
docker run --rm -it -u "$(id -u):$(id -g)" -v "${PWD}:/workspace" \
  --entrypoint bash endatix-contract-builder
```
