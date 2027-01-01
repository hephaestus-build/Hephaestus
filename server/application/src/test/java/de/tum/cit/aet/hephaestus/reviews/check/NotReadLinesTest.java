package de.tum.cit.aet.hephaestus.reviews.check;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.reviews.model.Evidence;
import de.tum.cit.aet.hephaestus.reviews.model.EvidenceUse;
import de.tum.cit.aet.hephaestus.reviews.model.ReviewCheck;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewPracticeRepository;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class NotReadLinesTest extends BaseUnitTest {
    private static final long WORKSPACE = 1;
    private static final long ITEM = 41;
    private static final UUID REVIEW = UUID.randomUUID();
    private static final JsonMapper JSON = JsonMapper.shared();

    private final ReviewPracticeRepository practices = mock(ReviewPracticeRepository.class);
    private final EvidenceRepository evidence = mock(EvidenceRepository.class);
    private final NotReadLines lines = new NotReadLines(practices, evidence);

    @Test
    void shouldNameWhatTheCaptureLeftOutOfTheWorkAndOfTheSourcesThatAResultOrItsProblemsName() {
        var cites = check(1);
        var consults = check(2, "scm.pull-request.comments");
        var problemCites = check(3, "scm.pull-request.core");
        var restsOnNeither = check(4, "scm.pull-request.core");
        var olderRelease = check(5, "design.work.elements");
        var namesNoSource = check(6);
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
        when(evidence.findByWorkspaceIdAndCheckIdInOrderByCheckIdAscOrdinalAsc(eq(WORKSPACE), any()))
                .thenReturn(List.of(
                        quote(cites, null, "design.work.elements"),
                        quote(problemCites, UUID.randomUUID(), "design.work.elements"),
                        quote(restsOnNeither, null, "scm.pull-request.core")));

        assertThat(lines.of(
                        WORKSPACE, List.of(cites, consults, problemCites, restsOnNeither, olderRelease, namesNoSource)))
                .isEqualTo(Map.of(
                        cites.getId(), "Images were not read.",
                        consults.getId(), "Some messages may not have been read.",
                        problemCites.getId(), "Images were not read.",
                        namesNoSource.getId(), "Some messages were not read."));
    }

    private static ReviewCheck check(long practice, String... sourceKinds) {
        return ReviewCheck.builder()
                .id(UUID.randomUUID())
                .workspaceId(WORKSPACE)
                .reviewId(REVIEW)
                .practiceId(practice)
                .itemId(ITEM)
                .recordedSourceKinds(sourceKinds)
                .build();
    }

    /** A quote whose text ended: it still names its source. */
    private static Evidence quote(ReviewCheck check, @Nullable UUID problem, String source) {
        return Evidence.builder()
                .id(UUID.randomUUID())
                .workspaceId(WORKSPACE)
                .checkId(check.getId())
                .problemId(problem)
                .use(EvidenceUse.CLAIM)
                .source(source)
                .build();
    }

    private static CheckSourceCapture capture(long practice, String decision) {
        return new CheckSourceCapture(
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
