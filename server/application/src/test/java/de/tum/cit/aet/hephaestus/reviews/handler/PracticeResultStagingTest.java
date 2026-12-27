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
import de.tum.cit.aet.hephaestus.practices.version.PracticeQuestion;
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
import de.tum.cit.aet.hephaestus.reviews.review.admission.QuestionAnswer;
import de.tum.cit.aet.hephaestus.reviews.review.admission.QuestionAnswersDTO;
import de.tum.cit.aet.hephaestus.reviews.review.admission.RuntimeNonResultDTO;
import de.tum.cit.aet.hephaestus.reviews.review.admission.SubmittedResultDTO;
import de.tum.cit.aet.hephaestus.reviews.spi.PracticeStagingStore;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultCandidate;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentStore;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStopReason;
import de.tum.cit.aet.hephaestus.reviews.spi.WorkflowInvocation;
import de.tum.cit.aet.hephaestus.reviews.step.ReviewStepQuery;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BiConsumer;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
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

    /** The pinned practice asks two questions, so a stage request can carry answers to them. */
    private static final ReviewAssignmentSnapshot ASKING = RuntimeReviewTestData.asking(
            RuntimeReviewTestData.assignment(5L, null),
            List.of(
                    new PracticeQuestion("names-goal", "Does the description name the goal of the change?"),
                    new PracticeQuestion("names-risk", "Does the description name what the change can break?")));

    @BeforeEach
    void setup() {
        when(assignments.load(job)).thenReturn(List.of(ASKING));
    }

    private AdmissionRequestDTO request(List<SubmittedResultDTO> results, List<RuntimeNonResultDTO> nonResults) {
        return new AdmissionRequestDTO(
                SandboxLayout.PRACTICE_CONTRACT_VERSION, job.getReviewId(), job.getId(), 0, results, nonResults, null);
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
        var run = new WorkflowInvocation(7, List.of(ASKING.practice().practiceId()));
        long version = ASKING.practice().practiceVersionId();
        var alone = RuntimeReviewTestData.review(ReviewKind.ITEM, ASKING);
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

    private static QuestionAnswersDTO answers(String slug) {
        return answers(slug, "names-goal");
    }

    /** Joined here, so that no scanner reads it as a committed key. */
    private static final String KEY = "glpat" + "-" + "a1B2c3D4e5F6g7H8i9J0";

    /** Answers to the questions with these keys: the last one failed its check, as a run that stopped there leaves it. */
    private static QuestionAnswersDTO answers(String slug, String... keys) {
        var answers = new ArrayList<QuestionAnswer>();
        for (int at = 0; at < keys.length; at++) {
            answers.add(
                    at == keys.length - 1
                            ? new QuestionAnswer(
                                    keys[at], null, null, null, List.of(), true, QuestionAnswer.Check.EVIDENCE)
                            : new QuestionAnswer(
                                    keys[at],
                                    QuestionAnswer.Answer.YES,
                                    "The description names it, and " + KEY + ".",
                                    null,
                                    List.of(),
                                    false,
                                    null));
        }
        return new QuestionAnswersDTO(slug, answers);
    }

    @ParameterizedTest
    @EnumSource(
            value = ReviewOrigin.class,
            names = {"TRIAL", "REQUEST"})
    void shouldStageTheAnswersToThePracticesQuestionsOnlyForATrial(ReviewOrigin origin) {
        var request = new AdmissionRequestDTO(
                SandboxLayout.PRACTICE_CONTRACT_VERSION,
                job.getReviewId(),
                job.getId(),
                0,
                List.of(),
                List.of(new RuntimeNonResultDTO(SLUG, ReviewStopReason.EXECUTION_FAILED)),
                List.of(answers(SLUG, "names-goal", "names-risk")));
        verifiedWithoutCandidates(request);
        var assignment = RuntimeReviewTestData.assignment(5L, null);
        var copy = UUID.randomUUID();
        var capture = EvidenceSnapshotFixtures.snapshot(mapper);
        var source = EvidenceSnapshotFixtures.availableSource(capture, "docs.document.core", null);
        EvidenceSnapshotFixtures.file(capture, source, "context/body.txt", "a".repeat(64));
        job.setCapture(capture);
        when(assignments.review(job))
                .thenReturn(new ReviewSnapshot(
                        RuntimeReviewTestData.REVIEW,
                        1,
                        RuntimeReviewTestData.ITEM,
                        origin == ReviewOrigin.TRIAL ? ReviewKind.TRIAL : ReviewKind.ITEM,
                        assignment.version(),
                        origin,
                        1,
                        List.of(assignment.practice())));
        when(reads.originalCompositionInputs(identity)).thenReturn(Optional.of(Map.of()));
        when(receipts.completeReceipt(identity)).thenReturn(Optional.of(copy));
        when(receipts.holdVouchingReceipt(identity, copy)).thenReturn(true);

        stage(request);

        var staged = ArgumentCaptor.forClass(PracticeStagingStore.StagedPractice.class);
        verify(store).stage(eq(1L), eq(job.getId()), staged.capture());
        var evidence = staged.getValue().evidence();
        if (origin == ReviewOrigin.TRIAL) {
            verify(bases, never()).save(any());
            assertThat(evidence.get("questions"))
                    .isEqualTo(mapper.readTree(mapper.writeValueAsString(answers(SLUG, "names-goal", "names-risk"))
                            .replace(KEY, "glpat-***")));
        } else {
            verify(bases).save(any());
            assertThat(evidence.has("questions")).isFalse();
        }
    }

    @Test
    void shouldRefuseAnswersThatNameAnotherPractice() {
        var request = new AdmissionRequestDTO(
                SandboxLayout.PRACTICE_CONTRACT_VERSION,
                job.getReviewId(),
                job.getId(),
                0,
                List.of(),
                List.of(new RuntimeNonResultDTO(SLUG, ReviewStopReason.EXECUTION_FAILED)),
                List.of(answers("another-practice")));

        assertThatThrownBy(() -> stage(request)).isInstanceOf(AdmissionConflictException.class);
    }

    /**
     * The runtime asks the pinned questions in order and stops at the first that is not yes: answers to other keys, in
     * another order, twice to one key, or to a version that asks nothing answer none of them.
     */
    @ParameterizedTest
    @ValueSource(strings = {"names-risk", "names-risk,names-goal", "names-goal,names-goal", "names-goal,names-risk,x"})
    void shouldRefuseAnswersThatAreNoPrefixOfThePinnedQuestions(String keys) {
        var request = new AdmissionRequestDTO(
                SandboxLayout.PRACTICE_CONTRACT_VERSION,
                job.getReviewId(),
                job.getId(),
                0,
                List.of(),
                List.of(new RuntimeNonResultDTO(SLUG, ReviewStopReason.EXECUTION_FAILED)),
                List.of(answers(SLUG, keys.split(",", -1))));

        assertThatThrownBy(() -> stage(request)).isInstanceOf(AdmissionConflictException.class);
        verify(store, never()).stage(anyLong(), any(), any());
    }

    @Test
    void shouldRefuseAnswersToAVersionThatAsksNoQuestions() {
        when(assignments.load(job)).thenReturn(List.of(RuntimeReviewTestData.assignment(5L, null)));
        var request = new AdmissionRequestDTO(
                SandboxLayout.PRACTICE_CONTRACT_VERSION,
                job.getReviewId(),
                job.getId(),
                0,
                List.of(),
                List.of(new RuntimeNonResultDTO(SLUG, ReviewStopReason.EXECUTION_FAILED)),
                List.of(answers(SLUG)));

        assertThatThrownBy(() -> stage(request)).isInstanceOf(AdmissionConflictException.class);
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
