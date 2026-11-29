package io.eventdriven.testing.tracing;

import io.opentelemetry.exporter.logging.otlp.OtlpJsonLoggingSpanExporter;
import io.opentelemetry.sdk.trace.export.SpanExporter;
import java.nio.file.Path;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.context.annotation.Bean;

/**
 * Logs the spans of every test application as OTLP JSON, one line per export, which {@code log4j2-test.xml} writes to
 * one file per test worker in {@code build/test-traces}, so the traces of a test run can be read after it ends, also
 * from CI.
 */
@AutoConfiguration
public class TraceFiles {
    public static final Path directory = Path.of("build", "test-traces");

    @Bean(destroyMethod = "")
    public SpanExporter traceFileExporter() {
        return OtlpJsonLoggingSpanExporter.create();
    }
}
