package de.tum.cit.aet.hephaestus.reviews.handler;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.agentruns.runtime.ProvenanceDigest;
import de.tum.cit.aet.hephaestus.agentruns.runtime.SandboxLayout;
import de.tum.cit.aet.hephaestus.reviews.context.AttemptCopyReceipts;
import de.tum.cit.aet.hephaestus.reviews.context.EvidenceFileReads;
import de.tum.cit.aet.hephaestus.reviews.handler.ResultAdmissionService.AdmissionIdentity;
import de.tum.cit.aet.hephaestus.reviews.handler.spi.PreparedResults;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewCompositionBasisRepository;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJob;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobAssignments;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobRepository;
import de.tum.cit.aet.hephaestus.reviews.proxy.dto.AdmissionRequestDTO;
import de.tum.cit.aet.hephaestus.reviews.proxy.dto.StageResponseDTO;
import de.tum.cit.aet.hephaestus.reviews.review.admission.RuntimeNonResultDTO;
import de.tum.cit.aet.hephaestus.reviews.review.admission.SubmittedResultDTO;
import de.tum.cit.aet.hephaestus.reviews.spi.PracticeStagingStore;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultCandidate;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentStore;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStopReason;
import de.tum.cit.aet.hephaestus.reviews.spi.WorkflowInvocation;
import de.tum.cit.aet.hephaestus.reviews.step.ReviewStepQuery;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BiConsumer;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;
import tools.jackson.databind.json.JsonMapper;

class PracticeResultStagingTest extends BaseUnitTest {
    private static final String SLUG = "clear-names";

    private final JsonMapper mapper = new JsonMapper();
    private final ReviewJobOutput output = mock(ReviewJobOutput.class);
    private final PracticeStagingStore store = mock(PracticeStagingStore.class);
    private final ReviewJobAssignments assignments = mock(ReviewJobAssignments.class);
    private final EvidenceFileReads reads = mock(EvidenceFileReads.class);
    private final AttemptCopyReceipts receipts = mock(AttemptCopyReceipts.class);
    private final ReviewCompositionBasisRepository bases = mock(ReviewCompositionBasisRepository.class);
    private final ReviewStepQuery steps = mock(ReviewStepQuery.class);
    private final ReviewJob job = RuntimeReviewTestData.job();
    private final AdmissionIdentity identity = new AdmissionIdentity(job.getId(), 1, 0, job.getRunId());
    private final PracticeResultStaging staging = new PracticeResultStaging(
            output,
            store,
            mock(ReviewAssignmentStore.class),
            assignments,
            reads,
            receipts,
            bases,
            mapper,
            new PracticeCatalogInjector(mapper),
            mock(ReviewJobRepository.class),
            ResultAdmissionServiceTest.legacyProducer(mock(ApplicationEventPublisher.class)),
            steps);

    private static final ReviewAssignmentSnapshot ASSIGNMENT = RuntimeReviewTestData.assignment(5L, null);

    @BeforeEach
    void setup() {
        when(assignments.load(job)).thenReturn(List.of(ASSIGNMENT));
    }

    private AdmissionRequestDTO request(List<SubmittedResultDTO> results, List<RuntimeNonResultDTO> nonResults) {
        return new AdmissionRequestDTO(
                SandboxLayout.PRACTICE_CONTRACT_VERSION, job.getReviewId(), job.getId(), 0, results, nonResults);
    }

    private AdmissionRequestDTO nonResult(String slug) {
        return request(List.of(), List.of(new RuntimeNonResultDTO(slug, ReviewStopReason.BUDGET)));
    }

    private SubmittedResultDTO result() {
        return new SubmittedResultDTO(SLUG, "2", "docs:one", mapper.createObjectNode(), List.of(), null);
    }

    private String digest(AdmissionRequestDTO request) {
        return ProvenanceDigest.sha256Hex(mapper.writeValueAsBytes(request));
    }

    private void priorReceipt(String digest) {
        var assignment = RuntimeReviewTestData.assignment(5L, null);
        when(store.receipt(1, job.getReviewId(), job.getId(), assignment.id()))
                .thenReturn(Optional.of(new PracticeStagingStore.StagedPractice(
                        assignment.id(), 0, digest, null, mapper.createObjectNode(), null, null)));
    }

    private StageResponseDTO stage(AdmissionRequestDTO request) {
        return staging.stage(job, identity, request, () -> {});
    }

    /** Runs the staging callback that the output service hands back once it has verified the submission. */
    @SuppressWarnings("unchecked")
    private void verifiedWithoutCandidates(AdmissionRequestDTO request) {
        when(output.prepareStage(eq(job), eq(request), any())).thenAnswer(call -> {
            var record = (BiConsumer<ReviewJob, List<ResultCandidate>>) call.getArgument(2);
            return (PreparedResults) owned -> record.accept(owned, List.of());
        });
    }

    @Test
    void shouldReturnTheStoredReceiptWithoutStagingAgainWhenTheSameBodyIsReplayed() {
        var request = nonResult(SLUG);
        priorReceipt(digest(request));

        var receipt = stage(request);

        assertThat(receipt).isEqualTo(new StageResponseDTO(SLUG, digest(request)));
        verify(output, never()).prepareStage(any(), any(), any());
        verify(store, never()).stage(anyLong(), any(), any());
    }

    @Test
    void shouldReturnTheStoredReceiptWhenTheSameBodyIsReplayedAfterAdmission() {
        var request = nonResult(SLUG);
        priorReceipt(digest(request));
        job.setAdmissionAttempt(0);
        job.setAdmissionDigest("admitted");

        assertThat(stage(request)).isEqualTo(new StageResponseDTO(SLUG, digest(request)));
    }

    @Test
    void shouldRefuseAReplayWhenItsBodyDiffersFromTheStagedOne() {
        priorReceipt("0".repeat(64));

        assertThatThrownBy(() -> stage(nonResult(SLUG))).isInstanceOf(AdmissionConflictException.class);

        verify(store, never()).stage(anyLong(), any(), any());
    }

    @Test
    void shouldRefuseASubmissionWhenItCarriesNeitherAResultNorANonResult() {
        assertThatThrownBy(() -> stage(request(List.of(), List.of()))).isInstanceOf(AdmissionConflictException.class);
    }

    @Test
    void shouldRefuseASubmissionWhenItCarriesBothAResultAndANonResult() {
        var request = request(List.of(result()), List.of(new RuntimeNonResultDTO(SLUG, ReviewStopReason.BUDGET)));

        assertThatThrownBy(() -> stage(request)).isInstanceOf(AdmissionConflictException.class);

        verify(store, never()).receipt(anyLong(), any(), any(), any());
    }

    @Test
    void shouldRefuseASubmissionWhenItCarriesTwoNonResults() {
        var request = request(
                List.of(),
                List.of(
                        new RuntimeNonResultDTO(SLUG, ReviewStopReason.BUDGET),
                        new RuntimeNonResultDTO(SLUG, ReviewStopReason.DEADLINE)));

        assertThatThrownBy(() -> stage(request)).isInstanceOf(AdmissionConflictException.class);
    }

    @Test
    void shouldRefuseAStageWhenThePracticeIsNotAssignedToTheJob() {
        assertThatThrownBy(() -> stage(nonResult("another-practice"))).isInstanceOf(AdmissionConflictException.class);
    }

    @Test
    void shouldRefuseANewStageWhenTheJobIsAlreadyAdmitted() {
        job.setAdmissionAttempt(0);
        job.setAdmissionDigest("admitted");

        assertThatThrownBy(() -> stage(nonResult(SLUG))).isInstanceOf(AdmissionConflictException.class);

        verify(output, never()).prepareStage(any(), any(), any());
        verify(store, never()).stage(anyLong(), any(), any());
    }

    @Test
    void shouldRefuseToStageWhenTheOriginalCompositionInputsAreMissing() {
        var request = nonResult(SLUG);
        verifiedWithoutCandidates(request);
        var copy = UUID.randomUUID();
        when(reads.originalCompositionInputs(identity)).thenReturn(Optional.empty());
        // The receipt holds, so only the missing inputs can refuse the stage, whichever check runs first.
        lenient().when(receipts.completeReceipt(identity)).thenReturn(Optional.of(copy));
        lenient().when(receipts.holdVouchingReceipt(identity, copy)).thenReturn(true);

        assertThatThrownBy(() -> stage(request)).isInstanceOf(AdmissionConflictException.class);

        verify(store, never()).stage(anyLong(), any(), any());
    }

    @Test
    void shouldRefuseToStageWhenTheAttemptHasNoCompleteReceipt() {
        var request = nonResult(SLUG);
        verifiedWithoutCandidates(request);
        when(reads.originalCompositionInputs(identity)).thenReturn(Optional.of(Map.of()));
        when(receipts.completeReceipt(identity)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> stage(request)).isInstanceOf(AdmissionConflictException.class);

        verify(store, never()).stage(anyLong(), any(), any());
    }

    @Test
    void shouldStageThePracticeForThisAttemptWhenItsReceiptAndInputsHold() {
        var request = nonResult(SLUG);
        verifiedWithoutCandidates(request);
        var assignment = RuntimeReviewTestData.assignment(5L, null);
        var copy = UUID.randomUUID();
        var capture = EvidenceSnapshotFixtures.snapshot(mapper);
        var source = EvidenceSnapshotFixtures.availableSource(capture, "docs.document.core", null);
        EvidenceSnapshotFixtures.file(capture, source, "context/body.txt", "a".repeat(64));
        job.setCapture(capture);
        when(assignments.review(job)).thenReturn(RuntimeReviewTestData.review(ReviewKind.ITEM, assignment));
        when(reads.originalCompositionInputs(identity)).thenReturn(Optional.of(Map.of()));
        when(receipts.completeReceipt(identity)).thenReturn(Optional.of(copy));
        when(receipts.holdVouchingReceipt(identity, copy)).thenReturn(true);

        var receipt = stage(request);

        var staged = ArgumentCaptor.forClass(PracticeStagingStore.StagedPractice.class);
        verify(store).stage(eq(1L), eq(job.getId()), staged.capture());
        assertThat(staged.getValue().assignment()).isEqualTo(assignment.id());
        assertThat(staged.getValue().attempt()).isZero();
        assertThat(staged.getValue().digest()).isEqualTo(digest(request));
        assertThat(receipt).isEqualTo(new StageResponseDTO(SLUG, digest(request)));
    }

    @Test
    void shouldStageAResultOnlyWithTheStepThatItsPackageRanForIt() {
        var run = new WorkflowInvocation(7, List.of(ASSIGNMENT.practice().practiceId()));
        long version = ASSIGNMENT.practice().practiceVersionId();
        var alone = RuntimeReviewTestData.review(ReviewKind.ITEM, ASSIGNMENT);
        var packaged = RuntimeReviewTestData.packaged(alone, run);
        when(steps.checked(job, run, "run/judge", version)).thenReturn(true);
        when(output.prepareStage(eq(job), any(), any())).thenReturn(mock(PreparedResults.class));

        when(assignments.review(job)).thenReturn(packaged);
        assertThat(stage(resultOf("run/judge")).practiceSlug()).isEqualTo(SLUG);
        assertThatThrownBy(() -> stage(resultOf(null))).isInstanceOf(AdmissionConflictException.class);
        assertThatThrownBy(() -> stage(resultOf("run/other"))).isInstanceOf(AdmissionConflictException.class);

        when(assignments.review(job)).thenReturn(alone);
        assertThat(stage(resultOf(null)).practiceSlug()).isEqualTo(SLUG);
        assertThatThrownBy(() -> stage(resultOf("run/judge"))).isInstanceOf(AdmissionConflictException.class);
    }

    private AdmissionRequestDTO resultOf(@Nullable String stepPath) {
        return request(
                List.of(new SubmittedResultDTO(SLUG, "2", "docs:one", mapper.createObjectNode(), List.of(), stepPath)),
                List.of());
    }

    @Test
    void shouldTreatTheAttemptAsStaleWhenItCannotHoldItsVouchingReceipt() {
        var request = nonResult(SLUG);
        verifiedWithoutCandidates(request);
        var copy = UUID.randomUUID();
        when(reads.originalCompositionInputs(identity)).thenReturn(Optional.of(Map.of()));
        when(receipts.completeReceipt(identity)).thenReturn(Optional.of(copy));
        when(receipts.holdVouchingReceipt(identity, copy)).thenReturn(false);

        assertThatThrownBy(() -> stage(request)).isInstanceOf(ResultAdmissionService.StaleAttemptException.class);

        verify(store, never()).stage(anyLong(), any(), any());
    }
}
