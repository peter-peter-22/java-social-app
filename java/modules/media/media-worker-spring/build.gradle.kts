plugins {
    id("spring-library-conventions")
}

version = "0.0.1-SNAPSHOT"

dependencies {
    // The neutral algorithm and the contract types the adapters carry.
    api(project(":media-worker-core"))

    // The observability shared module: the observation registry, meter registry, and the MDC helper
    // of the worker transform observation.
    implementation(project(":observability"))

    // The JSON shape of the messages (the completion body and the queued commands).
    implementation(project(":media-json"))

    // The transports of the adapters: RestClient for the completion call, AMQP for the listener.
    implementation("org.springframework.boot:spring-boot-starter-webmvc")
    implementation("org.springframework.boot:spring-boot-starter-amqp")
}
