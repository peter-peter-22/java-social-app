plugins {
    id("java-library-conventions")
}

version = "0.0.1-SNAPSHOT"

dependencies {
    // The contract types the algorithm moves through: the object store port, asset ids and prefixes,
    // and the transformation specs. The workers compile against them, so they are api.
    api(project(":media-contract"))

    // The architecture guard: this module stays framework-free.
    testImplementation(libs.archunit.junit5)
}
