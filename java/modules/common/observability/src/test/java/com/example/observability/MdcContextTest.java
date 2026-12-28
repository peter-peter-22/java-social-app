package com.example.observability;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class MdcContextTest {

    @AfterEach
    void clearMdc() {
        MDC.clear();
    }

    @Test
    void setsFieldsForTheScopeAndRemovesThemWhenClosed() {
        try (var ignored = MdcContext.with(Map.of("upload.id", "u1", "region", "eu-west"))) {
            assertThat(MDC.get("upload.id")).isEqualTo("u1");
            assertThat(MDC.get("region")).isEqualTo("eu-west");
        }

        assertThat(MDC.getCopyOfContextMap()).isNullOrEmpty();
    }

    @Test
    void restoresThePreviousValueOfAnExistingField() {
        MDC.put("upload.id", "previous");

        try (var ignored = MdcContext.with("upload.id", "inner")) {
            assertThat(MDC.get("upload.id")).isEqualTo("inner");
        }

        assertThat(MDC.get("upload.id")).isEqualTo("previous");
    }
}
