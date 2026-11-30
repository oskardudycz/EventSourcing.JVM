package io.eventdriven.ecommerce.workshop;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

public class WorkshopDocsTests {
    private static final Path kit = Path.of("workshop");
    private static final Path incidents = kit.resolve("e10_incidents");
    private static final Pattern relativeLink = Pattern.compile("\\]\\((\\.{1,2}/[^)#\\s]*)(#[^)]*)?\\)");
    private static final Pattern lineAnchor = Pattern.compile("#L(\\d+)(-L(\\d+))?");
    private static final List<String> agentCalls = List.of(
            "search_tempo_traces",
            "get_tempo_trace",
            "query_prometheus",
            "query_loki_logs",
            "alerting_rules_read",
            "execute_sql",
            "getTopicMessagesV2",
            "getConsumerGroupsPage",
            "rabbitmq_broker_");
    private static final Map<String, List<String>> wordsWeUse = Map.ofEntries(
            Map.entry("at-least-once-delivery", List.of("at-least-once")),
            Map.entry("idempotent-handling", List.of("idempotent")),
            Map.entry("predictable-ids", List.of("predictable id")),
            Map.entry("correlation-id-and-causation-id", List.of("correlation id", "causation id")),
            Map.entry("trace-context", List.of("trace context")),
            Map.entry("outbox-pattern", List.of("outbox")),
            Map.entry("store-subscription-and-checkpoint", List.of("store subscription")),
            Map.entry("channel-queue-and-routing-key", List.of("routing key")),
            Map.entry("retry-policy", List.of("retry policy")),
            Map.entry("dead-letter", List.of("dead letter", "dead-letter")),
            Map.entry("our-facts-and-their-rumours", List.of("rumour")),
            Map.entry("summary-event", List.of("summary event")),
            Map.entry("revision-and-global-position", List.of("global position", "global_position")),
            Map.entry("queue-order-and-processing-order", List.of("processing order")),
            Map.entry("causally-related-messages", List.of("causally")),
            Map.entry("grouping-key", List.of("grouping key")));

    @Test
    public void theRootReadmeAndItsWorkshopsListLinkToTheKit() throws IOException {
        var readme = Files.readString(Path.of("../../README.md"));

        assertThat(readme)
                .contains("## [Light and Dark Side of Event-Driven Architecture self-paced kit]"
                        + "(./samples/e-commerce/workshop/)")
                .contains("- [Light and Dark Side of Event-Driven Architecture self-paced kit]"
                        + "(#light-and-dark-side-of-event-driven-architecture-self-paced-kit)");
    }

    @Test
    public void everyExerciseHasItsTaskAndItsSolution() throws IOException {
        var folders = new java.util.ArrayList<>(foldersOf(kit).stream()
                .filter(folder -> !folder.equals(incidents))
                .toList());
        folders.addAll(foldersOf(incidents));

        assertThat(folders)
                .isNotEmpty()
                .allSatisfy(
                        exercise -> assertThat(List.of(exercise.resolve("README.md"), exercise.resolve("SOLUTION.md")))
                                .allSatisfy(file -> assertThat(file).exists()));
    }

    @Test
    public void theIncidentsAreExerciseNineAndItsReadmeListsEachOfThem() throws IOException {
        var readme = Files.readString(incidents.resolve("README.md"));

        assertThat(readme).startsWith("# Exercise 10: Incidents");
        assertThat(foldersOf(incidents))
                .hasSize(6)
                .allSatisfy(incident -> assertThat(readme).contains("(./%s/)".formatted(incident.getFileName())));
    }

    @Test
    public void everyRelativeLinkOfTheKitPointsToAFile() throws IOException {
        try (var files = Files.walk(kit)) {
            for (var file :
                    files.filter(path -> path.toString().endsWith(".md")).toList()) {
                var links = relativeLink.matcher(Files.readString(file));
                while (links.find()) {
                    var target = file.getParent().resolve(links.group(1)).normalize();
                    assertThat(target).as("link %s in %s", links.group(1), file).exists();

                    var anchor = links.group(2);
                    if (anchor == null || Files.isDirectory(target)) continue;
                    var lines = lineAnchor.matcher(anchor);
                    if (lines.matches()) {
                        var lastLine = Integer.parseInt(lines.group(3) != null ? lines.group(3) : lines.group(1));
                        assertThat(Files.readAllLines(target))
                                .as("line %s of %s in %s", lastLine, links.group(1), file)
                                .hasSizeGreaterThanOrEqualTo(lastLine);
                    } else if (target.toString().endsWith(".md")) {
                        assertThat(headingAnchorsOf(target))
                                .as("anchor %s of %s in %s", anchor, links.group(1), file)
                                .contains(anchor.substring(1));
                    }
                }
            }
        }
    }

    @Test
    public void theKitsReadmeListsEveryExercise() throws IOException {
        var readme = Files.readString(kit.resolve("README.md"));

        try (Stream<Path> folders = Files.list(kit)) {
            assertThat(folders.filter(Files::isDirectory).map(folder -> "(./%s/)".formatted(folder.getFileName())))
                    .allSatisfy(link -> assertThat(readme).contains(link));
        }
    }

    @Test
    public void everyExerciseStartsFromTheAttendeesWorkGivesTheProblemAndLeavesTheCodeToItsSolution()
            throws IOException {
        for (var readme : exerciseFiles("README.md"))
            assertThat(Files.readString(readme))
                    .as(readme.toString())
                    .containsSubsequence(
                            "## From your own work",
                            "## Why",
                            "## What you'll learn",
                            "## Start",
                            "## Tasks",
                            "## Ask the agent",
                            "## Wrap up",
                            "(./SOLUTION.md)")
                    .contains("<details>")
                    .doesNotContain("](../../src/", "](../../build.gradle");
    }

    @Test
    public void noExerciseTellsTheCallsTheAgentShouldMakeBeforeTheSolution() throws IOException {
        for (var readme : exerciseFiles("README.md")) {
            var askTheAgent = section(Files.readString(readme), "## Ask the agent");

            assertThat(agentCalls)
                    .as(readme.toString())
                    .allSatisfy(call -> assertThat(askTheAgent).doesNotContain(call));
        }
    }

    @Test
    public void everySolutionListsOneFactPerLineToCheckTheAgentsAnswersAgainst() throws IOException {
        var solutions = new java.util.ArrayList<>(exerciseFiles("SOLUTION.md"));
        solutions.addAll(incidentFiles("SOLUTION.md"));

        for (var solution : solutions) {
            var askingTheAgent = section(Files.readString(solution), "## Asking the agent");
            var checks = Pattern.compile("Check its answers? against")
                    .matcher(askingTheAgent)
                    .results()
                    .count();
            var listedChecks = Pattern.compile("Check its answers? against these facts:\n\n- ")
                    .matcher(askingTheAgent)
                    .results()
                    .count();

            assertThat(checks).as(solution.toString()).isPositive().isEqualTo(listedChecks);
        }
    }

    @Test
    public void theKitsReadmeDefinesTheWordsTheExercisesUse() throws IOException {
        var readme = kit.resolve("README.md");

        assertThat(Files.readString(readme)).contains("## Words we use");
        assertThat(headingAnchorsOf(readme)).containsAll(wordsWeUse.keySet());
    }

    @Test
    public void everyExerciseLinksTheDefinitionOfEachWordItUses() throws IOException {
        var files = new java.util.ArrayList<>(exerciseFiles("README.md"));
        files.addAll(exerciseFiles("SOLUTION.md"));
        files.addAll(incidentFiles("README.md"));
        files.addAll(incidentFiles("SOLUTION.md"));

        for (var file : files) {
            var text = Files.readString(file);
            var lowerCase = text.replaceAll("\\]\\([^)]*\\)", "]").toLowerCase(Locale.ROOT);

            wordsWeUse.forEach((anchor, words) -> {
                if (words.stream().anyMatch(lowerCase::contains))
                    assertThat(text)
                            .as("%s uses '%s' without linking its definition", file, words.getFirst())
                            .contains("(%s#%s)".formatted(kitReadmeFrom(file), anchor));
            });
        }
    }

    @Test
    public void everyIncidentHoldsOnlyItsTicketAndNamesNoExercise() throws IOException {
        for (var readme : incidentFiles("README.md"))
            assertThat(Files.readString(readme))
                    .as(readme.toString())
                    .containsSubsequence("## The ticket", "## Find out", "## Wrap up", "(./SOLUTION.md)")
                    .doesNotContain("](../../e", "Exercise", "exercise", "](../../../src/");
    }

    @Test
    public void noIncidentReadmeNamesAnExerciseScenarioOrItsFault() throws IOException {
        for (var readme : incidentFiles("README.md")) {
            var incident = Scenarios.named(readme.getParent().getFileName().toString());
            var faults = incident.faults().stream()
                    .flatMap(fault -> Stream.of(fault.id(), fault.label()))
                    .toList();

            assertThat(Files.readString(readme))
                    .as(readme.toString())
                    .doesNotContain("concurrency-and-consistency", "delivery-guarantees", "compensation-and-deadlines")
                    .doesNotContain(faults);
        }
    }

    private static String kitReadmeFrom(Path file) {
        return file.getParent().relativize(kit.resolve("README.md")).toString().replace('\\', '/');
    }

    private static List<Path> exerciseFiles(String name) throws IOException {
        return foldersOf(kit).stream()
                .filter(folder -> !folder.equals(incidents))
                .map(folder -> folder.resolve(name))
                .toList();
    }

    private static List<Path> incidentFiles(String name) throws IOException {
        return foldersOf(incidents).stream().map(folder -> folder.resolve(name)).toList();
    }

    private static List<Path> foldersOf(Path parent) throws IOException {
        try (var folders = Files.list(parent)) {
            return folders.filter(Files::isDirectory).sorted().toList();
        }
    }

    private static String section(String markdown, String heading) {
        var start = markdown.indexOf(heading);
        assertThat(start).as(heading).isNotNegative();
        var end = markdown.indexOf("\n## ", start + heading.length());

        return end < 0 ? markdown.substring(start) : markdown.substring(start, end);
    }

    private static List<String> headingAnchorsOf(Path markdown) throws IOException {
        return Files.readAllLines(markdown).stream()
                .filter(line -> line.startsWith("#"))
                .map(line -> line.replaceFirst("^#+\\s*", "")
                        .toLowerCase(Locale.ROOT)
                        .replaceAll("[^a-z0-9 _-]", "")
                        .replace(' ', '-'))
                .toList();
    }
}
