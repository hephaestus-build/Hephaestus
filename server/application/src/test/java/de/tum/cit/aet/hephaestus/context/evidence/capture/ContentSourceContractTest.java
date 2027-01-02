package de.tum.cit.aet.hephaestus.context.evidence.capture;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ContentSourceContractTest extends BaseUnitTest {

    private static final Path SOURCES = resolveDir(
            "src/main/java/de/tum/cit/aet/hephaestus", "server/application/src/main/java/de/tum/cit/aet/hephaestus");

    @Test
    @DisplayName("no SCM content provider names a practice slug — connectors carry no practice-dependent logic")
    void noProviderNamesAPractice() throws IOException {
        var slugs = shippedPractices();
        assertThat(slugs).as("the catalog should load").isNotEmpty();

        for (Path provider : scmProviderSources()) {
            String src = Files.readString(provider, StandardCharsets.UTF_8);
            for (String slug : slugs) {
                assertThat(src)
                        .as(
                                "%s names the practice '%s' — a connector must not encode practice-dependent logic "
                                        + "(move it to the practice script or the agent)",
                                provider.getFileName(), slug)
                        .doesNotContain(slug);
            }
        }
    }

    @Test
    @DisplayName("the deleted worktree-derived feature providers must not return")
    void deletedFeatureProvidersStayDeleted() throws IOException {
        List<String> providers =
                providerSources().stream().map(p -> p.getFileName().toString()).toList();
        for (String banned :
                List.of("TestPresenceContentSource", "BranchGraphContentSource", "AcceptanceCriteriaContentSource")) {
            assertThat(providers)
                    .as("%s was deleted as worktree-derived Transform (or never built) — it must not reappear", banned)
                    .doesNotContain(banned + ".java");
        }
    }

    @Test
    @DisplayName("no SCM provider re-introduces a practice-shaped derived aggregate (supersession is the agent's job)")
    void noProviderEmitsADerivedAggregate() throws IOException {
        // A supersession gate (changesRequestedUnaddressed) is a lossy derived aggregate: an EXTRACT+LOAD
        // connector must emit raw rows + submittedAt and let the agent compute supersession itself, never
        // pre-compute the gate. Guards the SCM providers against that aggregate creeping in.
        for (Path provider : scmProviderSources()) {
            String src = Files.readString(provider, StandardCharsets.UTF_8);
            for (String bannedAggregate : List.of("changesRequestedUnaddressed", "countUnaddressedChangesRequested")) {
                assertThat(src)
                        .as(
                                "%s re-introduces the derived '%s' aggregate — emit raw rows, let the agent judge",
                                provider.getFileName(), bannedAggregate)
                        .doesNotContain(bannedAggregate);
            }
        }
    }

    private static List<Path> scmProviderSources() throws IOException {
        List<Path> sources = providerSources().stream()
                .filter(p -> p.startsWith(SOURCES.resolve(Path.of("context", "entities", "items", "scm"))))
                .toList();
        assertThat(sources).as("provider sources should be found").isNotEmpty();
        return sources;
    }

    private static List<Path> providerSources() throws IOException {
        try (Stream<Path> walk = Files.walk(SOURCES)) {
            return walk.filter(p -> p.getFileName().toString().endsWith("ContentSource.java") && Files.isRegularFile(p))
                    .toList();
        }
    }

    /** Each practice of the catalog of Learning has a folder with its page. */
    private static List<String> shippedPractices() throws IOException {
        var resources = resolveDir(
                "src/main/resources/learning/resources", "server/application/src/main/resources/learning/resources");
        try (Stream<Path> folders = Files.list(resources)) {
            return folders.filter(folder -> Files.exists(folder.resolve("practice.md")))
                    .map(folder -> folder.getFileName().toString())
                    .toList();
        }
    }

    private static Path resolveDir(String moduleRelative, String repoRelative) {
        Path candidate = Path.of(moduleRelative);
        return Files.isDirectory(candidate) ? candidate : Path.of(repoRelative);
    }
}
