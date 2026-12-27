package de.tum.cit.aet.hephaestus.reviews.result;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewPracticeRepository;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class NotReadLinesTest extends BaseUnitTest {
    private static final long WORKSPACE = 1;
    private static final long ITEM = 41;
    private static final UUID REVIEW = UUID.randomUUID();
    private static final JsonMapper JSON = JsonMapper.shared();

    private final ReviewPracticeRepository practices = mock(ReviewPracticeRepository.class);
    private final ProblemRepository problems = mock(ProblemRepository.class);
    private final NotReadLines lines = new NotReadLines(practices, problems);

    @Test
    void shouldNameOnlyWhatTheCaptureLeftOutOfTheSourcesThatAResultOrItsProblemsRestOn() {
        var cites = result(1, """
                {"citations": [{"sourceKind": "team.board.document"}]}""");
        var consults = result(2, """
                {"citations": [], "search": {"consulted": ["scm.pull-request.comments"]}}""");
        var problemCites = result(3, """
                {"citations": [{"sourceKind": "scm.pull-request.core"}]}""");
        var restsOnNeither = result(4, """
                {"citations": [{"sourceKind": "scm.pull-request.core"}]}""");
        var olderRelease = result(5, """
                {"citations": [{"sourceKind": "team.board.document"}]}""");
        String leftOut = """
                {"leftOut": {"team.board.document": ["IMAGE"], "scm.pull-request.comments": ["WORDS_LEFT_OUT"]}}""";
        when(practices.sourceCaptures(eq(WORKSPACE), any(), any()))
                .thenReturn(List.of(
                        capture(1, leftOut),
                        capture(2, leftOut),
                        capture(3, leftOut),
                        capture(4, leftOut),
                        capture(5, "{}")));
        when(problems.findCitations(eq(WORKSPACE), any()))
                .thenReturn(List.of(new ProblemRepository.Citations(problemCites.getId(), JSON.readTree("""
                        [{"sourceKind": "team.board.document"}]"""))));

        assertThat(lines.of(WORKSPACE, List.of(cites, consults, problemCites, restsOnNeither, olderRelease)))
                .isEqualTo(Map.of(
                        cites.getId(), "Images were not read.",
                        consults.getId(), "Some messages were not read.",
                        problemCites.getId(), "Images were not read."));
    }

    private static Result result(long practice, String evidence) {
        return Result.builder()
                .id(UUID.randomUUID())
                .workspaceId(WORKSPACE)
                .reviewId(REVIEW)
                .practiceId(practice)
                .itemId(ITEM)
                .evidence(JSON.readTree(evidence))
                .build();
    }

    private static ResultSourceCapture capture(long practice, String decision) {
        return new ResultSourceCapture(
                REVIEW,
                practice,
                ITEM,
                ReviewKind.ITEM,
                ReviewOrigin.REQUEST,
                null,
                null,
                JSON.readTree(decision),
                null);
    }
}
