package com.example.observability;

import io.opentelemetry.api.OpenTelemetry;
import io.opentelemetry.instrumentation.logback.appender.v1_0.OpenTelemetryAppender;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

/**
 * The one wiring every deployable needs beyond the OpenTelemetry starter: Spring Boot builds the
 * OpenTelemetry SDK from the OTLP properties, but it does not install the Logback appender into
 * it. The installer hands the SDK instance to the appender configured by
 * {@code logback-spring.xml}.
 *
 * <p>The configuration is an auto-configuration, so the deployables keep their narrow component
 * scans and simply depend on this module.</p>
 */
@AutoConfiguration(afterName = "org.springframework.boot.opentelemetry.autoconfigure.OpenTelemetrySdkAutoConfiguration")
@ConditionalOnClass({OpenTelemetry.class, OpenTelemetryAppender.class})
public final class ObservabilityAutoConfiguration {

    private ObservabilityAutoConfiguration() {
    }

    @Bean
    @ConditionalOnBean(OpenTelemetry.class)
    @ConditionalOnMissingBean(OpenTelemetryAppenderInstaller.class)
    OpenTelemetryAppenderInstaller openTelemetryAppenderInstaller(OpenTelemetry openTelemetry) {
        return new OpenTelemetryAppenderInstaller(openTelemetry);
    }

    /** Installs the application's OpenTelemetry SDK into the Logback OTLP appender. */
    static final class OpenTelemetryAppenderInstaller implements InitializingBean {
        private final OpenTelemetry openTelemetry;

        OpenTelemetryAppenderInstaller(OpenTelemetry openTelemetry) {
            this.openTelemetry = openTelemetry;
        }

        @Override
        public void afterPropertiesSet() {
            OpenTelemetryAppender.install(openTelemetry);
        }
    }
}
