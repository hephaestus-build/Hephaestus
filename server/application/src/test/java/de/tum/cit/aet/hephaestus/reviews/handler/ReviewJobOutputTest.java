package de.tum.cit.aet.hephaestus.reviews.handler;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.reviews.context.EvidenceFileReads;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJob;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobAssignments;
import de.tum.cit.aet.hephaestus.reviews.spi.AdmissionReceipt;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultCandidate;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultStore;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentStore;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.evidence.AppliesWhenCheck;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;

class ReviewJobOutputTest extends BaseUnitTest {
    private final JsonMapper mapper = new JsonMapper();
    private final ReviewJob job = RuntimeReviewTestData.job();
    private final ReviewJobAssignments assignments = mock(ReviewJobAssignments.class);
    private final ResultStore store = mock(ResultStore.class);
    private final ReviewJobOutput output =
            new ReviewJobOutput(assignments, mock(EvidenceFileReads.class), mapper, store);
    private final List<ResultCandidate> admitted = new ArrayList<>();
    private final SourceKind source = new SourceKind("docs.document.core");

    @BeforeEach
    void collectResultsOfThisAttempt() {
        when(store.admit(eq(1L), eq(job.getReviewId()), eq(job.getId()), eq(0), anyList(), any()))
                .thenAnswer(call -> {
                    admitted.addAll(call.<List<ResultCandidate>>getArgument(4));
                    return new AdmissionReceipt(List.of(), List.of());
                });
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void recordsProvenAbsenceForEachPersonOrOnceForTheItem(boolean personal) {
        var assignment = RuntimeReviewTestData.assignment(personal ? 5L : null, null);
        var people = personal ? List.of(5L, 7L) : List.<Long>of();
        when(assignments.load(job))
                .thenReturn(List.of(new ReviewAssignmentSnapshot(
                        assignment.id(),
                        assignment.item(),
                        assignment.version(),
                        people,
                        assignment.practiceSlug(),
                        assignment.practice())));
        var snapshot = EvidenceSnapshotFixtures.snapshot(mapper, "docs.document");
        EvidenceSnapshotFixtures.availableSource(snapshot, "docs.document.core", null)
                .withObject("state")
                .put("content", "EMPTY");
        var check = new AppliesWhenCheck(
                true,
                "No diagram",
                List.of(
                        new AppliesWhenCheck.Clause("diagram", source, AppliesWhenCheck.Result.NOT_FOUND),
                        new AppliesWhenCheck.Clause("image", source, AppliesWhenCheck.Result.NOT_FOUND)));
        snapshot.putObject("readiness")
                .putObject("applicability")
                .set(assignment.practiceSlug(), mapper.valueToTree(check));
        job.setCapture(EvidenceSnapshotFixtures.jobCapture(snapshot));

        output.applicability(job);

        if (personal)
            assertThat(admitted)
                    .extracting(candidate -> candidate.about().accountId())
                    .containsExactly(5L, 7L);
        else
            assertThat(admitted)
                    .singleElement()
                    .satisfies(item -> assertThat(item.about().accountId()).isNull());
        assertThat(admitted).allSatisfy(result -> {
            assertThat(result.outcome()).isEqualTo(ResultOutcome.DOES_NOT_APPLY);
            var warrant = Objects.requireNonNull(result.evidence().inapplicability());
            assertThat(warrant.consulted()).containsExactly(source);
            assertThat(warrant.ruledOutBy()).isEqualTo(check.otherwise());
        });
    }

    @Test
    void missingOrInconclusiveApplicabilityMakesNoClaimAboutTheWork() {
        var assignment = RuntimeReviewTestData.assignment(5L, null);
        when(assignments.load(job)).thenReturn(List.of(assignment));

        var capture = mapper.createObjectNode();
        job.setCapture(capture);
        output.applicability(job);
        var check = new AppliesWhenCheck(
                false,
                "No diagram",
                List.of(new AppliesWhenCheck.Clause("diagram", source, AppliesWhenCheck.Result.UNDECIDABLE)));
        capture.putObject("readiness")
                .putObject("applicability")
                .set(assignment.practiceSlug(), mapper.valueToTree(check));
        output.applicability(job);

        assertThat(admitted).isEmpty();
    }

    @Test
    void shortensAWithholdingMessageWithoutSplittingAUnicodeCharacter() {
        String prefix = "x".repeat(ReviewAssignmentStore.MAX_WITHHOLDING_DETAIL - 2);
        assertThat(ReviewJobOutput.detail(prefix + "🔎")).isEqualTo(prefix + "🔎");
        assertThat(ReviewJobOutput.detail(prefix + "🔎 more")).isEqualTo(prefix + "…");
        assertThat(ReviewJobOutput.detail(prefix + "more")).isEqualTo(prefix + "m…");
    }
}
