package io.eventdriven.testing.tracing;

import static io.eventdriven.ecommerce.shop.ShopRequests.loginPage;
import static org.assertj.core.api.Assertions.assertThat;

import io.eventdriven.ecommerce.Application;
import io.eventdriven.testing.api.ApiE2ESpecification;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.micrometer.tracing.test.autoconfigure.AutoConfigureTracing;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;

@SpringBootTest(classes = Application.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureTracing
@ActiveProfiles("in-memory")
@Import(InMemorySpansConfiguration.class)
public class TraceFilesTests extends ApiE2ESpecification {
    @Autowired
    private FinishedSpans spans;

    @Autowired
    private SdkTracerProvider tracerProvider;

    @Test
    public void theSpansOfATestAreWrittenToTheTraceFiles() {
        given().when(loginPage()).then(outcome -> {
            var traceId = spans.getFinishedSpanItems().stream()
                    .filter(span -> span.getName().equals("http get /shop/login"))
                    .findFirst()
                    .orElseThrow()
                    .getTraceId();
            tracerProvider.forceFlush().join(10, TimeUnit.SECONDS);

            assertThat(traceFileLinesWith(traceId))
                    .as("trace file lines with trace %s", traceId)
                    .isNotEmpty();
        });
    }

    private static List<String> traceFileLinesWith(String traceId) {
        try (var files = Files.list(TraceFiles.directory)) {
            return files.flatMap(TraceFilesTests::linesOf)
                    .filter(line -> line.contains(traceId))
                    .toList();
        } catch (IOException e) {
            throw new IllegalStateException("Reading the trace files failed", e);
        }
    }

    private static Stream<String> linesOf(Path file) {
        try {
            return Files.lines(file);
        } catch (IOException e) {
            throw new IllegalStateException("Reading " + file + " failed", e);
        }
    }
}
