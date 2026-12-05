plugins {
    id("java-library-conventions")
}

version = "0.0.1-SNAPSHOT"

dependencies {
    // The architecture guard (modules/social/AGENTS.md): the contract cannot import Spring, JPA,
    // Minio, or Jackson, and cannot depend on any server module.
    testImplementation(libs.archunit.junit5)
}
