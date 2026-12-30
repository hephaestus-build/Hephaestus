package de.tum.cit.aet.hephaestus.reviews.result;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.problem.ProblemRepository;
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
    void shouldNameWhatTheCaptureLeftOutOfTheWorkAndOfTheSourcesThatAResultOrItsProblemsName() {
        var cites = result(1, """
                {"citations": [{"sourceKind": "design.work.elements"}]}""");
        var consults = result(2, """
                {"citations": [], "search": {"consulted": ["scm.pull-request.comments"]}}""");
        var problemCites = result(3, """
                {"citations": [{"sourceKind": "scm.pull-request.core"}]}""");
        var restsOnNeither = result(4, """
                {"citations": [{"sourceKind": "scm.pull-request.core"}]}""");
        var olderRelease = result(5, """
                {"citations": [{"sourceKind": "design.work.elements"}]}""");
        var namesNoSource = result(6, """
                {"citations": []}""");
        String leftOut = """
                {"leftOut": {"design.work.elements": ["IMAGE"], "scm.pull-request.comments": ["DISCUSSION_NOT_READ_WHOLE"]}}""";
        when(practices.sourceCaptures(eq(WORKSPACE), any(), any()))
                .thenReturn(List.of(
                        capture(1, leftOut),
                        capture(2, leftOut),
                        capture(3, leftOut),
                        capture(4, leftOut),
                        capture(5, "{}"),
                        capture(6, """
                                {"ownSources": ["scm.pull-request.comments", "scm.pull-request.core"],
                                 "leftOut": {"scm.pull-request.comments": ["NOTE_NOT_STORED"],
                                             "scm.linked-work-items": ["LINKED_WORK_NOT_PROVEN_COMPLETE"]}}""")));
        when(problems.findCitations(eq(WORKSPACE), any()))
                .thenReturn(List.of(new ProblemRepository.Citations(problemCites.getId(), JSON.readTree("""
                        [{"sourceKind": "design.work.elements"}]"""))));

        assertThat(lines.of(
                        WORKSPACE, List.of(cites, consults, problemCites, restsOnNeither, olderRelease, namesNoSource)))
                .isEqualTo(Map.of(
                        cites.getId(), "Images were not read.",
                        consults.getId(), "Some messages may not have been read.",
                        problemCites.getId(), "Images were not read.",
                        namesNoSource.getId(), "Some messages were not read."));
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
