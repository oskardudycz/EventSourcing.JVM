package io.eventdriven.testing.tracing;

import io.opentelemetry.sdk.trace.SdkTracerProvider;
import java.util.concurrent.TimeUnit;
import org.springframework.test.context.TestContext;
import org.springframework.test.context.TestExecutionListener;

/**
 * Exports the spans a test class ended once it ends, so they reach the {@link TraceFiles} even when the class is the
 * last one in its test JVM, whose logging stops before the exporter's next batch.
 */
public class TraceFileFlushing implements TestExecutionListener {
    @Override
    public void afterTestClass(TestContext testContext) {
        if (testContext.hasApplicationContext())
            testContext
                    .getApplicationContext()
                    .getBeanProvider(SdkTracerProvider.class)
                    .ifAvailable(tracerProvider -> tracerProvider.forceFlush().join(10, TimeUnit.SECONDS));
    }
}
