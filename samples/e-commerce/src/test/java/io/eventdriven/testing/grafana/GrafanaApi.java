package io.eventdriven.testing.grafana;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.microsoft.playwright.Page;
import com.microsoft.playwright.options.LoadState;
import io.eventdriven.testing.TestDatabases;
import io.eventdriven.testing.api.ApiE2ESpecification.Expectation;
import io.eventdriven.testing.api.ApiE2ESpecification.ExpectedSpan;
import io.eventdriven.testing.api.SpanTree;
import io.eventdriven.testing.api.SpanTree.RecordedSpan;
import io.opentelemetry.sdk.logs.SdkLoggerProvider;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import io.opentelemetry.sdk.trace.data.SpanData;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import org.awaitility.core.ConditionTimeoutException;
import org.springframework.web.client.RestClient;
import org.springframework.web.util.UriComponentsBuilder;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Reads what a test sent to Grafana: metrics from Prometheus, traces from Tempo and logs from Loki, all through
 * Grafana's data source proxy. Its expectations wait until Grafana has the data, because the export is asynchronous.
 */
public final class GrafanaApi {
    private static final Duration INGESTION = Duration.ofSeconds(60);
    private static final JsonMapper json = JsonMapper.builder().build();
    private static final RestClient http = RestClient.create();

    private final TestDatabases.Grafana grafana;

    public GrafanaApi(TestDatabases.Grafana grafana) {
        this.grafana = grafana;
    }

    public JsonNode get(String path) {
        var body = http.get()
                .uri(URI.create(grafana.url() + path))
                .retrieve()
                .onStatus(status -> true, (request, response) -> {})
                .body(String.class);
        return body == null ? json.missingNode() : json.readTree(body);
    }

    private List<JsonNode> prometheus(String query) {
        var found = new ArrayList<JsonNode>();
        prometheusResponse(query).path("data").path("result").forEach(found::add);
        return found;
    }

    private JsonNode prometheusResponse(String query) {
        return get(proxied("prometheus", "/api/v1/query", "query", query));
    }

    public double sum(String query) {
        return prometheus(query).stream()
                .mapToDouble(result -> result.path("value").path(1).asDouble())
                .sum();
    }

    public List<String> traceIds(String traceQl) {
        var ids = new ArrayList<String>();
        get(proxied("tempo", "/api/search", "q", traceQl))
                .path("traces")
                .forEach(trace -> ids.add(trace.path("traceID").asString()));
        return ids;
    }

    private List<String> logLines(String logQl) {
        var lines = new ArrayList<String>();
        get(proxied("loki", "/loki/api/v1/query_range", "query", logQl))
                .path("data")
                .path("result")
                .forEach(stream -> stream.path("values")
                        .forEach(value -> lines.add(value.path(1).asString())));
        return lines;
    }

    private static String proxied(String datasource, String path, String parameter, String value) {
        return UriComponentsBuilder.fromPath("/api/datasources/proxy/uid/" + datasource + path)
                .queryParam(parameter, value)
                .build()
                .encode()
                .toUriString();
    }

    private List<RecordedSpan> spansOf(String traceId) {
        var spans = new ArrayList<RecordedSpan>();
        get("/api/datasources/proxy/uid/tempo/api/traces/" + traceId)
                .path("batches")
                .forEach(batch -> batch.path("scopeSpans")
                        .forEach(scope -> scope.path("spans").forEach(span -> {
                            var attributes = new TreeMap<String, String>();
                            span.path("attributes")
                                    .forEach(attribute -> attributes.put(
                                            attribute.path("key").asString(),
                                            attribute
                                                    .path("value")
                                                    .iterator()
                                                    .next()
                                                    .asString()));
                            spans.add(new RecordedSpan(
                                    traceId,
                                    span.path("spanId").asString(),
                                    span.path("parentSpanId").asString(),
                                    span.path("name").asString(),
                                    attributes));
                        })));
        return spans;
    }

    /** The traces that the scenario started reached Tempo with these spans, as {@code expectTrace} checks them. */
    public Expectation expectTraceInTempo(ExpectedSpan root) {
        return outcome -> {
            var traceIds = outcome.spans().get().stream()
                    .map(SpanData::getTraceId)
                    .distinct()
                    .toList();
            awaitTrace(root, () -> traceIds);
        };
    }

    /** A trace that the TraceQL query finds reached Tempo with these spans. */
    public Expectation expectTraceInTempo(String traceQl, ExpectedSpan root) {
        return outcome -> awaitTrace(root, () -> traceIds(traceQl));
    }

    /** A TraceQL query for the traces with a span that has all these attributes. */
    public static String traceWith(Map<String, String> spanAttributes) {
        return spanAttributes.entrySet().stream()
                .map(attribute -> "span.%s = \"%s\"".formatted(attribute.getKey(), attribute.getValue()))
                .collect(Collectors.joining(" && ", "{ ", " }"));
    }

    public Expectation expectEventsAppended(String eventType) {
        return expectMetricInPrometheus(
                "sum(eventdriven_event_appending_count_total{eventdriven_event_type=\"%s\"})".formatted(eventType));
    }

    public Expectation expectCommandsHandled(String commandType) {
        return expectMetricInPrometheus("sum(eventdriven_command_handling_count_total{eventdriven_command_type=\"%s\"})"
                .formatted(commandType));
    }

    public Expectation expectLogsOf(String serviceName) {
        return expectLogsInLoki("{service_name=\"%s\"}".formatted(serviceName));
    }

    /** Sends the spans and logs the application still buffers, so Grafana gets them before the checks that follow. */
    public static Expectation flushed(SdkTracerProvider tracerProvider, SdkLoggerProvider loggerProvider) {
        return outcome -> {
            tracerProvider.forceFlush().join(10, TimeUnit.SECONDS);
            loggerProvider.forceFlush().join(10, TimeUnit.SECONDS);
        };
    }

    /** Saves a screenshot of the dashboard once its charts are drawn. */
    public void screenshotOf(Page page, String dashboardUid, Path file) {
        page.setViewportSize(1400, 1700);
        openDashboard(page, dashboardUid);
        page.screenshot(new Page.ScreenshotOptions().setPath(file));
    }

    /** Takes the screenshot of one row of the dashboard, with the row at the top of the view. */
    public void screenshotOfRow(Page page, String dashboardUid, String rowTitle, String aPanel, Path file) {
        page.setViewportSize(1400, 900);
        openDashboard(page, dashboardUid);
        page.getByText(rowTitle, new Page.GetByTextOptions().setExact(true))
                .first()
                .evaluate("row => row.scrollIntoView({block: 'start'})");
        page.getByText(aPanel).first().waitFor();
        page.getByText("Refresh", new Page.GetByTextOptions().setExact(true)).waitFor();
        page.waitForLoadState(LoadState.NETWORKIDLE);
        page.screenshot(new Page.ScreenshotOptions().setPath(file));
    }

    /** Takes the screenshot of the alert rules in the given folder. */
    public void screenshotOfAlertRules(Page page, String folder, String aRule, Path file) {
        page.setViewportSize(1400, 980);
        page.navigate(grafana.url() + "/alerting/list?view=list&search=namespace:" + folder);
        page.getByText(aRule).first().waitFor();
        page.waitForLoadState(LoadState.NETWORKIDLE);
        page.screenshot(new Page.ScreenshotOptions().setPath(file));
    }

    private void openDashboard(Page page, String dashboardUid) {
        page.navigate(grafana.url() + "/d/" + dashboardUid + "?orgId=1&from=now-15m&to=now&kiosk");
        page.waitForLoadState(LoadState.NETWORKIDLE);
        page.locator("canvas").first().waitFor();
    }

    /** The PromQL query answers a value above zero. */
    public Expectation expectMetricInPrometheus(String query) {
        return outcome -> await().atMost(INGESTION)
                .untilAsserted(
                        () -> assertThat(sum(query)).as("Value of %s", query).isPositive());
    }

    /** The LogQL query finds log lines. */
    public Expectation expectLogsInLoki(String logQl) {
        return outcome -> await().atMost(INGESTION)
                .untilAsserted(() ->
                        assertThat(logLines(logQl)).as("Log lines of %s", logQl).isNotEmpty());
    }

    /** Grafana loaded the alert rules with these titles. */
    public Expectation expectAlertRules(String... titles) {
        return outcome -> await().atMost(INGESTION).untilAsserted(() -> {
            var provisioned = new ArrayList<String>();
            get("/api/v1/provisioning/alert-rules")
                    .forEach(rule -> provisioned.add(rule.path("title").asString()));
            assertThat(provisioned).as("Provisioned alert rules").contains(titles);
        });
    }

    /** The alert rule with this title fires, as Grafana evaluates it on the metrics that reached Prometheus. */
    public Expectation expectAlertFiring(String title) {
        return expectAlertFiring(title, Map.of(), INGESTION);
    }

    /** An alert of the rule with this title and these labels fires within the time. */
    public Expectation expectAlertFiring(String title, Map<String, String> labels, Duration within) {
        return outcome -> await().atMost(within)
                .pollInterval(Duration.ofMillis(50))
                .untilAsserted(() -> assertThat(alertStatesOf(title, labels))
                        .as("States of the alerts of %s with %s", title, labels)
                        .anyMatch(GrafanaApi::isFiring));
    }

    /** No alert of the rule with this title and these labels fires any more within the time. */
    public Expectation expectAlertResolved(String title, Map<String, String> labels, Duration within) {
        return outcome -> await().atMost(within)
                .pollInterval(Duration.ofMillis(50))
                .untilAsserted(() -> assertThat(alertStatesOf(title, labels))
                        .as("States of the alerts of %s with %s", title, labels)
                        .noneMatch(GrafanaApi::isFiring));
    }

    /** The shipped rule, evaluated on demand, is above its threshold, as soon as its metrics reach Prometheus. */
    public Expectation expectAlertRuleFiringWhenEvaluated(String title) {
        return expectAlertRuleFiringWhenEvaluated(title, Map.of(), INGESTION);
    }

    /** The shipped rule, evaluated on demand, is above its threshold for an alert with these labels. */
    public Expectation expectAlertRuleFiringWhenEvaluated(String title, Map<String, String> labels, Duration within) {
        return outcome -> await().atMost(within)
                .pollInterval(Duration.ofMillis(50))
                .untilAsserted(() -> assertThat(evaluate(title, labels))
                        .as("The rule %s evaluated for %s", title, labels)
                        .isTrue());
    }

    /** The shipped rule, evaluated on demand, is not above its threshold for any alert with these labels. */
    public Expectation expectAlertRuleNotFiringWhenEvaluated(
            String title, Map<String, String> labels, Duration within) {
        return outcome -> await().atMost(within)
                .pollInterval(Duration.ofMillis(50))
                .untilAsserted(() -> assertThat(evaluate(title, labels))
                        .as("The rule %s evaluated for %s", title, labels)
                        .isFalse());
    }

    private boolean evaluate(String title, Map<String, String> labels) {
        var rule = get("/api/v1/provisioning/alert-rules");
        JsonNode shipped = null;
        for (var candidate : rule) if (candidate.path("title").asString().equals(title)) shipped = candidate;
        assertThat(shipped).as("The provisioned rule %s", title).isNotNull();

        var body = json.createObjectNode();
        body.set("data", shipped.path("data"));
        body.put("condition", shipped.path("condition").asString());
        var answer = http.post()
                .uri(URI.create(grafana.url() + "/api/v1/eval"))
                .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                .body(json.writeValueAsString(body))
                .retrieve()
                .onStatus(status -> true, (request, response) -> {})
                .body(String.class);
        var frames = json.readTree(answer)
                .path("results")
                .path(shipped.path("condition").asString())
                .path("frames");

        for (var frame : frames) {
            var last = frame.path("data").path("values").size() - 1;
            if (last < 0) continue;

            var frameLabels = frame.path("schema").path("fields").path(last).path("labels");
            var matches = labels.entrySet().stream()
                    .allMatch(
                            label -> frameLabels.path(label.getKey()).asString().equals(label.getValue()));
            if (matches && frame.path("data").path("values").path(last).path(0).asDouble() == 1.0) return true;
        }
        return false;
    }

    private List<String> alertStatesOf(String title, Map<String, String> labels) {
        var states = new ArrayList<String>();
        get("/api/prometheus/grafana/api/v1/rules")
                .path("data")
                .path("groups")
                .forEach(group -> group.path("rules").forEach(rule -> {
                    if (!rule.path("name").asString().equals(title)) return;

                    rule.path("alerts").forEach(alert -> {
                        if (labels.entrySet().stream()
                                .allMatch(label -> alert.path("labels")
                                        .path(label.getKey())
                                        .asString()
                                        .equals(label.getValue())))
                            states.add(alert.path("state").asString());
                    });
                }));
        return states;
    }

    private static boolean isFiring(String state) {
        return state.toLowerCase(Locale.ROOT).startsWith("alerting");
    }

    /** Every query of every dashboard is valid PromQL. A server error of Grafana is asked again. */
    public Expectation expectValidDashboardQueries() {
        return outcome -> {
            for (var query : dashboardQueries()) {
                var answer = answerOfPrometheus(query);
                assertThat(answer.json().path("status").asString())
                        .as("Status of the query %s, answered with HTTP %s: %s", query, answer.status(), answer.body())
                        .isEqualTo("success");
            }
        };
    }

    private record HttpAnswer(int status, String body) {
        boolean isServerError() {
            return status >= 500;
        }

        JsonNode json() {
            try {
                return body.isEmpty() ? json.missingNode() : json.readTree(body);
            } catch (JacksonException notJson) {
                return json.missingNode();
            }
        }
    }

    private HttpAnswer answerOfPrometheus(String query) {
        var answer = new AtomicReference<HttpAnswer>();
        try {
            await().atMost(INGESTION).until(() -> {
                answer.set(answerTo(proxied("prometheus", "/api/v1/query", "query", query)));
                return !answer.get().isServerError();
            });
        } catch (ConditionTimeoutException stillFailing) {
            return answer.get();
        }
        return answer.get();
    }

    private HttpAnswer answerTo(String path) {
        return http.get()
                .uri(URI.create(grafana.url() + path))
                .exchange((request, response) -> new HttpAnswer(
                        response.getStatusCode().value(),
                        new String(response.getBody().readAllBytes(), StandardCharsets.UTF_8)));
    }

    /** The dashboard has these panels, and each of them shows data. */
    public Expectation expectDashboardShowing(String dashboardUid, String... panelTitles) {
        return outcome -> {
            for (var title : panelTitles)
                await().atMost(INGESTION)
                        .untilAsserted(() -> assertThat(dataOf(dashboardUid, title))
                                .as("Data of the panel %s on %s", title, dashboardUid)
                                .isNotEmpty());
        };
    }

    /** Each query of the panel shows data, not only one of them. */
    public Expectation expectEachQueryShowing(String dashboardUid, String panelTitle) {
        return outcome -> {
            for (var query : queriesOf(dashboardUid, panelTitle))
                await().atMost(INGESTION)
                        .untilAsserted(() -> assertThat(prometheus(query).stream()
                                        .filter(result -> isPositive(
                                                result.path("value").path(1).asString())))
                                .as("Data of the query %s of the panel %s on %s", query, panelTitle, dashboardUid)
                                .isNotEmpty());
        };
    }

    private List<String> queriesOf(String dashboardUid, String panelTitle) {
        var queries = new ArrayList<String>();
        panels(dashboardUid).stream()
                .filter(panel -> panel.path("title").asString().equals(panelTitle))
                .forEach(panel -> panel.path("targets")
                        .forEach(target -> queries.add(
                                withConcreteRanges(target.path("expr").asString()))));
        assertThat(queries)
                .as("Queries of the panel %s on %s", panelTitle, dashboardUid)
                .isNotEmpty();
        return queries;
    }

    public List<String> dashboardTitles() {
        await().atMost(INGESTION).until(() -> get("/api/search?type=dash-db").size() >= 1);

        var titles = new ArrayList<String>();
        get("/api/search?type=dash-db")
                .forEach(dashboard -> titles.add(dashboard.path("title").asString()));
        return titles;
    }

    private void awaitTrace(ExpectedSpan root, Supplier<List<String>> traceIds) {
        await().atMost(INGESTION).untilAsserted(() -> {
            var spans = traceIds.get().stream()
                    .flatMap(traceId -> spansOf(traceId).stream())
                    .toList();
            var mismatch = SpanTree.mismatchOf(root, spans);

            assertThat(mismatch)
                    .as("%s%nSpans in Tempo:%n%s", mismatch.orElse(""), SpanTree.describe(spans))
                    .isEmpty();
        });
    }

    private List<JsonNode> panels(String dashboardUid) {
        var panels = new ArrayList<JsonNode>();
        get("/api/dashboards/uid/" + dashboardUid)
                .path("dashboard")
                .path("panels")
                .forEach(panels::add);
        return panels;
    }

    private List<String> dashboardQueries() {
        var queries = new ArrayList<String>();
        get("/api/search?type=dash-db")
                .forEach(dashboard -> panels(dashboard.path("uid").asString())
                        .forEach(panel -> panel.path("targets")
                                .forEach(target -> queries.add(
                                        withConcreteRanges(target.path("expr").asString())))));
        return queries;
    }

    private List<JsonNode> dataOf(String dashboardUid, String panelTitle) {
        var data = new ArrayList<JsonNode>();
        panels(dashboardUid).stream()
                .filter(panel -> panel.path("title").asString().equals(panelTitle))
                .forEach(panel -> panel.path("targets")
                        .forEach(target -> prometheus(
                                        withConcreteRanges(target.path("expr").asString()))
                                .stream()
                                .filter(result ->
                                        isPositive(result.path("value").path(1).asString()))
                                .forEach(data::add)));
        return data;
    }

    private static boolean isPositive(String value) {
        var number = Double.parseDouble(value);
        return Double.isFinite(number) && number > 0;
    }

    private static String withConcreteRanges(String expression) {
        return expression
                .replace("$__rate_interval", "5m")
                .replace("$__interval", "5m")
                .replace("$__range", "1h");
    }
}
