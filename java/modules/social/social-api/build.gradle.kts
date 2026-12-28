plugins {
    id("spring-project-conventions")
    id("openapi-conventions")
    `jvm-test-suite`
    idea
}

version = "0.0.1-SNAPSHOT"

idea {
    module {
        testSources.from(file("src/integrationTest/java"))
        testResources.from(file("src/integrationTest/resources"))
    }
}

dependencies {
    // modules
    implementation(project(":observability"))
    implementation(project(":social-contract"))
    // The driven adapters: the JPA registry (entities, stores, migrations) behind the API.
    implementation(project(":social-registry"))
    // Upload-permission issuance and finalized-manifest reads: HTTP only through the media client.
    implementation(project(":media-client"))

    // web
    implementation("org.springframework.boot:spring-boot-starter-webmvc")
    testImplementation("org.springframework.boot:spring-boot-starter-webmvc-test")
    implementation("org.springframework.boot:spring-boot-starter-security")
    implementation("org.springframework.boot:spring-boot-starter-oauth2-resource-server")
    implementation("org.springframework.boot:spring-boot-starter-validation")

    // persistence: the API runs the registry's migrations and owns the persistence context
    // (same shape as media-api: the only writer, no second deployable yet).
    implementation("org.springframework.boot:spring-boot-starter-data-jpa")
    implementation("org.springframework.boot:spring-boot-starter-liquibase")

    // The application services own their transaction boundaries.
    implementation("org.springframework:spring-tx")

    // The context smoke test loads the real adapters against a testcontainer database.
    testImplementation(testFixtures(project(":cockroach-db")))

    // JDBC observations (spans and metrics) of the social registry queries.
    implementation(platform(libs.datasource.micrometer.bom))
    implementation("net.ttddyy.observation:datasource-micrometer-spring-boot")
    implementation("net.ttddyy.observation:datasource-micrometer-opentelemetry")
}

testing {
    suites {
        register<JvmTestSuite>("integrationTest") {
            dependencies {
                implementation(project())
                implementation(project(":social-contract"))
                // The social client drives the end-to-end test: HTTP only, no in-process ports.
                implementation(project(":social-client"))
                // The media client drives the upload side of the joint post+upload workflow.
                implementation(project(":media-client"))

                implementation("org.springframework.boot:spring-boot-starter-test")
                implementation("org.springframework.boot:spring-boot-starter-security")
                implementation("org.springframework.boot:spring-boot-starter-oauth2-resource-server")
                implementation("org.springframework.boot:spring-boot-starter-webmvc")
                implementation("org.springframework.boot:spring-boot-starter-webmvc-test")

                // The compose stack the end-to-end test boots (ComposeContainer, local compose mode).
                implementation("org.testcontainers:testcontainers")

                runtimeOnly("org.junit.platform:junit-platform-launcher")
            }

            targets {
                all {
                    testTask.configure {
                        description = "Runs the joint post+upload end-to-end test: boots the joint compose stack and drives both APIs through their clients."
                        group = LifecycleBasePlugin.VERIFICATION_GROUP
                        shouldRunAfter(tasks.test)
                        // The joint stack runs both worker jars in the media dev image; the jars
                        // must exist before the stack starts.
                        dependsOn(
                            ":image-worker:bootJar",
                            ":video-worker:bootJar",
                            ":media-api:bootJar",
                            ":social-api:buildComposeImages"
                        )
                    }
                }
            }
        }
    }
}

// The docker image the joint compose stack runs: the JDK + libvips/ffmpeg worker dev image of
// the media service (modules/media/deployment/media.Dockerfile). Building it is cached by docker
// and cheap when the image exists; one command then covers the whole end-to-end run:
// ./gradlew :social-api:integrationTest
val buildComposeImages by tasks.registering(Exec::class) {
    group = LifecycleBasePlugin.VERIFICATION_GROUP
    description = "Builds the docker image used by the joint compose stack: the media worker's dev image."
    workingDir = file("../../media/deployment")
    commandLine("bash", "build.bash")
}
