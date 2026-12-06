/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.instrumentation.log4j.contextdata.v2_17;

import static org.assertj.core.api.Assertions.assertThat;

import io.opentelemetry.api.baggage.Baggage;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.context.Scope;
import io.opentelemetry.instrumentation.log4j.contextdata.ListAppender;
import io.opentelemetry.instrumentation.log4j.contextdata.Log4j2BaggageTest;
import io.opentelemetry.instrumentation.testing.junit.InstrumentationExtension;
import io.opentelemetry.instrumentation.testing.junit.LibraryInstrumentationExtension;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.ThreadContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

class LibraryLog4j2BaggageTest extends Log4j2BaggageTest {
  @RegisterExtension
  private static final InstrumentationExtension testing = LibraryInstrumentationExtension.create();

  @Override
  public InstrumentationExtension getInstrumentationExtension() {
    return testing;
  }

  @Test
  void preservesApplicationBaggage() {
    Baggage baggage = Baggage.builder().put("collision", "otel").put("other", "other").build();
    ThreadContext.put("baggage.collision", "application");
    try (Scope ignored = baggage.makeCurrent()) {
      Span span =
          testing.runWithSpan(
              "test",
              () -> {
                LogManager.getLogger("TestLogger").info("collision");
                return Span.current();
              });
      assertThat(ListAppender.get().getEvents())
          .satisfiesExactly(event -> {
            assertThat(event.getContextData())
                .containsEntry("baggage.collision", "application")
                .containsEntry("baggage.other", "other")
                .containsEntry("trace_id", span.getSpanContext().getTraceId())
                .containsEntry("span_id", span.getSpanContext().getSpanId())
                .containsEntry("trace_flags", span.getSpanContext().getTraceFlags().asHex());
          });
    } finally {
      ThreadContext.clearAll();
    }
  }

  @Test
  void partialCorrelationKeys() {
    CorrelationKeysTest.assertPartialKeys(testing, true, false);
  }
}
