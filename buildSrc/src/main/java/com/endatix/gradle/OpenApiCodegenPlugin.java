package com.endatix.gradle;

import org.gradle.api.Plugin;
import org.gradle.api.Project;
import org.gradle.api.file.SourceDirectorySet;
import org.gradle.api.plugins.JavaPluginExtension;
import org.gradle.api.plugins.PluginManager;
import org.gradle.api.provider.Provider;
import org.gradle.api.publish.PublishingExtension;
import org.gradle.api.publish.maven.MavenPublication;
import org.gradle.api.tasks.SourceSet;
import org.gradle.api.tasks.SourceSetContainer;
import org.gradle.api.tasks.Exec;
import org.gradle.api.tasks.TaskProvider;
import org.gradle.jvm.toolchain.JavaLanguageVersion;
import org.openapitools.generator.gradle.plugin.tasks.GenerateTask;
import org.openapitools.generator.gradle.plugin.tasks.ValidateTask;
import com.github.gradle.node.NodeExtension;
import com.github.gradle.node.npm.task.NpmTask;
import com.github.gradle.node.npm.task.NpxTask;

import java.io.File;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Convention plugin applied to every leaf project ({@code :<lang>:<role>:<api>}).
 *
 * Provides two tasks on the leaf:
 *   - {@code validate} — runs {@code openApiValidate} against the leaf's spec
 *   - {@code generate} — runs {@code openApiGenerate} for the leaf's language/role
 *
 * For Kotlin leaves it also applies kotlin/spring/maven-publish, configures the
 * Java toolchain, wires generated sources into {@code main}, configures the
 * Maven publication, and wires {@code compileKotlin → generate}.
 *
 * <p><b>Runtime dependencies are NOT injected by this plugin.</b> Each leaf
 * declares its own {@code dependencies { ... }} block — that keeps dependency
 * choices visible at the call site even at the cost of a small amount of
 * duplication between sibling leaves.
 *
 * <p>.NET leaves get validate/generate plus {@code dotnetBuild} and
 * {@code dotnetPack} tasks that invoke the {@code dotnet} CLI against the
 * generated solution/project files.
 */
public class OpenApiCodegenPlugin implements Plugin<Project> {

    private static final String GROUP = "openapi";
    private static final String GROUP_ID = "com.endatix.cloud";
    /** Root namespace segment for generated .NET packages. */
    private static final String DOTNET_ROOT = "Endatix";

    @Override
    public void apply(Project project) {
        ProjectCoords coords = ProjectCoords.from(project);
        if (coords == null) {
            throw new IllegalStateException(
                "endatix.openapi-codegen must be applied at a leaf path " +
                "':<lang>:<role>:<api>'; got " + project.getPath());
        }

        OpenApiCodegenExtension ext = project.getExtensions()
                .create("openapi", OpenApiCodegenExtension.class);
        ext.getSpec().convention(coords.api + "-api.yaml");

        // 'base' provides the lifecycle 'clean' task so generated output under
        // build/ gets removed by `./gradlew clean`. No-op for Kotlin leaves
        // (the Java plugin pulls it in transitively).
        project.getPluginManager().apply("base");

        if ("typescript".equals(coords.lang)) {
            // TypeScript leaves use Orval instead of openapi-generator.
            // Skip the ValidateTask/GenerateTask registration.
            wireTypescript(project, coords, ext);
            return;
        }

        Provider<File> specFile = ext.getSpec().map(name ->
                new File(project.getRootDir(), "specifications/" + name));

        registerValidate(project, specFile);
        TaskProvider<GenerateTask> generate = registerGenerate(project, coords, ext, specFile);

        if ("kotlin".equals(coords.lang)) {
            wireKotlin(project, coords, generate);
        } else if ("typescript".equals(coords.lang)) {
            wireTypescript(project, coords, ext);
        } else {
            wireDotnet(project, coords, ext, generate);
        }
    }

    // ────────────────────────────── tasks ──────────────────────────────

    private void registerValidate(Project project, Provider<File> specFile) {
        project.getTasks().register("validate", ValidateTask.class, task -> {
            task.setGroup(GROUP);
            task.setDescription("Validate the OpenAPI specification");
            task.getInputSpec().fileProvider(specFile);
        });
    }

    private TaskProvider<GenerateTask> registerGenerate(Project project, ProjectCoords c,
                                                        OpenApiCodegenExtension ext,
                                                        Provider<File> specFile) {
        return project.getTasks().register("generate", GenerateTask.class, task -> {
            task.setGroup(GROUP);
            task.setDescription("Generate " + describe(c) + " for " + c.cap + " API");
            task.getGeneratorName().set(generatorName(c));
            task.getInputSpec().fileProvider(specFile);
            task.getOutputDir().fileProvider(outputDir(project, c));

            String defApi   = defaultApiPackage(c);
            String defModel = defaultModelPackage(c);
            if (defApi   != null) task.getApiPackage().set(ext.getApiPackage().orElse(defApi));
            if (defModel != null) task.getModelPackage().set(ext.getModelPackage().orElse(defModel));

            task.getReservedWordsMappings().set(ext.getReservedWordsMappings());

            // configOptions layered: defaults  →  computed identity  →  user overrides
            task.getConfigOptions().putAll(project.provider(() -> Defaults.forCoords(c)));
            task.getConfigOptions().putAll(identityOptions(project, c, ext));
            task.getConfigOptions().putAll(ext.getConfigOptions());
        });
    }

    // ────────────────────────────── derivations ──────────────────────────────

    private static String generatorName(ProjectCoords c) {
        if ("kotlin".equals(c.lang)) {
            return "client".equals(c.role) ? "kotlin" : "kotlin-spring";
        }
        if ("typescript".equals(c.lang)) {
            return "typescript"; // not used by openapi-generator; Orval handles generation
        }
        return "client".equals(c.role) ? "csharp" : "aspnetcore";
    }

    private static String describe(ProjectCoords c) {
        if ("kotlin".equals(c.lang)) {
            return "client".equals(c.role) ? "Kotlin client" : "Kotlin Spring server";
        }
        if ("typescript".equals(c.lang)) {
            return "TypeScript client (Orval)";
        }
        return "client".equals(c.role) ? ".NET client" : "ASP.NET Core server";
    }

    private static Provider<File> outputDir(Project project, ProjectCoords c) {
        // Always under the leaf's own build directory, regardless of language.
        return project.getLayout().getBuildDirectory().dir("generated").map(d -> d.getAsFile());
    }

    /**
     * .NET namespace base: {@code Endatix.<Api>.Api}, e.g. {@code Endatix.Public.Api}.
     * When the API name equals the company root (today's monolith leaf {@code endatix}),
     * the segment is collapsed to {@code Endatix.Api} to avoid a duplicated {@code Endatix.Endatix.*}
     * namespace, which breaks C# name resolution in generated fully-qualified references.
     */
    private static String dotnetApiBase(ProjectCoords c) {
        return DOTNET_ROOT.equalsIgnoreCase(c.cap)
                ? DOTNET_ROOT + ".Api"
                : DOTNET_ROOT + "." + c.cap + ".Api";
    }

    private static String defaultApiPackage(ProjectCoords c) {
        if ("kotlin".equals(c.lang)) {
            return null; // Kotlin: derived from packageName by the generator
        }
        if ("server".equals(c.role)) {
            return dotnetApiBase(c) + ".Server.Contract.Controllers";
        }
        return null; // csharp client doesn't use apiPackage
    }

    private static String defaultModelPackage(ProjectCoords c) {
        if ("kotlin".equals(c.lang)) {
            return null; // Kotlin: derived from packageName by the generator
        }
        if ("server".equals(c.role)) {
            return dotnetApiBase(c) + ".Server.Contract.Models";
        }
        return null;
    }

    private static Provider<Map<String, String>> identityOptions(
            Project project, ProjectCoords c, OpenApiCodegenExtension ext) {
        return project.provider(() -> {
            Map<String, String> m = new LinkedHashMap<>();
            String version = String.valueOf(project.getVersion());
            if ("kotlin".equals(c.lang)) {
                String defaultArtifact = "client".equals(c.role)
                        ? c.api + "-api-client"
                        : c.api + "-api-server-contract";
                String defaultPkgName = GROUP_ID + "." + c.dottedApi() + ".api." + c.role;
                m.put("groupId",         GROUP_ID);
                m.put("artifactId",      defaultArtifact);
                m.put("artifactVersion", version);
                m.put("packageName",     ext.getPackageName().getOrElse(defaultPkgName));
            } else {
                String defaultPkg = "client".equals(c.role)
                        ? dotnetApiBase(c) + ".Client"
                        : dotnetApiBase(c) + ".Server.Contract";
                String pkg = ext.getPackageName().getOrElse(defaultPkg);
                m.put("packageName",    pkg);
                m.put("packageVersion", version);
                if ("server".equals(c.role)) {
                    m.put("packageTitle",       c.cap + " Api Server Contracts");
                    m.put("packageDescription", "Endatix " + c.cap + " API Server Contracts generated from OpenAPI specification");
                } else {
                    m.put("packageTitle", c.cap + " API Client");
                }
            }
            return m;
        });
    }

    // ────────────────────────────── .NET wiring ──────────────────────────────

    private void wireDotnet(Project project, ProjectCoords c,
                            OpenApiCodegenExtension ext,
                            TaskProvider<GenerateTask> generate) {
        Provider<File> genDir = outputDir(project, c);

        // dotnetBuild: restore + build the generated .sln
        TaskProvider<Exec> dotnetBuild = project.getTasks().register("dotnetBuild", Exec.class, task -> {
            task.setGroup("build");
            task.setDescription("Build generated .NET project for " + c.cap + " API");
            task.dependsOn(generate);
            task.setWorkingDir(genDir);
            task.commandLine("dotnet", "build", "-c", "Release");
        });

        // dotnetPack: pack the generated .csproj into a NuGet package
        String packagesDir = project.getRootProject().getLayout().getBuildDirectory()
                .dir("packages/nuget").get().getAsFile().getAbsolutePath();
        TaskProvider<Exec> dotnetPack = project.getTasks().register("dotnetPack", Exec.class, task -> {
            task.setGroup("build");
            task.setDescription("Pack .NET NuGet package for " + c.cap + " API");
            task.dependsOn(dotnetBuild);
            task.doFirst(t -> new File(packagesDir).mkdirs());
            task.setWorkingDir(genDir);
            java.util.List<String> args = new java.util.ArrayList<>(java.util.List.of(
                    "dotnet", "pack", "-c", "Release",
                    "--no-build", "--output", packagesDir,
                    "-p:PackageVersion=" + project.getVersion()));
            // RepositoryUrl links the package to its GitHub repo on GitHub Packages
            // (shows it on the repo's Packages page). Set in gradle.properties.
            Object repoUrl = project.findProperty("repositoryUrl");
            if (repoUrl != null && !repoUrl.toString().isBlank()) {
                args.add("-p:RepositoryUrl=" + repoUrl);
            }
            task.setCommandLine(args);
        });

        // dotnetPublish: push .nupkg to Azure Artifacts
        project.getTasks().register("dotnetPublish", Exec.class, task -> {
            task.setGroup("publish");
            task.setDescription("Push NuGet package for " + c.cap + " API to Azure Artifacts");
            task.dependsOn(dotnetPack);
            String defaultPkg = "client".equals(c.role)
                    ? "Endatix.Cloud." + c.cap + ".Api.Client"
                    : "Endatix.Cloud." + c.cap + ".Api.Server.Contract";
            String pkg = ext.getPackageName().getOrElse(defaultPkg);
            String nupkgPath = packagesDir + "/" + pkg + "." + project.getVersion() + ".nupkg";
            task.commandLine("dotnet", "nuget", "push", nupkgPath,
                    "--source", "Endatix.NuGet",
                    "--api-key", firstNonEmpty(
                            propOrEnv(project, "nugetApiKey", "NUGET_API_KEY"), "az"),
                    "--skip-duplicate");
        });

        // Wire into the base 'build' lifecycle
        project.getTasks().named("assemble").configure(t -> t.dependsOn("dotnetPack"));
    }

    // ────────────────────────────── Kotlin wiring ──────────────────────────────

    private void wireKotlin(Project project, ProjectCoords c, TaskProvider<GenerateTask> generate) {
        PluginManager pm = project.getPluginManager();
        pm.apply("maven-publish");
        pm.apply("org.jetbrains.kotlin.jvm");
        if ("server".equals(c.role)) {
            pm.apply("org.jetbrains.kotlin.plugin.spring");
            pm.apply("org.springframework.boot");
            project.getTasks().named("bootJar").configure(t -> t.setEnabled(false));
        }

        // Java toolchain 21
        JavaPluginExtension java = project.getExtensions().getByType(JavaPluginExtension.class);
        java.getToolchain().getLanguageVersion().set(JavaLanguageVersion.of(21));

        // Wire generated kotlin sources into the main source set
        SourceSetContainer sourceSets = project.getExtensions().getByType(SourceSetContainer.class);
        SourceSet main = sourceSets.getByName("main");
        Object kotlinExt = main.getExtensions().getByName("kotlin");
        if (kotlinExt instanceof SourceDirectorySet) {
            ((SourceDirectorySet) kotlinExt).srcDir(
                    project.getLayout().getBuildDirectory().dir("generated/src/main/kotlin"));
        } else {
            throw new IllegalStateException(
                "Expected SourceDirectorySet for kotlin source set extension, got " +
                kotlinExt.getClass().getName());
        }

        // compileKotlin must run after generate
        project.getTasks().named("compileKotlin").configure(t -> t.dependsOn(generate));


        // Publishing: Azure Artifacts repo + Maven publication
        PublishingExtension publishing = project.getExtensions().getByType(PublishingExtension.class);
        publishing.repositories(repos -> repos.maven(m -> {
            m.setName("AzureDevOpsArtifacts");
            m.setUrl(project.uri(firstNonEmpty(
                    propOrEnv(project, "azureDevOpsUrl", "AZURE_DEVOPS_MAVEN_URL"),
                    "https://pkgs.dev.azure.com/endatix/_packaging/Endatix.NuGet/maven/v1")));
            m.credentials(creds -> {
                creds.setUsername(firstNonEmpty(
                        propOrEnv(project, "azureDevOpsUsername", "AZURE_DEVOPS_USERNAME"), "az"));
                creds.setPassword(firstNonEmpty(
                        propOrEnv(project, "azureDevOpsToken", "AZURE_DEVOPS_TOKEN"), ""));
            });
        }));

        String artifactSuffix = "client".equals(c.role) ? "api-client" : "api-server-contract";
        String publishName    = "client".equals(c.role) ? "API Client" : "API Server Contract";
        publishing.publications(pubs -> pubs.create("maven", MavenPublication.class, mp -> {
            mp.setGroupId(GROUP_ID);
            mp.setArtifactId(c.api + "-" + artifactSuffix);
            mp.from(project.getComponents().getByName("java"));
            mp.pom(pom -> {
                pom.getName().set(c.cap + " " + publishName);
                pom.getDescription().set(
                        "Endatix " + c.cap + " " + publishName + " - Generated from OpenAPI specification");
            });
        }));
    }

    // ────────────────────────────── TypeScript (Orval) wiring ──────────────────────────────

    /** Node.js LTS version downloaded and managed by the gradle-node-plugin. */
    private static final String NODE_VERSION = "22.18.0";

    private void wireTypescript(Project project, ProjectCoords c, OpenApiCodegenExtension ext) {
        // Apply the node-gradle plugin — it manages Node/npm download so no
        // system Node is required in the CI container or on developer machines.
        project.getPluginManager().apply("com.github.node-gradle.node");

        NodeExtension nodeExt = project.getExtensions().getByType(NodeExtension.class);
        nodeExt.getVersion().set(NODE_VERSION);
        nodeExt.getDownload().set(true);

        // npmInstall is registered automatically by the node-gradle plugin.
        // We just reference it by name as a dependency for downstream tasks.

        // generate: run orval to produce TypeScript client
        TaskProvider<NpxTask> generate = project.getTasks().register("generate", NpxTask.class, task -> {
            task.setGroup(GROUP);
            task.setDescription("Generate TypeScript client (Orval) for " + c.cap + " API");
            task.dependsOn("npmInstall");
            task.getCommand().set("orval");
        });

        // tscBuild: compile TypeScript to JavaScript + declarations
        TaskProvider<NpxTask> tscBuild = project.getTasks().register("tscBuild", NpxTask.class, task -> {
            task.setGroup("build");
            task.setDescription("Compile TypeScript for " + c.cap + " API client");
            task.dependsOn(generate);
            task.getCommand().set("tsc");
            task.getArgs().set(Arrays.asList("--project", "tsconfig.build.json"));
        });

        // npmVersion: stamp the Gradle project version into package.json so the
        // packed tarball and published package carry the same version as all
        // other language artifacts (NuGet, Maven, Python).
        TaskProvider<NpmTask> npmVersion = project.getTasks().register("npmVersion", NpmTask.class, task -> {
            task.setGroup("build");
            task.setDescription("Stamp Gradle project version into package.json for " + c.cap + " API client");
            task.dependsOn(tscBuild);
            task.getArgs().set(project.provider(() -> Arrays.asList(
                    "version", String.valueOf(project.getVersion()),
                    "--no-git-tag-version", "--allow-same-version")));
        });

        // npmPack: create a tarball in build/packages/npm/
        String packagesDir = project.getRootProject().getLayout().getBuildDirectory()
                .dir("packages/npm").get().getAsFile().getAbsolutePath();
        TaskProvider<NpmTask> npmPack = project.getTasks().register("npmPack", NpmTask.class, task -> {
            task.setGroup("build");
            task.setDescription("Pack npm package for " + c.cap + " API client");
            task.dependsOn(npmVersion);
            task.doFirst(t -> new File(packagesDir).mkdirs());
            task.getArgs().set(Arrays.asList("pack", "--pack-destination", packagesDir));
        });

        // npmPublish: publish to registry
        project.getTasks().register("npmPublish", NpmTask.class, task -> {
            task.setGroup("publish");
            task.setDescription("Publish npm package for " + c.cap + " API client");
            task.dependsOn(npmPack);
            task.getArgs().set(Arrays.asList("publish"));
        });

        // Wire into the base 'build' lifecycle
        project.getTasks().named("assemble").configure(t -> t.dependsOn("npmPack"));
    }

    // ────────────────────────────── small helpers ──────────────────────────────

    private static String propOrEnv(Project project, String propName, String envName) {
        Object p = project.findProperty(propName);
        if (p != null) return p.toString();
        return System.getenv(envName);
    }

    private static String firstNonEmpty(String... values) {
        for (String v : values) {
            if (v != null && !v.isEmpty()) return v;
        }
        return "";
    }
}

