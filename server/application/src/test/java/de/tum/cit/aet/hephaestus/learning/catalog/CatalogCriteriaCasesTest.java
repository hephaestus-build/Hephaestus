package de.tum.cit.aet.hephaestus.learning.catalog;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.AboutRole;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckOutcome;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.Severity;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.io.IOException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class CatalogCriteriaCasesTest extends BaseUnitTest {

    @Test
    void shouldKeepEvaluationCasesBoundToShippedPractices() throws IOException {
        var mapper = JsonMapper.builder().build();
        try (var casesStream = getClass().getResourceAsStream("/practices/criteria-cases.json")) {

            assertThat(casesStream).isNotNull();
            var catalogue = ShippedCatalogFixture.tree();
            Set<String> slugs = new HashSet<>();
            for (var group : catalogue.path("groups")) {
                for (var practice : group.path("practices")) {
                    slugs.add(practice.path("slug").asString());
                }
            }
            Set<String> ids = new HashSet<>();
            for (var scenario : mapper.readTree(Objects.requireNonNull(casesStream))) {
                assertThat(ids.add(scenario.path("id").asString()))
                        .as("unique case ID")
                        .isTrue();
                assertThat(scenario.path("reason").asString()).isNotBlank();
                assertThat(scenario.path("workType").asString()).isIn("issue", "pull_request");
                assertThat(scenario.path("files").properties()).isNotEmpty();
                assertThat(scenario.path("expected").properties()).isNotEmpty();
                for (var expected : scenario.path("expected").properties()) {
                    assertThat(slugs).contains(expected.getKey());
                    if (expected.getValue().asString().equals("LINKED_WORK_NOT_ACCESSIBLE")) {
                        var linked = scenario.path("files")
                                .path("context/linked_work_items.json")
                                .asString();
                        assertThat(mapper.readTree(linked).path("otherRepositories"))
                                .isNotEmpty();
                        continue;
                    }
                    assertThat(CheckOutcome.values())
                            .extracting(CheckOutcome::name)
                            .contains(expected.getValue().asString());
                }
                // Severity is asserted only where the case names one, and only an expected NOT_MET carries one.
                for (var severity : scenario.path("expectedSeverity").properties()) {
                    assertThat(scenario.path("expected").path(severity.getKey()).asString())
                            .as("%s expects a severity only for NOT_MET", scenario.path("id"))
                            .isEqualTo(CheckOutcome.NOT_MET.name());
                    assertThat(Severity.values())
                            .extracting(Severity::name)
                            .contains(severity.getValue().asString());
                }
                for (var file : scenario.path("files").properties()) {
                    assertThat(file.getKey()).matches("(?:repo|context)/.+").doesNotContain("..");
                }
                // Base files are the repository at the change's base commit, so they hold repository content only.
                for (var file : scenario.path("baseFiles").properties()) {
                    assertThat(file.getKey()).matches("repo/.+").doesNotContain("..");
                    assertThat(file.getValue().isString())
                            .as("%s base file %s", scenario.path("id"), file.getKey())
                            .isTrue();
                }
            }
        }
    }

    // The cases stage only an issue or a pull request. What a reviewer wrote, a chat thread and a document have their
    // witness in the test of their capture source, and a practice that people review is never captured.
    @Test
    void shouldGiveEachAutomatedIssueAndPullRequestPracticeACase() throws IOException {
        var mapper = JsonMapper.builder().build();
        try (var casesStream = getClass().getResourceAsStream("/practices/criteria-cases.json")) {
            Map<String, String> automated = new HashMap<>();
            for (var group : ShippedCatalogFixture.tree().path("groups")) {
                for (var practice : group.path("practices")) {
                    if (Set.of("issue", "pull_request")
                                    .contains(practice.path("kind").asString())
                            && !practice.path("definition")
                                    .path("about")
                                    .asString("")
                                    .equals(AboutRole.REVIEWER.name())
                            && practice.path("definition")
                                    .path("reviewedBy")
                                    .path("by")
                                    .asString()
                                    .equals("HEPHAESTUS")) {
                        automated.put(
                                practice.path("slug").asString(),
                                practice.path("kind").asString());
                    }
                }
            }
            Set<String> covered = new HashSet<>();
            for (var scenario : mapper.readTree(Objects.requireNonNull(casesStream))) {
                String kind = scenario.required("workType").asString();
                assertThat(kind).isIn("pull_request", "issue");
                for (var slug : scenario.path("expected").propertyNames()) {
                    if (kind.equals(automated.get(slug))) {
                        covered.add(slug);
                    }
                }
            }
            assertThat(automated).isNotEmpty();
            assertThat(covered).containsAll(automated.keySet());
        }
    }
}
