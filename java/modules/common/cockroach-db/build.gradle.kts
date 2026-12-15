plugins {
	`java-test-fixtures`
	`jvm-test-suite`
	id("spring-library-conventions")
	idea
}

version = "0.0.1-SNAPSHOT"

dependencies {

    // jpa
    api("org.springframework.boot:spring-boot-starter-data-jpa")

	// driver
	runtimeOnly("org.postgresql:postgresql")

	// liquibase
	implementation("org.springframework.boot:spring-boot-starter-liquibase")

	// test fixtures
	testFixturesImplementation("org.springframework.boot:spring-boot-starter-test")
	testFixturesApi("org.testcontainers:testcontainers-junit-jupiter")
	testFixturesImplementation("org.testcontainers:testcontainers-cockroachdb")
	testFixturesImplementation("org.springframework.boot:spring-boot-testcontainers")
}

// The IDE sees the verification sources like the other custom suites (media-api, social-api).
idea {
	module {
		testSources.from(file("src/serviceVerificationTest/java"))
	}
}

// The multi-region service verification suite. It is NOT attached to check: it starts six
// CockroachDB containers, kills nodes and changes cluster-wide availability, so it runs on demand
// and on image changes. Plan: planning/cockroachdb-multi-region-verification.md
testing {
	suites {
		register<JvmTestSuite>("serviceVerificationTest") {
			dependencies {
				implementation(project())
				// JUnit 5 + AssertJ resolve from the Spring Boot BOM (spring-library-conventions).
				implementation("org.junit.jupiter:junit-jupiter")
				implementation("org.assertj:assertj-core")
				// The cluster fixture drives real containers with plain JDBC; no Spring context.
				implementation("org.testcontainers:testcontainers")
				// The main source set depends on the driver as runtimeOnly; the suite needs it too.
				runtimeOnly("org.postgresql:postgresql")
				runtimeOnly("org.junit.platform:junit-platform-launcher")
			}

			targets {
				all {
					testTask.configure {
						description = "Certifies CockroachDB v25.3.2 multi-region mechanics: region and zone " +
							"survival, replica locality, global uniqueness and expected unavailability."
						group = LifecycleBasePlugin.VERIFICATION_GROUP
						shouldRunAfter(tasks.test)
						// One cluster; the scenarios change cluster-wide availability in order.
						maxParallelForks = 1
						// Asking for the certificate always runs it: a cached green result would hide a
						// changed image or a flaky outage scenario.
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