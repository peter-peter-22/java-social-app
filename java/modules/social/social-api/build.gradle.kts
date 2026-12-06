plugins {
    id("spring-project-conventions")
    id("openapi-conventions")
}

version = "0.0.1-SNAPSHOT"

dependencies {
    // web
    implementation("org.springframework.boot:spring-boot-starter-webmvc")
    testImplementation("org.springframework.boot:spring-boot-starter-webmvc-test")
    implementation("org.springframework.boot:spring-boot-starter-security")
    implementation("org.springframework.boot:spring-boot-starter-oauth2-resource-server")
    implementation("org.springframework.boot:spring-boot-starter-validation")

    // persistence: the API runs its own migrations and owns the persistence context
    // (same shape as media-api: the only writer, no second deployable yet).
    implementation("org.springframework.boot:spring-boot-starter-data-jpa")
    implementation("org.springframework.boot:spring-boot-starter-liquibase")

    // The context smoke test loads the real adapters against a testcontainer database.
    testImplementation(testFixtures(project(":cockroach-db")))
}
