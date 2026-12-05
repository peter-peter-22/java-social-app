plugins {
    id("spring-library-conventions")
}

version = "0.0.1-SNAPSHOT"

dependencies {
    // modules: the contract types of the social service.
    api(project(":social-contract"))

    // The outbound HTTP client: the shared Spring RestClient (root AGENTS.md conventions). The
    // builder type is part of this module's API, so consumers see it.
    api("org.springframework:spring-web")

    // The media side of the joint post+upload workflow: posts reference finalized media uploads,
    // resolved through the media client over HTTP (modules/social/AGENTS.md).
    api(project(":media-client"))

    // The architecture guard: the client talks HTTP only and never touches the server internals.
    testImplementation(libs.archunit.junit5)
}
