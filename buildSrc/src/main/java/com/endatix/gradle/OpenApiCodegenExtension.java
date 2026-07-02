package com.endatix.gradle;

import org.gradle.api.provider.MapProperty;
import org.gradle.api.provider.Property;

/**
 * DSL extension exposed to leaf {@code build.gradle} files as {@code openapi { ... }}.
 *
 * Every property is optional; sensible defaults are derived from the leaf's
 * project path (e.g. {@code :kotlin:client:endatix} ⇒ spec
 * {@code endatix-api.yaml}, package {@code com.endatix.cloud.endatix.api.client.*}).
 */
public abstract class OpenApiCodegenExtension {

    /** Spec filename relative to {@code specifications/}. Defaults to {@code ${project.name}-api.yaml}. */
    public abstract Property<String> getSpec();

    /** Override the generated API package / namespace. */
    public abstract Property<String> getApiPackage();

    /** Override the generated model package / namespace. */
    public abstract Property<String> getModelPackage();

    /** Override the published artifactId (Kotlin) or NuGet packageName (.NET). */
    public abstract Property<String> getPackageName();

    /** Reserved-word remappings passed to the generator (e.g. {@code [off: 'Off']}). */
    public abstract MapProperty<String, String> getReservedWordsMappings();

    /** Extra generator config options merged on top of the language/role defaults (highest precedence). */
    public abstract MapProperty<String, String> getConfigOptions();
}

