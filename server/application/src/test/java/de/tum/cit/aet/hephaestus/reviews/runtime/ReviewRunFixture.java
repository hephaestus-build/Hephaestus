package de.tum.cit.aet.hephaestus.reviews.runtime;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonActFixture;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewDetailQueryService;
import de.tum.cit.aet.hephaestus.reviews.reviewoutput.ReviewResultDetails;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Public change and invented workspace of ReviewRuntimeIntegrationTest only. */
final class ReviewRunFixture {
    private ReviewRunFixture() {}

    static UUID export(
            JsonMapper json,
            ReviewDetailQueryService details,
            ReviewResultDetails resultDetails,
            RunHistory history,
            long workspace,
            long author,
            UUID review,
            UUID run,
            JsonNode graph)
            throws IOException {
        var reader = RunHistory.Reader.of(workspace, PersonActFixture.self(author), null, () -> true);
        var detail = details.detailForRequester(workspace, review, author);
        var runs = history.list(workspace, author, review, 0, 10);
        assertThat(runs.content()).containsExactlyElementsOf(detail.runs()).hasSize(1);
        assertThat(detail.outcomes()).extracting(RunOutcomeDTO::state).containsExactlyInAnyOrder("result", "unchecked");
        var events = new ArrayList<RunEventDTO>();
        var steps = new LinkedHashMap<String, RunDetailDTO>();
        var evidence = new LinkedHashMap<UUID, RunDetailDTO>();
        String cursor = null;
        do {
            var page = history.events(reader, run, cursor, 2);
            for (var event : page.content()) {
                assertThat(event.position()).isEqualTo(events.size() + 1L);
                events.add(event);
                var id = event.detailId();
                if (id != null) {
                    var step = history.step(reader, run, id);
                    assertThat(step.state()).isEqualTo("available");
                    steps.put(id, step);
                }
            }
            cursor = page.nextCursor();
        } while (cursor != null);
        assertThat(events.getLast().kind()).isEqualTo("end");
        assertThat(steps.values())
                .extracting(RunDetailDTO::value)
                .contains(
                        "Read the change to scripts/check-story-plays.ts and its test.",
                        "The second check stopped before it could read the change.");
        for (var outcome : detail.outcomes()) {
            var found = history.evidence(reader, run, outcome.target());
            assertThat(found.state()).isEqualTo("available");
            if (outcome.resultId() != null) {
                assertThat(outcome.verdict()).isEqualTo("MET");
                assertThat(found.value()).contains("scripts/check-story-plays.ts");
            }
            evidence.put(outcome.target(), found);
        }
        var accepted = detail.outcomes().stream()
                .map(RunOutcomeDTO::resultId)
                .filter(Objects::nonNull)
                .findFirst()
                .orElseThrow();
        var result = resultDetails.result(workspace, accepted, reader.account());
        assertThat(result.evidenceHidden()).isFalse();
        assertThat(result.evidence()).isNotNull();
        assertThat(result.summary()).isEqualTo("The change includes a test for a late read.");
        var file = Path.of("build", "contracts", "review-run-6891.json");
        Files.createDirectories(Objects.requireNonNull(file.getParent()));
        Files.writeString(
                file,
                json.writerWithDefaultPrettyPrinter()
                        .writeValueAsString(Map.of(
                                "result",
                                result,
                                "graph",
                                graph,
                                "review",
                                detail,
                                "runs",
                                runs,
                                "events",
                                events,
                                "steps",
                                steps,
                                "evidence",
                                evidence)));
        return accepted;
    }
}
