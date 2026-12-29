package de.tum.cit.aet.hephaestus.reviews.call;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunFence;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunRef;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.agentruns.run.StaleRunException;
import de.tum.cit.aet.hephaestus.agentruns.run.call.AttemptCallFence.Sent;
import de.tum.cit.aet.hephaestus.agentruns.run.call.CallAttempt;
import de.tum.cit.aet.hephaestus.agentruns.run.call.CallSource;
import de.tum.cit.aet.hephaestus.agentruns.run.model.ModelTarget;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelRoutes;
import de.tum.cit.aet.hephaestus.agentruns.usage.UsageFundingSource;
import de.tum.cit.aet.hephaestus.reviews.context.AttemptCopyReceipts;
import de.tum.cit.aet.hephaestus.reviews.handler.RuntimeReviewTestData;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJob;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobLifecycleService;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobRepository;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewMemberAiPolicy;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewPermission;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewPermission.Later;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewPermission.May;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewPermission.Never;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewPermission.Why;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewRunKind;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewSavedObservations;
import de.tum.cit.aet.hephaestus.reviews.job.RuntimeJobTestData;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewJobStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewSnapshotQuery;
import de.tum.cit.aet.hephaestus.reviews.step.ReviewStepCalls;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.ReviewJobFixtures;
import de.tum.cit.aet.hephaestus.workspaces.contract.DataHandlingTier;
import de.tum.cit.aet.hephaestus.workspaces.spi.ServingAnswer.WaitReason;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.transaction.PlatformTransactionManager;

/** The last question before a review's request to its model leaves. */
class ReviewAttemptCallsTest extends BaseUnitTest {
    private static final int ATTEMPT = 2;
    private static final AgentRunFence FENCE = new AgentRunFence(UUID.randomUUID(), 1, 3);

    private final ReviewJobRepository jobs = mock(ReviewJobRepository.class);
    private final AgentRuns runs = mock(AgentRuns.class);
    private final ReviewPermission permission = mock(ReviewPermission.class);
    private final RunModelRoutes routes = mock(RunModelRoutes.class);
    private final AttemptCopyReceipts receipts = mock(AttemptCopyReceipts.class);
    private final ReviewJob job = RuntimeJobTestData.attempt(RuntimeReviewTestData.job(), ATTEMPT);
    private final AgentRunRef run = job.run();
    private final ModelTarget model = new ModelTarget(UsageFundingSource.WORKSPACE, 1L, 2L, run.workspaceId());
    private final CallAttempt attempt =
            new CallAttempt(CallSource.REVIEW, job.getId(), ATTEMPT, run.id(), run.workspaceId());
    private final PlatformTransactionManager manager = mock(PlatformTransactionManager.class);
    private final AtomicInteger sent = new AtomicInteger();
    private final ReviewAttemptCalls calls = new ReviewAttemptCalls(
            jobs,
            runs,
            mock(ReviewSnapshotQuery.class),
            permission,
            routes,
            mock(ReviewJobLifecycleService.class),
            receipts,
            mock(ReviewRunKind.class),
            mock(ReviewSavedObservations.class),
            mock(ReviewStepCalls.class),
            manager);

    @BeforeEach
    void aCallThatMayGo() {
        ReviewJobFixtures.withStatus(job, ReviewJobStatus.RUNNING);
        when(jobs.findCall(job.getId(), run.workspaceId())).thenReturn(Optional.of(RuntimeJobTestData.call(job)));
        when(permission.askHeld(run)).thenReturn(new May(Set.of(DataHandlingTier.IN_HOUSE)));
        when(routes.kindOf(run.workspaceId(), model)).thenReturn(Optional.of(DataHandlingTier.IN_HOUSE));
    }

    @Test
    void shouldRefuseAProgramCallingTheModelReservedForFeedback() {
        job.setConfigSnapshot(ReviewJob.programConfig());
        when(jobs.findCall(job.getId(), run.workspaceId())).thenReturn(Optional.of(RuntimeJobTestData.call(job)));
        assertThat(send()).isEqualTo(Sent.ENDED);
        assertThat(sent).hasValue(0);
    }

    @Test
    void shouldSendACallThatMayGoOnce() {
        assertThat(send()).isEqualTo(Sent.SENT);
        assertThat(sent).hasValue(1);
    }

    @Test
    void shouldSendNothingUnlessTheHeldAnswerAllowsIt() {
        when(permission.askHeld(run))
                .thenReturn(new Later(WaitReason.BUSY), new Later(WaitReason.PAUSED), new Never(Why.AI_CHOICE, null));
        assertThat(send()).isEqualTo(Sent.BUSY);
        assertThat(send()).isEqualTo(Sent.ENDED);
        assertThat(send()).isEqualTo(Sent.ENDED);
        assertThat(sent).hasValue(0);
    }

    @Test
    void shouldSendOnlyToAKindOfModelThatTheAnswerAllows() {
        when(routes.kindOf(run.workspaceId(), model)).thenReturn(Optional.of(DataHandlingTier.CLOUD));
        assertThat(send()).isEqualTo(Sent.ENDED);
        assertThat(sent).hasValue(0);
    }

    @Test
    void shouldSendNothingOnceAWriterOfTheCaptureRefusesAi() {
        when(receipts.writerRefusesAiHeld(any(), anyLong(), anyInt())).thenReturn(true);
        assertThat(send()).isEqualTo(Sent.ENDED);
        assertThat(sent).hasValue(0);
    }

    @Test
    void shouldSendNothingForAnAttemptThatNoLongerHoldsTheRun() {
        doThrow(new StaleRunException(FENCE)).when(runs).requireCurrent(any());
        assertThat(send()).as("the run has a new claim").isEqualTo(Sent.ENDED);

        doNothing().when(runs).requireCurrent(any());
        when(jobs.findCall(job.getId(), run.workspaceId()))
                .thenReturn(Optional.of(RuntimeJobTestData.call(RuntimeJobTestData.attempt(job, ATTEMPT + 1))));
        assertThat(send()).as("the job has a new attempt").isEqualTo(Sent.ENDED);
        assertThat(sent).hasValue(0);
    }

    /** A check that could not be read is no answer, and no failure of the provider. */
    @Test
    void shouldAskAgainWhenACheckFailedBeforeTheRequestLeft() {
        doThrow(new CannotAcquireLockException("timeout")).when(runs).requireCurrent(any());
        assertThat(send()).as("a lock").isEqualTo(Sent.BUSY);
        verifyNoInteractions(permission);
        doNothing().when(runs).requireCurrent(any());

        when(permission.askHeld(run))
                .thenThrow(new ReviewMemberAiPolicy.BoardSwitchUnreadable(new IllegalStateException("unread")));
        assertThat(send()).as("the board switch").isEqualTo(Sent.BUSY);

        when(manager.getTransaction(any())).thenThrow(new CannotCreateTransactionException("no connection"));
        assertThat(send()).as("a connection").isEqualTo(Sent.BUSY);
        assertThat(sent).hasValue(0);
    }

    /** Asked again, the request would leave twice and be paid twice. */
    @Test
    void shouldFailOnATimeoutAfterTheRequestLeft() {
        var timeout = new CannotAcquireLockException("timeout");
        assertThatThrownBy(() -> calls.send(attempt, model, () -> {
                    throw timeout;
                }))
                .isSameAs(timeout);
    }

    private Sent send() {
        return calls.send(attempt, model, sent::incrementAndGet);
    }
}
