package de.tum.cit.aet.hephaestus.aimodels.runtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.agentruns.run.model.ModelRoute;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelAdmission;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmCallPoolRepository;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmModelResolver;
import de.tum.cit.aet.hephaestus.aimodels.usage.LlmBudgetService;
import de.tum.cit.aet.hephaestus.aimodels.usage.LlmUsageEvent;
import de.tum.cit.aet.hephaestus.aimodels.usage.LlmUsageEventRepository;
import de.tum.cit.aet.hephaestus.aimodels.usage.LlmUsageRecorder;
import de.tum.cit.aet.hephaestus.aimodels.usage.UsageCallState;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

@Tag("unit")
class RuntimePaymentsTest {
    @Test
    void shouldLeaveTwoOfEightPlacesForConversationsAndRespectALowerLimitImmediately() {
        var limits = mock(LlmCallPoolRepository.Admission.class);
        var used = mock(LlmUsageEventRepository.Capacity.class);
        when(limits.getLearnedLimit()).thenReturn(12);
        when(limits.getMaxConcurrentCalls()).thenReturn(8);
        when(used.getTurn()).thenReturn(true);
        when(used.getReviews()).thenReturn(5);
        when(used.getBusy()).thenReturn(7);
        assertThat(RuntimePayments.hasRoom(limits, used, true)).isTrue();
        when(used.getReviews()).thenReturn(6);
        assertThat(RuntimePayments.hasRoom(limits, used, true)).isFalse();
        assertThat(RuntimePayments.hasRoom(limits, used, false)).isTrue();
        when(limits.getLearnedLimit()).thenReturn(4);
        assertThat(RuntimePayments.hasRoom(limits, used, false)).isFalse();
        when(used.getBusy()).thenReturn(0);
        when(used.getReviews()).thenReturn(0);
        when(limits.getMaxConcurrentCalls()).thenReturn(1);
        assertThat(RuntimePayments.hasRoom(limits, used, true)).isTrue();
        when(used.getTurn()).thenReturn(false);
        assertThat(RuntimePayments.hasRoom(limits, used, true)).isFalse();
    }

    @Test
    void shouldSendOnlyOnceAndNeverAfterExpiry() {
        var now = Instant.EPOCH;
        assertThat(RuntimePayments.send(now, null, now.plusSeconds(5))).isTrue();
        assertThat(RuntimePayments.send(now, now, now.plusSeconds(5))).isFalse();
        assertThat(RuntimePayments.send(now, null, now)).isFalse();
    }

    @Test
    void shouldKeepTheDecisionAllowanceAndRejectUnknownPricesUnderACap() {
        assertThat(RuntimePayments.fits(BigDecimal.TEN, BigDecimal.TEN, BigDecimal.ONE, false))
                .isFalse();
        assertThat(RuntimePayments.fits(BigDecimal.TEN, BigDecimal.TEN, BigDecimal.ONE, true))
                .isTrue();
        assertThat(RuntimePayments.fits(BigDecimal.TEN, null, BigDecimal.ONE, true))
                .isFalse();
    }

    @Test
    void shouldCountCachedTokensOnceAndRejectImpossibleCounts() {
        var json = JsonMapper.builder().build();
        var usage = json.createObjectNode()
                .put("input", 9)
                .put("output", 3)
                .put("cached", 4)
                .put("elapsedMs", 20);
        var measured = RuntimePayments.measure(usage, 10, 5);
        assertThat(measured.inputTokens()).isEqualTo(5);
        assertThat(measured.cacheReadTokens()).isEqualTo(4);
        usage.put("cached", 10);
        assertThatThrownBy(() -> RuntimePayments.measure(usage, 10, 5)).isInstanceOf(IllegalArgumentException.class);
    }

    private final JsonMapper mapper = JsonMapper.builder().build();
    private final LlmUsageEventRepository ledger = mock(LlmUsageEventRepository.class);
    private final LlmUsageRecorder usage = mock(LlmUsageRecorder.class);
    private final RunModelAdmission models = mock(RunModelAdmission.class);
    private final RuntimePayments payments = new RuntimePayments(
            ledger,
            usage,
            mock(LlmBudgetService.class),
            mock(LlmCallPoolRepository.class),
            models,
            mock(LlmModelResolver.class),
            mapper);
    private final RuntimePayments.Attempt attempt =
            new RuntimePayments.Attempt(4, UUID.randomUUID(), UUID.randomUUID(), "call", 1, "digest");
    private final ModelRoute route = mock(ModelRoute.class);

    private LlmUsageEvent grant() {
        var row = new LlmUsageEvent();
        row.setId(UUID.randomUUID());
        row.setReviewId(attempt.review());
        row.setCallState(UsageCallState.OPEN);
        row.setRuntimeExpiresAt(Instant.EPOCH.plusSeconds(60));
        var state = mapper.createObjectNode()
                .put("maxInput", 50)
                .put("maxOutput", 6)
                .put("inputDigest", "digest")
                .put("version", "1")
                .put("role", "judge");
        state.putObject("binding").put("id", "a");
        row.setRuntimeAttempt(state);
        when(ledger.findByWorkspaceIdAndSourceIdAndRuntimeCallAndSourceAttempt(4, attempt.run(), "call", 1))
                .thenReturn(Optional.of(row));
        return row;
    }

    @Test
    void shouldNotOpenAnotherPaidCallOnReplayOrConflict() {
        var row = grant();
        var duplicate = payments.reserve(attempt, route, "1", "judge", 50, 6, null, true, true);
        assertThat(duplicate.path("lease").asString()).isEqualTo(row.getId().toString());
        assertThatThrownBy(() -> payments.reserve(attempt, route, "1", "judge", 51, 6, null, true, true))
                .hasMessage("conflict");
        verifyNoInteractions(usage, models);
    }

    @Test
    void shouldHoldAnUncertainDispatchAndAcceptOneLaterReceiptWithoutRepurchase() {
        var row = grant();
        row.setDispatchedAt(Instant.EPOCH);
        var lease = row.getId().toString();
        var uncertain = mapper.createObjectNode()
                .put("lease", lease)
                .put("end", "uncertain")
                .put("reason", "UNCERTAIN");
        payments.settle(attempt, uncertain, "first");
        assertThat(payments.dispatch(attempt, route, lease).path("state").asString())
                .isEqualTo("reconcile");
        verifyNoInteractions(usage, models);
        var receipt = mapper.createObjectNode().put("lease", lease).put("end", "usable");
        receipt.putObject("response").put("id", "call").put("digest", "actual");
        receipt.putObject("usage")
                .put("input", 9)
                .put("cached", 2)
                .put("output", 3)
                .put("elapsedMs", 16);
        when(usage.complete(eq(row.getId()), eq(4L), any())).thenReturn(true);
        var first = payments.settle(attempt, receipt, "measured");
        row.setCallState(UsageCallState.ENDED);
        assertThat(payments.settle(attempt, receipt, "measured")).isEqualTo(first);
        assertThatThrownBy(() -> payments.settle(attempt, receipt, "different")).hasMessage("conflict");
        verify(usage).complete(eq(row.getId()), eq(4L), any());
        verifyNoMoreInteractions(usage);
    }

    @Test
    void shouldNotAuthorizeAnExtraAttemptWhenTheFirstReceiptLacksUsage() {
        var row = grant();
        row.setDispatchedAt(Instant.EPOCH);
        var body = mapper.createObjectNode()
                .put("lease", row.getId().toString())
                .put("end", "failed")
                .put("reason", "PROVIDER_FAILED");
        payments.settle(attempt, body, "failed");
        verifyNoInteractions(usage);
        var next = new RuntimePayments.Attempt(4, attempt.review(), attempt.run(), "call", 2, "digest");
        assertThatThrownBy(() -> payments.reserve(next, route, "1", "judge", 50, 6, null, true, true))
                .hasMessage("outOfOrder");
        verifyNoInteractions(models);
    }
}
