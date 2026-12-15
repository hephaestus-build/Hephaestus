package de.tum.cit.aet.hephaestus.agent.composer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.agent.adapter.EvidenceReceipts;
import de.tum.cit.aet.hephaestus.agent.context.AttemptCopyReceipts;
import de.tum.cit.aet.hephaestus.agent.context.providers.ReviewHistoryContentSource;
import de.tum.cit.aet.hephaestus.agent.handler.AdmissionConflictException;
import de.tum.cit.aet.hephaestus.agent.handler.AdmittedResultProjectionService;
import de.tum.cit.aet.hephaestus.agent.handler.FeedbackCompositionService;
import de.tum.cit.aet.hephaestus.agent.handler.ResultAdmissionService;
import de.tum.cit.aet.hephaestus.agent.job.ReviewJob;
import de.tum.cit.aet.hephaestus.agent.job.ReviewJobAssignments;
import de.tum.cit.aet.hephaestus.agent.job.ReviewJobRepository;
import de.tum.cit.aet.hephaestus.agent.job.RuntimeJobTestData;
import de.tum.cit.aet.hephaestus.agent.job.WorkPlaceHandoffRepository;
import de.tum.cit.aet.hephaestus.agent.job.WorkPlaceHandoffRow;
import de.tum.cit.aet.hephaestus.mentor.spi.SealedReviewRef;
import de.tum.cit.aet.hephaestus.mentor.spi.WorkPlaceCompositions;
import de.tum.cit.aet.hephaestus.practices.feedback.text.FeedbackTextRefusedException;
import de.tum.cit.aet.hephaestus.practices.spi.AdmittedResultQuery;
import de.tum.cit.aet.hephaestus.practices.spi.AdmittedResultSnapshot;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackDestination;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackHistoryQuery;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.practices.spi.ResultCandidate;
import de.tum.cit.aet.hephaestus.practices.spi.ResultOutcome;
import java.io.IOException;
import java.time.Clock;
import java.util.HashMap;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/** Which handoff the mentor's work place reads (follow-up 16). */
@Tag("unit")
class WorkPlaceCompositionsAdapterTest {
    private static final long WORKSPACE = 3L;
    private static final UUID REVIEW = UUID.fromString("8a3f0f4c-7d0e-4c55-9d43-1b2d9f2f4a10");
    private static final UUID JOB = UUID.fromString("0f8b5d0e-4b9e-4a43-8f60-6c1f2b0e9a21");
    private static final SealedReviewRef SEALED = new SealedReviewRef(WORKSPACE, REVIEW, JOB, "admission");

    private final WorkPlaceHandoffRepository handoffs = mock(WorkPlaceHandoffRepository.class);
    private final ReviewJobRepository jobs = mock(ReviewJobRepository.class);
    private final AttemptCopyReceipts receipts = mock(AttemptCopyReceipts.class);
    private final ReviewHistoryContentSource history = mock(ReviewHistoryContentSource.class);
    private final AdmittedResultQuery admitted = mock(AdmittedResultQuery.class);
    private final AdmittedResultProjectionService projection = mock(AdmittedResultProjectionService.class);
    private final TransactionTemplate transactions = new TransactionTemplate() {
        @Override
        public <T extends @Nullable Object> T execute(TransactionCallback<T> action) {
            return action.doInTransaction(new SimpleTransactionStatus());
        }
    };
    private final WorkPlaceCompositionsAdapter adapter = new WorkPlaceCompositionsAdapter(
            handoffs,
            jobs,
            mock(ReviewJobAssignments.class),
            history,
            receipts,
            admitted,
            projection,
            mock(FeedbackCompositionService.class),
            mock(FeedbackHistoryQuery.class),
            transactions,
            new JsonMapper(),
            Clock.systemUTC());

    /**
     * A live handoff of the same review that another job wrote is not the sealed job's: the mentor reads no history for
     * it and gets no session, though the sealed job itself still holds the event's admission.
     */
    @Test
    void shouldReadNoWorkPlaceFromAnotherJobsHandoff() {
        var handoff = mock(WorkPlaceHandoffRow.class);
        when(handoff.getJobId()).thenReturn(UUID.randomUUID());
        when(handoffs.findByWorkspaceIdAndReviewIdAndProducerAndExpiresAtAfter(
                        eq(WORKSPACE), eq(REVIEW), eq(WorkPlaceHandoffRow.Producer.COMPOSER), any()))
                .thenReturn(Optional.of(handoff));
        var job = new ReviewJob();
        job.setId(JOB);
        job.setReviewId(REVIEW);
        RuntimeJobTestData.initialize(job, WORKSPACE);
        job.setAdmissionAttempt(0);
        job.setAdmissionDigest("admission");
        when(jobs.findByIdAndWorkspaceId(eq(JOB), anyLong())).thenReturn(Optional.of(job));

        assertThat(adapter.prompt(SEALED)).isEmpty();
        verifyNoInteractions(receipts, history);
    }

    /**
     * With no public Not met result, the work place has nothing to say, unless a Not met result stays private only
     * because it names no linked author. Then the silence is withheld feedback, never a pass.
     */
    @Test
    void shouldTellAMissingLinkedAuthorFromNothingToSay() {
        var job = new ReviewJob();
        job.setId(JOB);
        job.setReviewId(REVIEW);
        RuntimeJobTestData.initialize(job, WORKSPACE);
        job.setAdmissionAttempt(0);
        job.setAdmissionDigest("admission");
        when(jobs.findByIdAndWorkspaceId(eq(JOB), anyLong())).thenReturn(Optional.of(job));
        var notMet = result(ResultOutcome.NOT_MET);
        var met = result(ResultOutcome.MET);
        when(admitted.forAttempt(anyLong(), any(), any(), anyInt())).thenReturn(List.of(notMet, met));
        when(projection.results(any(), any())).thenReturn(List.of());

        when(projection.unlinkedAuthorResultIds(any(), any())).thenReturn(Set.of(met.id()));
        assertThat(adapter.silence(SEALED)).contains(WorkPlaceCompositions.Silence.NOTHING_TO_SAY);

        when(projection.unlinkedAuthorResultIds(any(), any())).thenReturn(Set.of(notMet.id()));
        assertThat(adapter.silence(SEALED)).contains(WorkPlaceCompositions.Silence.NO_LINKED_AUTHOR);
    }

    /**
     * A later attempt that sealed what an earlier one staged captured nothing itself: the work place reads and vouches
     * under the capture's receipt, wherever the handoff lists it. Here a staged copy of another attempt comes first.
     */
    @Test
    void shouldIndexTheReadOnTheCapturesReceiptWhereverTheHandoffListsIt() throws IOException {
        var capture = new WorkPlaceScope.Copy(UUID.fromString("5d4c3b2a-1f0e-4d9c-8b7a-6f5e4d3c2b1a"), 1);
        var staged = new WorkPlaceScope.Copy(UUID.fromString("1a2b3c4d-5e6f-4a7b-8c9d-0e1f2a3b4c5d"), 0);
        var replay = ComposerReplay.basis(new JsonMapper().readTree("{\"scenario\": \"pull-request\"}"));
        var base = WorkPlaceShadowComparisonTest.sealed(
                replay.inputs(), replay.admission(), List.of("FILE_NOTE", "LINE_NOTE"));
        var everyPractice = new HashMap<String, List<WorkPlaceScope.Copy>>();
        base.results()
                .forEach(result -> everyPractice.put(result.path("practiceSlug").asString(), List.of(staged)));
        var scoped = WorkPlaceScope.of(new WorkPlaceScope.Sealed(
                        base.basis(),
                        base.results(),
                        base.capturedSources(),
                        base.assignedPractices(),
                        base.onWorkCopyForms(),
                        capture,
                        everyPractice,
                        base.stagedExpiresAt(),
                        base.sealedAt(),
                        base.occasionExpiresAt()))
                .orElseThrow();
        assertThat(scoped.payload().path("copies").get(0).path("copyId").asString())
                .as("the staged copy comes first")
                .isEqualTo(staged.copyId().toString());
        var handoff = mock(WorkPlaceHandoffRow.class);
        when(handoff.getJobId()).thenReturn(JOB);
        when(handoff.getPayload()).thenReturn(scoped.payload());
        when(handoff.getPayloadDigest()).thenReturn(scoped.digest());
        when(handoffs.findByWorkspaceIdAndReviewIdAndProducerAndExpiresAtAfter(
                        eq(WORKSPACE), eq(REVIEW), eq(WorkPlaceHandoffRow.Producer.COMPOSER), any()))
                .thenReturn(Optional.of(handoff));
        var job = new ReviewJob();
        job.setId(JOB);
        job.setReviewId(REVIEW);
        RuntimeJobTestData.initialize(job, WORKSPACE);
        job.setAdmissionAttempt(2);
        job.setAdmissionDigest("admission");
        when(jobs.findByIdAndWorkspaceId(eq(JOB), anyLong())).thenReturn(Optional.of(job));
        when(receipts.indexLateRead(any(), any(), any()))
                .thenThrow(new EvidenceReceipts.CopyUnavailableException("stopped after the identity"));

        assertThat(adapter.prompt(SEALED)).isEmpty();
        verify(receipts)
                .indexLateRead(
                        argThat((ResultAdmissionService.AdmissionIdentity identity) ->
                                identity.attempt() == capture.attempt()),
                        any(),
                        any());

        when(jobs.admittedAttempt(JOB, WORKSPACE, REVIEW, "admission")).thenReturn(Optional.of(2));
        when(receipts.vouchesForOriginalCopy(any(), eq(JOB), eq(WORKSPACE), anyInt()))
                .thenReturn(true);
        assertThat(adapter.vouches(SEALED)).isTrue();
        verify(receipts).vouchesForOriginalCopy(capture.copyId(), JOB, WORKSPACE, capture.attempt());
        verify(receipts).vouchesForOriginalCopy(staged.copyId(), JOB, WORKSPACE, staged.attempt());
    }

    private static AdmittedResultSnapshot result(ResultOutcome outcome) {
        var candidate = mock(ResultCandidate.class);
        when(candidate.outcome()).thenReturn(outcome);
        return new AdmittedResultSnapshot(UUID.randomUUID(), candidate, List.of());
    }

    /** Each step of the draft's preparation that refuses the answer gives its own code. */
    @Test
    void shouldNameThePreparationStepThatRefusedTheAnswer() {
        assertThat(WorkPlaceCompositionsAdapter.preparationRefusal(
                        new FeedbackTextRefusedException(FeedbackDestination.ON_WORK, "rule", "summary")))
                .isEqualTo(WorkPlaceCompositions.CheckRefusal.TEXT_REFUSED);
        assertThat(WorkPlaceCompositionsAdapter.preparationRefusal(new AdmissionConflictException()))
                .isEqualTo(WorkPlaceCompositions.CheckRefusal.ADMISSION_CONFLICT);
        assertThat(WorkPlaceCompositionsAdapter.preparationRefusal(
                        new EvidenceReceipts.CopyUnavailableException("gone")))
                .isEqualTo(WorkPlaceCompositions.CheckRefusal.COPY_UNAVAILABLE);
    }

    /** An unresolved delivery names the refusal even when another piece's history also changed. */
    @Test
    void shouldNameThePublicationStepThatRefusedTheAnswer() {
        assertThat(WorkPlaceCompositionsAdapter.publicationRefusal(List.of(FeedbackStopReason.PUBLIC_HISTORY_CHANGED)))
                .isEqualTo(WorkPlaceCompositions.CheckRefusal.PUBLIC_HISTORY_CHANGED);
        assertThat(WorkPlaceCompositionsAdapter.publicationRefusal(List.of(
                        FeedbackStopReason.PUBLIC_HISTORY_CHANGED, FeedbackStopReason.PUBLIC_DELIVERY_UNRESOLVED)))
                .isEqualTo(WorkPlaceCompositions.CheckRefusal.PUBLIC_DELIVERY_UNRESOLVED);
    }
}
