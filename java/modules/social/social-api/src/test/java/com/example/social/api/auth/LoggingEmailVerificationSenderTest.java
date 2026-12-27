package com.example.social.api.auth;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import static org.assertj.core.api.Assertions.assertThat;

/** The development sender must never put a usable verification token into the logs. */
class LoggingEmailVerificationSenderTest {

    @Test
    void logsTheRecipientButNeverTheRawVerificationToken() {
        var logger = (Logger) LoggerFactory.getLogger(LoggingEmailVerificationSender.class);
        var appender = new ListAppender<ILoggingEvent>();
        appender.start();
        logger.addAppender(appender);
        try {
            new LoggingEmailVerificationSender().sendVerification("user@example.com", "ev1_very-secret-token");
            assertThat(appender.list)
                    .extracting(ILoggingEvent::getFormattedMessage)
                    .anyMatch(message -> message.contains("user@example.com"))
                    .noneMatch(message -> message.contains("ev1_very-secret-token"));
        } finally {
            logger.detachAppender(appender);
        }
    }
}
