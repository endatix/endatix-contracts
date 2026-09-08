package com.endatix.gradle;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/** Default OpenAPI generator config-option maps, keyed by language + role. */
final class Defaults {

    static final Map<String, String> KOTLIN_CLIENT;
    static final Map<String, String> KOTLIN_SERVER;
    static final Map<String, String> DOTNET_SERVER;
    static final Map<String, String> DOTNET_CLIENT;

    static {
        Map<String, String> kc = new LinkedHashMap<>();
        kc.put("library",                 "jvm-okhttp4");
        kc.put("serializationLibrary",    "jackson");
        kc.put("dateLibrary",             "java8");
        kc.put("omitGradleWrapper",       "true");
        kc.put("serializableModel",       "true");
        kc.put("hideGenerationTimestamp", "true");
        kc.put("enumPropertyNaming",      "camelCase");
        KOTLIN_CLIENT = Collections.unmodifiableMap(kc);

        Map<String, String> ks = new LinkedHashMap<>();
        ks.put("interfaceOnly",           "true");
        ks.put("useTags",                 "true");
        ks.put("delegatePattern",         "true");
        ks.put("useSpringBoot3",          "true");
        ks.put("reactive",                "false");
        ks.put("documentationProvider",   "none");
        ks.put("library",                 "spring-boot");
        ks.put("gradleBuildFile",         "false");
        ks.put("omitGradleWrapper",       "true");
        ks.put("serializableModel",       "true");
        ks.put("hideGenerationTimestamp", "true");
        KOTLIN_SERVER = Collections.unmodifiableMap(ks);

        Map<String, String> ds = new LinkedHashMap<>();
        ds.put("aspnetCoreVersion",      "8.0");
        ds.put("buildTarget",            "library");
        // Contract controllers must be abstract (compile-time enforcement for
        // implementers). Pin explicitly: openapi-generator 7.20+ no longer
        // derives these from buildTarget=library and would otherwise emit
        // virtual methods with TODO stub bodies.
        ds.put("classModifier",          "abstract");
        ds.put("operationModifier",      "abstract");
        ds.put("enumNameSuffix",         "");
        ds.put("enumValueSuffix",        "");
        ds.put("nullableReferenceTypes", "false");
        ds.put("operationIsAsync",       "true");
        ds.put("operationResultTask",    "true");
        ds.put("useDateTimeOffset",      "true");
        // System.Text.Json, not Newtonsoft. A host consuming these contracts serves them
        // alongside its own endpoints, which the platform runs on System.Text.Json; a second
        // serializer in the same process would apply different casing, null and enum rules
        // depending on which framework handled the request.
        ds.put("useNewtonsoft",          "false");
        ds.put("packageCopyright",       "Copyright © 2026 Endatix");
        ds.put("packageAuthors",         "Endatix Team");
        DOTNET_SERVER = Collections.unmodifiableMap(ds);

        Map<String, String> dc = new LinkedHashMap<>();
        dc.put("targetFramework",    "net8.0");
        dc.put("netCoreProjectFile", "true");
        dc.put("operationResultTask","true");
        DOTNET_CLIENT = Collections.unmodifiableMap(dc);
    }

    private Defaults() {}

    static Map<String, String> forCoords(ProjectCoords c) {
        if ("kotlin".equals(c.lang)) {
            return "client".equals(c.role) ? KOTLIN_CLIENT : KOTLIN_SERVER;
        }
        return "client".equals(c.role) ? DOTNET_CLIENT : DOTNET_SERVER;
    }
}

