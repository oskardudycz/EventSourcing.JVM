package io.eventdriven.testing.tracing;

import static io.eventdriven.ecommerce.shop.ShopRequests.loginPage;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.platform.engine.discovery.DiscoverySelectors.selectClass;
import static org.junit.platform.launcher.core.LauncherDiscoveryRequestBuilder.request;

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
import org.junit.jupiter.api.condition.EnabledIf;
import org.junit.platform.launcher.core.LauncherFactory;
import org.junit.platform.launcher.listeners.SummaryGeneratingListener;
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

    @Test
    public void theSpansOfATestClassAreInTheTraceFilesOnceTheClassEnds() {
        var summary = new SummaryGeneratingListener();
        ATestThatOpensTheLoginPage.launched = true;
        try {
            LauncherFactory.create()
                    .execute(
                            request()
                                    .selectors(selectClass(ATestThatOpensTheLoginPage.class))
                                    .build(),
                            summary);
        } finally {
            ATestThatOpensTheLoginPage.launched = false;
        }

        assertThat(summary.getSummary().getTestsSucceededCount()).isEqualTo(1);
        assertThat(traceFileLinesWith(ATestThatOpensTheLoginPage.traceId))
                .as("trace file lines with trace %s", ATestThatOpensTheLoginPage.traceId)
                .isNotEmpty();
    }

    @SpringBootTest(
            classes = Application.class,
            webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
            properties = "spring.application.name=trace-files-launched-test")
    @AutoConfigureTracing
    @ActiveProfiles("in-memory")
    @Import(InMemorySpansConfiguration.class)
    @EnabledIf("launched")
    public static class ATestThatOpensTheLoginPage extends ApiE2ESpecification {
        static volatile boolean launched;
        static volatile String traceId;

        @Autowired
        private FinishedSpans spans;

        static boolean launched() {
            return launched;
        }

        @Test
        public void opensTheLoginPage() {
            given().when(loginPage())
                    .then(outcome -> traceId = spans.getFinishedSpanItems().stream()
                            .filter(span -> span.getName().equals("http get /shop/login"))
                            .findFirst()
                            .orElseThrow()
                            .getTraceId());
        }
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
