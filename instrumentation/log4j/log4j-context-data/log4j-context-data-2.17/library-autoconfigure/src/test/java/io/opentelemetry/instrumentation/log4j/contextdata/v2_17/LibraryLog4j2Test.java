/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.instrumentation.log4j.contextdata.v2_17;

import static org.assertj.core.api.Assertions.assertThat;

import io.opentelemetry.api.trace.Span;
import io.opentelemetry.instrumentation.log4j.contextdata.ListAppender;
import io.opentelemetry.instrumentation.log4j.contextdata.Log4j2Test;
import io.opentelemetry.instrumentation.testing.junit.InstrumentationExtension;
import io.opentelemetry.instrumentation.testing.junit.LibraryInstrumentationExtension;
import io.opentelemetry.javaagent.bootstrap.internal.ConfiguredResourceAttributesHolder;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.ThreadContext;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.Logger;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.logging.log4j.spi.ObjectThreadContextMap;
import org.apache.logging.log4j.spi.ReadOnlyThreadContextMap;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

class LibraryLog4j2Test extends Log4j2Test {
  @RegisterExtension
  private static final InstrumentationExtension testing = LibraryInstrumentationExtension.create();

  @Override
  public InstrumentationExtension getInstrumentationExtension() {
    return testing;
  }

  @Test
  void preservesApplicationSpanAndFlags() {
    assertSpanAndFlagsPreserved(testing, "trace_id", "span_id", "trace_flags");
  }

  static void assertSpanAndFlagsPreserved(
      InstrumentationExtension testing, String traceKey, String spanKey, String flagsKey) {
    Logger logger = (Logger) LogManager.getLogger("TestLogger");
    ReadOnlyThreadContextMap threadContextMap = ThreadContext.getThreadContextMap();
    Object spanValue;
    if (threadContextMap instanceof ObjectThreadContextMap) {
      spanValue = 123;
      ((ObjectThreadContextMap) threadContextMap).putValue(spanKey, spanValue);
    } else {
      spanValue = "application span";
      ThreadContext.put(spanKey, (String) spanValue);
    }
    ThreadContext.put(flagsKey, "application flags");
    AtomicReference<Object> eventSpanValue = new AtomicReference<>();
    AbstractAppender appender =
        new AbstractAppender("rawEvent", null, null, true) {
          @Override
          public void append(LogEvent event) {
            eventSpanValue.set(event.getContextData().getValue(spanKey));
          }
        };
    appender.start();
    logger.addAppender(appender);
    try {
      Span span =
          testing.runWithSpan(
              "test",
              () -> {
                logger.info("collision");
                return Span.current();
              });

      assertThat(eventSpanValue.get()).isEqualTo(spanValue);
      assertThat(ListAppender.get().getEvents())
          .satisfiesExactly(event -> {
            Map<?, ?> data = event.getContextData();
            assertThat(data.get(traceKey)).isEqualTo(span.getSpanContext().getTraceId());
            assertThat(data.get(spanKey)).isEqualTo(spanValue.toString());
            assertThat(data.get(flagsKey)).isEqualTo("application flags");
          });
    } finally {
      logger.removeAppender(appender);
      appender.stop();
      ThreadContext.clearAll();
    }
  }

  @Test
  void preservesApplicationValuesOnStaticResourceReturnPaths() {
    Map<String, String> resources = ConfiguredResourceAttributesHolder.getResourceAttributes();
    resources.put("resource.collision", "resource value");
    resources.put("resource.other", "other resource value");
    ThreadContext.put("resource.collision", "application value");
    try {
      LogManager.getLogger("TestLogger").info("no span");
      ThreadContext.put("trace_id", "application trace");
      testing.runWithSpan("test", () -> LogManager.getLogger("TestLogger").info("with trace"));
      ThreadContext.clearAll();
      LogManager.getLogger("TestLogger").info("no collision");

      assertThat(ListAppender.get().getEvents())
          .satisfiesExactly(
              event -> {
                assertThat(event.getContextData())
                    .containsEntry("resource.collision", "application value")
                    .containsEntry("resource.other", "other resource value");
              },
              event -> {
                assertThat(event.getContextData())
                    .containsEntry("trace_id", "application trace")
                    .doesNotContainKey("span_id")
                    .containsEntry("resource.collision", "application value")
                    .containsEntry("resource.other", "other resource value");
              },
              event -> {
                assertThat(event.getContextData())
                    .containsEntry("resource.collision", "resource value")
                    .containsEntry("resource.other", "other resource value");
              });
    } finally {
      ThreadContext.clearAll();
      resources.remove("resource.collision");
      resources.remove("resource.other");
    }
  }
}
