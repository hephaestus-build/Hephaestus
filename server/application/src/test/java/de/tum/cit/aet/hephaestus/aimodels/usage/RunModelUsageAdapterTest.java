package de.tum.cit.aet.hephaestus.aimodels.usage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.agentruns.run.model.AttemptWork;
import de.tum.cit.aet.hephaestus.agentruns.run.model.ProviderOutage;
import de.tum.cit.aet.hephaestus.agentruns.usage.ModelCallFailure;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.math.BigDecimal;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;

/** A run reads what its model calls did from the ledger: its attempt's last failed call and its turn attempt's cost. */
class RunModelUsageAdapterTest extends BaseUnitTest {

    @Mock
    private LlmUsageRecorder recorder;

    @Mock
    private LlmUsageEventRepository events;

    private RunModelUsageAdapter usage;

    @BeforeEach
    void setUp() {
        usage = new RunModelUsageAdapter(recorder, events);
    }

    @Test
    void shouldReadTheLastFailedCallOfTheRunsAttempt() {
        UUID runId = UUID.randomUUID();
        var failure = new ModelCallFailure("UPSTREAM_STATUS", 503);
        when(recorder.latestFailure(7L, runId, 2)).thenReturn(failure);

        assertThat(usage.latestFailure(7L, runId, 2)).isEqualTo(failure);
    }

    @Test
    void shouldTellAnOutageFromTheLastFailedCall() {
        UUID runId = UUID.randomUUID();
        when(recorder.latestFailure(7L, runId, 2))
                .thenReturn(new ModelCallFailure(ModelCallFailure.UPSTREAM_STATUS, 503));

        assertThat(usage.latestOutage(7L, runId, 2)).isEqualTo(ProviderOutage.UNREACHABLE);
    }

    @Test
    void shouldShowNoOutageWhenNoCallFailed() {
        UUID runId = UUID.randomUUID();
        when(recorder.latestFailure(7L, runId, 2)).thenReturn(null);

        assertThat(usage.latestOutage(7L, runId, 2)).isNull();
    }

    @Test
    void shouldShowNoOutageWhenTheProviderAnsweredTheFailedCall() {
        UUID runId = UUID.randomUUID();
        when(recorder.latestFailure(7L, runId, 2))
                .thenReturn(new ModelCallFailure(ModelCallFailure.UPSTREAM_STATUS, 401));

        assertThat(usage.latestOutage(7L, runId, 2)).isNull();
    }

    /** A mentor attempt has no run: its claim's calls are found by the attempt and the number of the claim. */
    @Test
    void shouldTellAnOutageFromTheLastCallOfAMentorAttemptsClaim() {
        UUID attemptId = UUID.randomUUID();
        lastCall(attemptId, 4, new ModelCallFailure(ModelCallFailure.UPSTREAM_STATUS, 429));
        lastCall(attemptId, 3, new ModelCallFailure(ModelCallFailure.UPSTREAM_STATUS, 401));
        lastCall(attemptId, 2, null);

        assertThat(usage.latestMentorAttemptOutage(7L, attemptId, 4)).isEqualTo(ProviderOutage.RATE_LIMITED);
        assertThat(usage.latestMentorAttemptOutage(7L, attemptId, 3)).isNull();
        assertThat(usage.latestMentorAttemptOutage(7L, attemptId, 2)).isNull();
        assertThat(usage.latestMentorAttemptOutage(7L, attemptId, 1)).isNull();
    }

    /** The pause follows from the provider's failures. The end of our own capacity lease says nothing about it. */
    @Test
    void shouldNameTheProviderForItsPauseAndNotForTheEndOfOurOwnCapacityLease() {
        UUID attemptId = UUID.randomUUID();
        lastCall(attemptId, 1, new ModelCallFailure(ModelCallFailure.UPSTREAM_PAUSED, null));
        lastCall(attemptId, 2, new ModelCallFailure(ModelCallFailure.CAPACITY_LEASE_ENDED, null));

        assertThat(usage.latestMentorAttemptOutage(7L, attemptId, 1)).isEqualTo(ProviderOutage.UNREACHABLE);
        assertThat(usage.latestMentorAttemptOutage(7L, attemptId, 2)).isNull();
    }

    @Test
    void shouldRequireEvidenceOfAnUpstreamFailureWhenThereIsNoStatus() {
        UUID attemptId = UUID.randomUUID();
        lastCall(attemptId, 1, new ModelCallFailure("ReactiveException", null));
        lastCall(attemptId, 2, new ModelCallFailure("InterruptedException", null));
        lastCall(attemptId, 3, new ModelCallFailure("WebClientRequestException", null));
        lastCall(attemptId, 4, new ModelCallFailure(ModelCallFailure.UPSTREAM_STALLED, null));

        assertThat(usage.latestMentorAttemptOutage(7L, attemptId, 1)).isNull();
        assertThat(usage.latestMentorAttemptOutage(7L, attemptId, 2)).isNull();
        assertThat(usage.latestMentorAttemptOutage(7L, attemptId, 3)).isEqualTo(ProviderOutage.UNREACHABLE);
        assertThat(usage.latestMentorAttemptOutage(7L, attemptId, 4)).isEqualTo(ProviderOutage.UNREACHABLE);
    }

    private void lastCall(UUID attemptId, int attempt, @Nullable ModelCallFailure failure) {
        var call = mock(LlmUsageEvent.class);
        when(call.getCallFailure()).thenReturn(failure);
        when(events.findFirstByWorkspaceIdAndSourceTypeAndSourceIdAndSourceAttemptOrderByStartedAtDescIdDesc(
                        7L, UsageSourceType.MENTOR_ATTEMPT, attemptId, attempt))
                .thenReturn(Optional.of(call));
    }

    @Test
    void shouldReadTheWorkOfTheReviewAttemptThatItIsAskedFor() {
        UUID jobId = UUID.randomUUID();
        var calls = mock(LlmUsageEventRepository.ReviewCalls.class);
        when(calls.getCalls()).thenReturn(4L);
        when(calls.getInputTokens()).thenReturn(900L);
        when(calls.getOutputTokens()).thenReturn(70L);
        when(events.countReviewCalls(7L, jobId, 2)).thenReturn(calls);

        assertThat(usage.reviewAttemptWork(7L, jobId, 2)).isEqualTo(new AttemptWork(4, 900, 70));
    }

    @Test
    void shouldCountTheCallsOfTheMentorAttemptsLeaseEpoch() {
        UUID attemptId = UUID.randomUUID();
        when(events.countAttemptCalls(7L, "MENTOR_ATTEMPT", attemptId, 3)).thenReturn(2L);

        assertThat(usage.mentorAttemptCalls(7L, attemptId, 3)).isEqualTo(2);
    }

    @Test
    void shouldReadATurnAttemptsCostFromItsConversationTurnRows() {
        UUID turnId = UUID.randomUUID();
        when(events.sumAttemptCost(7L, "CONVERSATION_TURN", turnId, 3)).thenReturn(new BigDecimal("0.004200"));

        assertThat(usage.turnAttemptCost(7L, turnId, 3)).isEqualByComparingTo("0.0042");
    }

    @Test
    void shouldReadNoCostWhenTheLedgerHasNone() {
        UUID turnId = UUID.randomUUID();
        when(events.sumAttemptCost(7L, "CONVERSATION_TURN", turnId, 1)).thenReturn(null);

        assertThat(usage.turnAttemptCost(7L, turnId, 1)).isNull();
    }
}
