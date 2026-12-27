plugins {
    id("spring-library-conventions")
    // The version is pinned in buildSrc/build.gradle.kts like the other convention plugins.
    id("org.hibernate.orm")
    `jvm-test-suite`
    idea
}

hibernate {
    enhancement {}
}

version = "0.0.1-SNAPSHOT"

dependencies {
    // modules
    implementation(project(":cockroach-db"))
    implementation(project(":media-contract"))
    // The shared JSON shape of the jsonb transformation specs.
    implementation(project(":media-json"))
    testImplementation(testFixtures(project(":cockroach-db")))

    // The properties customizer that installs the shared JSON format mapper into Hibernate.
    implementation("org.springframework.boot:spring-boot-hibernate")

    // The pre-migration database bootstrap hooks the Liquibase bean (SpringLiquibase) so the
    // region bootstrap runs before the changelog is applied.
    implementation("org.springframework.boot:spring-boot-starter-liquibase")
}

// The IDE sees the verification sources like the other custom suites (cockroach-db, object-storage).
idea {
    module {
        testSources.from(file("src/serviceVerificationTest/java"))
        testResources.from(file("src/serviceVerificationTest/resources"))
    }
}

// The media-registry multi-region service verification suite. It is NOT attached to check: it
// starts a three-region CockroachDB cluster plus a single-node one-region cluster, runs the real
// Liquibase changelog and Hibernate validation, and probes the region-column DDL shape. Rules and
// measured results: src/serviceVerificationTest/AGENTS.md
testing {
    suites {
        register<JvmTestSuite>("serviceVerificationTest") {
            dependencies {
                implementation(project())
                implementation(project(":media-contract"))
                // The real adapter context: Liquibase migrations, JPA entities and repositories.
                implementation("org.springframework.boot:spring-boot-starter-test")
                implementation("org.springframework.boot:spring-boot-starter-data-jpa")
                implementation("org.springframework.boot:spring-boot-starter-liquibase")
                // The cluster fixture drives real containers with plain JDBC.
                implementation("org.testcontainers:testcontainers")
                runtimeOnly("org.postgresql:postgresql")
                runtimeOnly("org.junit.platform:junit-platform-launcher")
            }

            targets {
                all {
                    testTask.configure {
                        description = "Certifies the media registry on CockroachDB v25.3.2: composite " +
                            "region-column DDL shape and EXPLAIN checks, real migrations and Hibernate " +
                            "validate/CRUD on a three-region cluster and a one-region database."
                        group = LifecycleBasePlugin.VERIFICATION_GROUP
                        shouldRunAfter(tasks.test)
                        // One cluster per test class; the scenarios share their databases in order.
                        maxParallelForks = 1
                        // Asking for the certificate always runs it: a cached green result would hide a
                        // changed image or a flaky check.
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
