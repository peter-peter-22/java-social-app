plugins {
    id("spring-library-conventions")
}

version = "0.0.1-SNAPSHOT"

dependencies {
    // The Spring Boot 4 OpenTelemetry starter: Micrometer observation/metrics, the Micrometer tracing
    // bridge, the OTLP exporters, and the OpenTelemetry SDK. Every deployable that depends on this
    // module exports traces, metrics, and logs over OTLP HTTP without per-deployable setup.
    api("org.springframework.boot:spring-boot-starter-opentelemetry")

    // Logback appender that forwards the log events to the Spring Boot OpenTelemetry SDK.
    implementation(libs.opentelemetry.logback.appender)
}
