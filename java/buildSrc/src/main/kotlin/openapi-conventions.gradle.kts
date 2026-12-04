// OpenAPI generation conventions for Spring Boot deployables.
//
// The checked-in openapi/*.yaml files are the contract: CI fails on drift.
// Regenerate with: ./gradlew :<module>:generateOpenApiDocs && git add openapi/
//
// Generation runs from a MockMvc test (OpenApiGenerationTest in the module),
// not from the springdoc gradle plugin: the plugin boots the full application,
// which needs the compose stack (DB, RabbitMQ, Minio). The test builds the same
// springdoc model against the controllers with mocked use cases, so it needs no
// infrastructure and its output is byte-identical in intent.
//
// The guided rule lives in guides/gradle/openapi.md.

plugins {
    java
}

// The version catalog; looked up by name like in java-conventions.
val catalog = extensions.getByType<VersionCatalogsExtension>().named("libs")

dependencies {
    // Serves /v3/api-docs(.yaml) + swagger-ui at runtime (dev/debug only).
    implementation(catalog.findLibrary("springdoc-openapi-starter-webmvc-ui").get())
    testImplementation(catalog.findLibrary("springdoc-openapi-starter-webmvc-ui").get())
}

val generateOpenApiDocs by tasks.registering(Test::class) {
    group = LifecycleBasePlugin.VERIFICATION_GROUP
    description = "Generates the OpenAPI YAML contract into build/generated/openapi/ (no infrastructure needed)."
    testClassesDirs = sourceSets["test"].output.classesDirs
    classpath = sourceSets["test"].runtimeClasspath
    // The single generation test; the normal `test` task excludes it (see below).
    filter { includeTestsMatching("*.OpenApiGenerationTest") }
    systemProperty(
        "openapi.outputDir",
        layout.buildDirectory.dir("generated/openapi").get().asFile.absolutePath
    )
    // Always re-run: its output is the contract under review.
    outputs.upToDateWhen { false }
}

tasks.withType<Test>().configureEach {
    if (name != generateOpenApiDocs.name) {
        filter { excludeTestsMatching("*.OpenApiGenerationTest") }
    }
}

tasks.register("verifyOpenApi") {
    group = LifecycleBasePlugin.VERIFICATION_GROUP
    description = "Fails when the generated OpenAPI YAML differs from the checked-in openapi/*.yaml contract."
    dependsOn("generateOpenApiDocs")
    doLast {
        val generated = layout.buildDirectory.dir("generated/openapi").get().asFile
        val checkedIn = layout.projectDirectory.dir("openapi").asFile
        val problems = mutableListOf<String>()
        if (!checkedIn.isDirectory) {
            throw GradleException("missing checked-in contract directory: ${checkedIn} "
                    + "(run 'generateOpenApiDocs copyOpenApiDocs' first)")
        }
        val generatedFiles = generated.listFiles { f -> f.extension == "yaml" }?.toList().orEmpty()
        if (generatedFiles.isEmpty()) {
            throw GradleException("no generated OpenAPI YAML in ${generated}; "
                    + "check the openApi block configuration")
        }
        for (file in generatedFiles.sortedBy { it.name }) {
            val expected = checkedIn.resolve(file.name)
            if (!expected.isFile) {
                problems += "missing checked-in contract for generated ${file.name}"
            } else if (!expected.readBytes().contentEquals(file.readBytes())) {
                problems += "drift in ${file.name}: run 'generateOpenApiDocs copyOpenApiDocs' and commit"
            }
        }
        if (problems.isNotEmpty()) {
            throw GradleException("OpenAPI contract verification failed:\n- " + problems.joinToString("\n- "))
        }
    }
}
