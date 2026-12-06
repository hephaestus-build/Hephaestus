package de.tum.cit.aet.hephaestus.agent.composer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.agent.context.AttemptCopyReceipts;
import de.tum.cit.aet.hephaestus.agent.context.providers.ReviewHistoryContentSource;
import de.tum.cit.aet.hephaestus.agent.handler.AdmittedResultProjectionService;
import de.tum.cit.aet.hephaestus.agent.handler.FeedbackCompositionService;
import de.tum.cit.aet.hephaestus.agent.job.ReviewJob;
import de.tum.cit.aet.hephaestus.agent.job.ReviewJobAssignments;
import de.tum.cit.aet.hephaestus.agent.job.ReviewJobRepository;
import de.tum.cit.aet.hephaestus.agent.job.RuntimeJobTestData;
import de.tum.cit.aet.hephaestus.agent.job.WorkPlaceHandoffRepository;
import de.tum.cit.aet.hephaestus.agent.job.WorkPlaceHandoffRow;
import de.tum.cit.aet.hephaestus.mentor.spi.SealedReviewRef;
import de.tum.cit.aet.hephaestus.practices.spi.AdmittedResultQuery;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackHistoryQuery;
import java.time.Clock;
import java.util.Optional;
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
            mock(AdmittedResultQuery.class),
            mock(AdmittedResultProjectionService.class),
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
}
