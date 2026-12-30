package de.tum.cit.aet.hephaestus.reviews.result;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.reviews.model.Evidence;
import de.tum.cit.aet.hephaestus.reviews.model.EvidenceUse;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class ResultEvidenceQueryServiceTest extends BaseUnitTest {
    private final JsonMapper json = new JsonMapper();
    private final EvidenceRepository evidence = mock(EvidenceRepository.class);
    private final ResultEvidenceQueryService query = new ResultEvidenceQueryService(evidence, json);

    @Test
    void shouldReturnEachResultsOwnAndProblemCitationsWhenResultsHaveProblems() {
        var withProblem = result();
        var withoutProblem = result();
        var ids = List.of(withProblem.getId(), withoutProblem.getId());
        when(evidence.findByWorkspaceIdAndResultIdInOrderByResultIdAscOrdinalAsc(1, ids))
                .thenReturn(List.of(
                        quote(withProblem, 0, null, "a"),
                        quote(withProblem, 1, UUID.randomUUID(), "c"),
                        quote(withoutProblem, 0, null, "b")));

        var citations = query.citations(1, List.of(withProblem, withoutProblem));

        assertThat(citations.get(withProblem.getId()))
                .extracting(citation -> citation.path("path").asString())
                .containsExactly("a", "c");
        assertThat(citations.get(withoutProblem.getId()))
                .extracting(citation -> citation.path("path").asString())
                .containsExactly("b");
        assertThat(query.problemCitations(1, ids)).containsOnlyKeys(withProblem.getId());
    }

    @Test
    void shouldReadNothingWhenNoResultHasAnId() {
        var unsaved = Result.builder().workspaceId(1).build();

        assertThat(query.citations(1, List.of(unsaved))).isEmpty();
        assertThat(query.citations(1, List.of())).isEmpty();
        verifyNoInteractions(evidence);
    }

    private static Result result() {
        return Result.builder().id(UUID.randomUUID()).workspaceId(1).build();
    }

    private static Evidence quote(Result result, int ordinal, @Nullable UUID problem, String path) {
        return Evidence.builder()
                .id(UUID.randomUUID())
                .workspaceId(1)
                .resultId(result.getId())
                .problemId(problem)
                .ordinal(ordinal)
                .use(EvidenceUse.CLAIM)
                .source("scm.pull-request.diff")
                .path(path)
                .quote("changed();")
                .digest("a".repeat(64))
                .build();
    }
}
