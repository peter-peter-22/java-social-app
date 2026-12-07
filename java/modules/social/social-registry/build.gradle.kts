plugins {
    id("spring-library-conventions")
}

version = "0.0.1-SNAPSHOT"

dependencies {
    // modules
    implementation(project(":cockroach-db"))
    implementation(project(":social-contract"))

    // The store tests boot their own schema from this module's changelog against a testcontainer.
    testImplementation(testFixtures(project(":cockroach-db")))
}
