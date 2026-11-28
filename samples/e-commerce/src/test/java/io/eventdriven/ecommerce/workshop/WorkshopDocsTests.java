package io.eventdriven.ecommerce.workshop;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

public class WorkshopDocsTests {
    private static final Path kit = Path.of("workshop");
    private static final Pattern relativeLink = Pattern.compile("\\]\\((\\.{1,2}/[^)#\\s]*)(#[^)]*)?\\)");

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
        try (var folders = Files.list(kit)) {
            assertThat(folders.filter(Files::isDirectory))
                    .isNotEmpty()
                    .allSatisfy(exercise -> assertThat(
                                    List.of(exercise.resolve("README.md"), exercise.resolve("SOLUTION.md")))
                            .allSatisfy(file -> assertThat(file).exists()));
        }
    }

    @Test
    public void everyRelativeLinkOfTheKitPointsToAFile() throws IOException {
        try (var files = Files.walk(kit)) {
            for (var file :
                    files.filter(path -> path.toString().endsWith(".md")).toList()) {
                var links = relativeLink.matcher(Files.readString(file));
                while (links.find())
                    assertThat(file.getParent().resolve(links.group(1)).normalize())
                            .as("link %s in %s", links.group(1), file)
                            .exists();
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
}
