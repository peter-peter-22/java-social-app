plugins {
    `java-test-fixtures`
    `jvm-test-suite`
    id("spring-library-conventions")
    idea
}

version = "0.0.1-SNAPSHOT"

dependencies {

    // The Minio adapter implements the ObjectStore port of the clean media service.
    implementation(project(":media-contract"))

    // minio
    implementation(libs.minio)

    // observation of the object-store port calls (spans and metrics)
    implementation("io.micrometer:micrometer-observation")

    // validation
    implementation("org.springframework.boot:spring-boot-starter-validation")

    // test fixtures
    testFixturesImplementation("org.springframework.boot:spring-boot-starter-test")
    testFixturesApi("org.testcontainers:testcontainers-junit-jupiter")
    testFixturesImplementation("org.testcontainers:testcontainers-minio")
}

// The IDE sees the verification sources like the other custom suites (media-api, social-api).
idea {
    module {
        testSources.from(file("src/serviceVerificationTest/java"))
    }
}

// The two-site MinIO bucket replication service verification suite. It is NOT attached to check:
// it starts two Silo containers and stops/restarts a site, so it runs on demand and on image
// changes. Rules and measured results: src/serviceVerificationTest/AGENTS.md
testing {
    suites {
        register<JvmTestSuite>("serviceVerificationTest") {
            dependencies {
                implementation(project())
                // JUnit 5 + AssertJ resolve from the Spring Boot BOM (spring-library-conventions).
                implementation("org.junit.jupiter:junit-jupiter")
                implementation("org.assertj:assertj-core")
                // The two sites and the one-shot mc administration containers.
                implementation("org.testcontainers:testcontainers")
                // The suite drives the Minio java client directly to observe the replicated objects.
                implementation(libs.minio)
                runtimeOnly("org.junit.platform:junit-platform-launcher")
            }

            targets {
                all {
                    testTask.configure {
                        description = "Certifies the pinned Silo/MinIO bucket replication: versioning, " +
                            "two-way async media replication, delete markers, catch-up, copy and lifecycle behavior."
                        group = LifecycleBasePlugin.VERIFICATION_GROUP
                        shouldRunAfter(tasks.test)
                        // One two-site cluster; later scenarios stop and restart a site.
                        maxParallelForks = 1
                        // Asking for the certificate always runs it: a cached green result would hide a
                        // changed image or a flaky catch-up scenario.
                        outputs.upToDateWhen { false }
                        // The recorded capability probes are printed as [verification] lines.
                        testLogging {
                            showStandardStreams = true
                            events("passed", "failed", "skipped")
                            exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
                        }
                    }
                }
            }
        }
    }
}