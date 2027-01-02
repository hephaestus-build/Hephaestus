package de.tum.cit.aet.hephaestus.ai.budgets.runtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.ai.budgets.LlmBudgetService;
import de.tum.cit.aet.hephaestus.ai.budgets.LlmUsageRecorder;
import de.tum.cit.aet.hephaestus.ai.models.EgressPolicy;
import de.tum.cit.aet.hephaestus.ai.models.LlmApiProtocol;
import de.tum.cit.aet.hephaestus.ai.models.LlmAuthMode;
import de.tum.cit.aet.hephaestus.ai.models.LlmCallPoolProperties;
import de.tum.cit.aet.hephaestus.ai.models.LlmCallPoolRepository;
import de.tum.cit.aet.hephaestus.ai.models.LlmConnectionRepository;
import de.tum.cit.aet.hephaestus.ai.models.LlmModelRepository;
import de.tum.cit.aet.hephaestus.ai.models.LlmModelResolver;
import de.tum.cit.aet.hephaestus.ai.models.UsageFundingSource;
import de.tum.cit.aet.hephaestus.ai.models.config.ConfigSnapshot;
import de.tum.cit.aet.hephaestus.ai.models.config.FrozenModel;
import de.tum.cit.aet.hephaestus.ai.models.run.model.FrozenRunModel;
import de.tum.cit.aet.hephaestus.ai.models.run.model.ModelRoute;
import de.tum.cit.aet.hephaestus.ai.models.run.model.RunModelAdmission;
import de.tum.cit.aet.hephaestus.ai.usage.LedgerPlaces;
import de.tum.cit.aet.hephaestus.ai.usage.LlmUsageEvent;
import de.tum.cit.aet.hephaestus.ai.usage.LlmUsageEventRepository;
import de.tum.cit.aet.hephaestus.ai.usage.UsageCallState;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.DataHandlingTier;
import de.tum.cit.aet.hephaestus.platform.runtime.RestoreHold;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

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
        assertThat(CallCapacity.hasRoom(limits, used, true)).isTrue();
        when(used.getReviews()).thenReturn(6);
        assertThat(CallCapacity.hasRoom(limits, used, true)).isFalse();
        assertThat(CallCapacity.hasRoom(limits, used, false)).isTrue();
        when(limits.getLearnedLimit()).thenReturn(4);
        assertThat(CallCapacity.hasRoom(limits, used, false)).isFalse();
        when(used.getBusy()).thenReturn(0);
        when(used.getReviews()).thenReturn(0);
        when(limits.getMaxConcurrentCalls()).thenReturn(1);
        assertThat(CallCapacity.hasRoom(limits, used, true)).isTrue();
        when(used.getTurn()).thenReturn(false);
        assertThat(CallCapacity.hasRoom(limits, used, true)).isFalse();
    }

    @Test
    void shouldSendOnlyOnceAndNeverAfterExpiry() {
        var now = Instant.EPOCH;
        assertThat(RuntimePayments.send(now, null, now.plusSeconds(5))).isTrue();
        assertThat(RuntimePayments.send(now, now, now.plusSeconds(5))).isFalse();
        assertThat(RuntimePayments.send(now, null, now)).isFalse();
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
    private final LlmCallPoolRepository pools = mock(LlmCallPoolRepository.class);
    private final LlmConnectionRepository connections = mock(LlmConnectionRepository.class);
    private final LlmModelRepository catalog = mock(LlmModelRepository.class);
    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private final ModelCallOutcomes outcomes = new ModelCallOutcomes(connections, catalog, meters);
    private final RestoreHold restore = mock(RestoreHold.class);
    private final LlmModelResolver resolver = mock(LlmModelResolver.class);
    private final EgressPolicy egress = mock(EgressPolicy.class);
    private final RuntimePayments payments = new RuntimePayments(
            ledger,
            mock(LedgerPlaces.class),
            mock(TransactionTemplate.class),
            usage,
            mock(LlmBudgetService.class),
            pools,
            new LlmCallPoolProperties(Duration.ofMinutes(5)),
            models,
            resolver,
            egress,
            outcomes,
            restore,
            mapper);
    private final RuntimePayments.Attempt attempt =
            new RuntimePayments.Attempt(4L, UUID.randomUUID(), UUID.randomUUID(), "call", 1, "digest");
    private final ModelRoute route = mock(ModelRoute.class);

    private LlmUsageEvent grant() {
        var row = new LlmUsageEvent();
        row.setId(UUID.randomUUID());
        row.setReviewId(attempt.review());
        row.setCallState(UsageCallState.OPEN);
        row.setRuntimeExpiresAt(Instant.EPOCH.plusSeconds(60));
        var state = mapper.createObjectNode()
                .put("text", 50)
                .put("images", 0)
                .put("maxInput", 50)
                .put("maxOutput", 6)
                .put("inputDigest", "digest")
                .put("version", "1")
                .put("role", "judge");
        state.putObject("binding").put("id", "a");
        row.setRuntimeAttempt(state);
        when(ledger.findByWorkspaceIdAndSourceIdAndRuntimeCallAndSourceAttempt(4L, attempt.run(), "call", 1))
                .thenReturn(Optional.of(row));
        when(ledger.readRuntimeAttempt(4L, attempt.run(), "call", 1)).thenReturn(Optional.of(row));
        return row;
    }

    @Test
    void shouldPauseOnceAndReleaseTheChargeOfARateRefusalWithoutLettingATenantPauseAnother() {
        var row = grant();
        row.setRuntimePoolId(8L);
        row.setDispatchedAt(Instant.EPOCH);
        var pool = mock(LlmCallPoolRepository.Admission.class);
        when(pools.lockAdmission(8L)).thenReturn(Optional.of(pool));
        when(pool.getLearnedLimit()).thenReturn(10);
        when(pool.getMaxConcurrentCalls()).thenReturn(null);
        when(pool.getThrottleMark()).thenReturn(null);
        when(usage.complete(any(), eq(4L), eq(LlmUsageEvent.CallUsage.NONE))).thenReturn(true);
        var refused = mapper.createObjectNode()
                .put("lease", row.getId().toString())
                .put("end", "failed")
                .put("reason", "PROVIDER_FAILED")
                .put("cooldownMs", 900000);
        payments.settle(attempt, refused, "refused");
        payments.settle(attempt, refused, "refused");
        verify(pools).throttled(8L, 7);
        verify(pools).coolDown(8L, 300000L);
        verify(usage).complete(row.getId(), 4L, LlmUsageEvent.CallUsage.NONE);
        assertThat(Objects.requireNonNull(row.getRuntimeAttempt()).path("end").asString())
                .isEqualTo("failed");
        var sibling = grant();
        sibling.setRuntimePoolId(8L);
        sibling.setDispatchedAt(Instant.EPOCH);
        when(pool.getThrottleMark()).thenReturn(1L);
        payments.settle(
                attempt, refused.put("lease", sibling.getId().toString()).put("cooldownMs", 100), "sibling");
        verify(pools).coolDown(8L, 100L);
        assertThat(ended("no_longer_configured", "throttled")).isEqualTo(2);
        var tenant = grant();
        tenant.setRuntimePoolId(8L);
        tenant.setDispatchedAt(Instant.EPOCH);
        tenant.setFundingSource(UsageFundingSource.WORKSPACE);
        payments.settle(attempt, refused.put("lease", tenant.getId().toString()), "tenant");
        verify(pools, times(3)).lockAdmission(8L);
        verifyNoMoreInteractions(pools);
        verify(usage, times(3)).complete(any(), eq(4L), eq(LlmUsageEvent.CallUsage.NONE));
        verifyNoMoreInteractions(usage);
    }

    @Test
    void shouldRefuseDispatchDuringRecoveryEvenWithAnExistingGrant() {
        when(restore.heldForStart()).thenReturn(true);
        var row = grant();
        assertThatThrownBy(() -> payments.dispatch(attempt, route, row.getId().toString(), null))
                .hasMessage("paused");
        assertThat(row.getDispatchedAt()).isNull();
    }

    @Test
    void shouldCallNoModelWhileTheInstanceIsStoppedAndStillTakeTheBillOfAnEarlierCall() {
        when(restore.heldForStart()).thenReturn(true);
        var row = grant();

        assertThatThrownBy(() -> payments.reserve(
                        attempt, route, new RuntimePayments.Question("1", "judge", 50, 0, false, false, null)))
                .hasMessage("paused");
        assertThatThrownBy(() -> payments.dispatch(attempt, route, row.getId().toString(), null))
                .hasMessage("paused");
        assertThat(row.getDispatchedAt()).as("nothing was sent").isNull();

        row.setDispatchedAt(Instant.EPOCH);
        when(usage.complete(any(), eq(4L), any())).thenReturn(true);
        var bill =
                mapper.createObjectNode().put("lease", row.getId().toString()).put("end", "usable");
        bill.putObject("response").put("id", "call").put("digest", "actual");
        bill.putObject("usage")
                .put("input", 9)
                .put("cached", 2)
                .put("output", 3)
                .put("elapsedMs", 16);
        payments.settle(attempt, bill, "ended");
        verify(usage).complete(eq(row.getId()), eq(4L), any());
    }

    @Test
    void shouldHaveEachOutcomeOfAProviderBeforeItsFirstCall() {
        when(connections.findSlugs()).thenReturn(List.of("gpu"));
        outcomes.start();
        outcomes.register();
        for (var provider : List.of("gpu", "workspace_owned"))
            for (var outcome : List.of("finished", "throttled", "failed", "refused"))
                assertThat(ended(provider, outcome)).isZero();
    }

    @ParameterizedTest
    @CsvSource({
        "usable,,true,finished",
        "failed,ANSWER_TOO_LONG,true,finished",
        "failed,PROVIDER_FAILED,true,failed",
        "failed,PROVIDER_FAILED,false,failed",
        "uncertain,UNCERTAIN,false,failed"
    })
    void shouldCountAnEndedCallOnceByItsProvider(
            String end, @Nullable String reason, boolean measured, String outcome) {
        when(catalog.findConnectionSlug(3)).thenReturn(Optional.of("gpu"));
        when(usage.complete(any(), eq(4L), any())).thenReturn(true);
        var row = grant();
        row.setAppliedInstanceModelId(3L);
        row.setDispatchedAt(Instant.EPOCH);
        var body =
                mapper.createObjectNode().put("lease", row.getId().toString()).put("end", end);
        if (reason == null) body.putObject("response").put("id", "call").put("digest", "actual");
        else body.put("reason", reason);
        if (measured)
            body.putObject("usage")
                    .put("input", 9)
                    .put("cached", 2)
                    .put("output", 3)
                    .put("elapsedMs", 16);
        payments.settle(attempt, body, "ended");
        payments.settle(attempt, body, "ended");
        assertThat(ended("gpu", outcome)).isOne();
        assertThat(meters.getMeters()).hasSize(1);
    }

    @Test
    void shouldCountARefusedGrantAndNameNoWorkspace() {
        when(usage.complete(any(), eq(4L), any())).thenReturn(true);
        var row = grant();
        row.setFundingSource(UsageFundingSource.WORKSPACE);
        var body = mapper.createObjectNode()
                .put("lease", row.getId().toString())
                .put("end", "refused")
                .put("reason", "MODEL_UNBOUND");
        payments.settle(attempt, body, "refused");
        assertThat(ended("workspace_owned", "refused")).isOne();
        verifyNoInteractions(catalog);
    }

    private double ended(String provider, String outcome) {
        return meters.get("llm.provider.calls.ended")
                .tags("provider", provider, "outcome", outcome)
                .counter()
                .count();
    }

    @Test
    void shouldAuthorizeTheNextAttemptAfterARateRefusal() {
        var row = grant();
        row.setRuntimePoolId(8L);
        row.setDispatchedAt(Instant.EPOCH);
        when(usage.complete(row.getId(), 4L, LlmUsageEvent.CallUsage.NONE)).thenReturn(true);
        var refused = mapper.createObjectNode()
                .put("lease", row.getId().toString())
                .put("end", "failed")
                .put("reason", "PROVIDER_FAILED")
                .put("cooldownMs", 100);
        payments.settle(attempt, refused, "refused");
        row.setCallState(UsageCallState.ENDED);
        var next = new RuntimePayments.Attempt(4L, attempt.review(), attempt.run(), "call", 2, "digest");
        // The order check passed. This test binds no model.
        assertThatThrownBy(() -> payments.reserve(
                        next, route, new RuntimePayments.Question("1", "judge", 50, 0, true, true, null)))
                .hasMessage("unbound");
    }

    @Test
    void shouldShortenAnAnswerOnlyToTheAdminLimitsOfThePool() {
        var pool = mock(LlmCallPoolRepository.Admission.class);
        when(pool.getTokensPerCall()).thenReturn(null);
        when(pool.getOutputTokensPerMinute()).thenReturn(null);
        when(pool.getTokensPerMinute()).thenReturn(null);
        assertThat(CallCapacity.withinPool(32000, 1000, pool)).isEqualTo(32000);
        when(pool.getTokensPerCall()).thenReturn(20000L);
        assertThat(CallCapacity.withinPool(32000, 1000, pool)).isEqualTo(19000);
        when(pool.getOutputTokensPerMinute()).thenReturn(8000L);
        assertThat(CallCapacity.withinPool(32000, 1000, pool)).isEqualTo(8000);
        when(pool.getTokensPerMinute()).thenReturn(900L);
        assertThat(CallCapacity.withinPool(32000, 1000, pool)).isZero();
    }

    @Test
    void shouldNotOpenAnotherPaidCallOnReplayOrConflict() {
        var row = grant();
        var duplicate =
                payments.reserve(attempt, route, new RuntimePayments.Question("1", "judge", 50, 0, true, true, null));
        assertThat(duplicate.path("lease").asString()).isEqualTo(row.getId().toString());
        assertThatThrownBy(() -> payments.reserve(
                        attempt, route, new RuntimePayments.Question("1", "judge", 51, 0, true, true, null)))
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
        assertThat(payments.dispatch(attempt, route, lease, null).state()).isEqualTo("reconcile");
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
        assertThat(ended("no_longer_configured", "failed")).isOne();
        assertThat(meters.getMeters()).hasSize(1);
    }

    @ParameterizedTest
    @EnumSource(
            value = UsageCallState.class,
            names = {"OPEN", "ENDED"})
    void shouldAuthorizeTheNextAttemptWithoutAChargeWhenNothingWasDispatched(UsageCallState state) {
        var row = grant();
        // An expired reservation that nobody used is released before the runtime reports it.
        row.setCallState(state);
        when(usage.complete(row.getId(), 4L, LlmUsageEvent.CallUsage.NONE)).thenReturn(true);
        var body = mapper.createObjectNode()
                .put("lease", row.getId().toString())
                .put("end", "uncertain")
                .put("reason", "UNCERTAIN");
        payments.settle(attempt, body, "unsent");
        verify(usage, times(state == UsageCallState.OPEN ? 1 : 0))
                .complete(row.getId(), 4L, LlmUsageEvent.CallUsage.NONE);
        row.setCallState(UsageCallState.ENDED);
        var next = new RuntimePayments.Attempt(4L, attempt.review(), attempt.run(), "call", 2, "digest");
        // The order check passed. This test binds no model.
        assertThatThrownBy(() -> payments.reserve(
                        next, route, new RuntimePayments.Question("1", "judge", 50, 0, true, true, null)))
                .hasMessage("unbound");
    }

    @Test
    void shouldAuthorizeTheNextAttemptAfterALostAnswerAndKeepItsChargeOpen() {
        var row = grant();
        row.setDispatchedAt(Instant.EPOCH);
        var body = mapper.createObjectNode()
                .put("lease", row.getId().toString())
                .put("end", "failed")
                .put("reason", "PROVIDER_FAILED");
        payments.settle(attempt, body, "failed");
        verifyNoInteractions(usage);
        assertThat(row.getCallState()).isEqualTo(UsageCallState.OPEN);
        var next = new RuntimePayments.Attempt(4L, attempt.review(), attempt.run(), "call", 2, "digest");
        // The order check passed. This test binds no model.
        assertThatThrownBy(() -> payments.reserve(
                        next, route, new RuntimePayments.Question("1", "judge", 50, 0, true, true, null)))
                .hasMessage("unbound");
        var other = new RuntimePayments.Attempt(4L, attempt.review(), attempt.run(), "call", 2, "other");
        assertThatThrownBy(() -> payments.reserve(
                        other, route, new RuntimePayments.Question("1", "judge", 50, 0, true, true, null)))
                .hasMessage("conflict");
    }

    @Test
    void shouldRefuseTheNextAttemptWhileTheFirstIsNotSettled() {
        grant();
        var next = new RuntimePayments.Attempt(4L, attempt.review(), attempt.run(), "call", 2, "digest");
        assertThatThrownBy(() -> payments.reserve(
                        next, route, new RuntimePayments.Question("1", "judge", 50, 0, true, true, null)))
                .hasMessage("outOfOrder");
        verifyNoInteractions(models);
    }

    private static final String ADDRESS = "https://models.example/v1/";

    /** A grant whose model the resolver finds with this credential. */
    private LlmUsageEvent callable(String address, LlmAuthMode mode, @Nullable String key) {
        var row = grant();
        var model = new FrozenModel(
                LlmApiProtocol.OPENAI_COMPLETIONS,
                address,
                "judge",
                UsageFundingSource.INSTANCE,
                7L,
                9L,
                4L,
                DataHandlingTier.IN_HOUSE,
                null,
                null,
                false);
        var frozen = new ConfigSnapshot(ConfigSnapshot.SCHEMA_VERSION, model, 16000, 1000, null, 600).toJson(mapper);
        ((ObjectNode) Objects.requireNonNull(row.getRuntimeAttempt())).set("frozen", frozen);
        row.setRuntimePoolId(8L);
        when(ledger.databaseClock()).thenReturn(Instant.EPOCH);
        when(models.readmit(route, frozen)).thenReturn(Optional.of(mock(FrozenRunModel.class)));
        when(resolver.resolveCallPool(model.connectionRef())).thenReturn(8L);
        when(resolver.resolveCallCredential(model.connectionRef()))
                .thenReturn(
                        new LlmModelResolver.ProviderCredential(address, "openai-completions", mode, "judge", key, 8L));
        return row;
    }

    @Test
    void shouldGiveTheAddressAndTheKeyOnceAndStoreNeither() {
        var row = callable(ADDRESS, LlmAuthMode.BEARER, "planted-key");
        var lease = row.getId().toString();
        var permitted = payments.permittedAddress(attempt);
        verify(egress).validate(ADDRESS);

        var send = payments.dispatch(attempt, route, lease, permitted);

        assertThat(send)
                .isEqualTo(new ModelPermission(
                        "send",
                        "https://models.example/v1/chat/completions",
                        "judge",
                        new ModelPermission.Key("authorization", "planted-key")));
        assertThat(Objects.requireNonNull(row.getRuntimeAttempt()).toString()).doesNotContain("planted-key");
        assertThat(payments.permittedAddress(attempt)).isNull();
        assertThat(payments.dispatch(attempt, route, lease, null))
                .isEqualTo(new ModelPermission("reconcile", null, null, null));
    }

    @Test
    void shouldNameTheHeaderOfAnApiKeyAndSendNoKeyForAConnectionWithoutOne() {
        var row = callable(ADDRESS, LlmAuthMode.API_KEY, "planted-key");
        assertThat(payments.dispatch(attempt, route, row.getId().toString(), ADDRESS)
                        .key())
                .isEqualTo(new ModelPermission.Key("api-key", "planted-key"));
        row = callable(ADDRESS, LlmAuthMode.BEARER, null);
        assertThat(payments.dispatch(attempt, route, row.getId().toString(), ADDRESS)
                        .key())
                .isNull();
    }

    @Test
    void shouldRefuseACallThatItMayNotMakeNowWithoutTheKey() {
        var row = callable(ADDRESS, LlmAuthMode.BEARER, "planted-key");
        String lease = row.getId().toString();
        assertRefusedWithoutTheKey(row, UUID.randomUUID().toString(), "denied");

        when(ledger.databaseClock()).thenReturn(Instant.EPOCH.plusSeconds(60));
        assertRefusedWithoutTheKey(row, lease, "stale");

        when(ledger.databaseClock()).thenReturn(Instant.EPOCH);
        when(models.readmit(any(), any())).thenReturn(Optional.empty());
        assertRefusedWithoutTheKey(row, lease, "unbound");
    }

    private void assertRefusedWithoutTheKey(LlmUsageEvent row, String lease, String reason) {
        assertThatThrownBy(() -> payments.dispatch(attempt, route, lease, ADDRESS))
                .hasMessage(reason)
                .hasNoCause();
        assertThat(row.getDispatchedAt()).isNull();
        assertThat(Objects.requireNonNull(row.getRuntimeAttempt()).toString()).doesNotContain("planted-key");
    }

    @Test
    void shouldSendNothingToAnAddressThatThePolicyRefuses() {
        var row = callable(ADDRESS, LlmAuthMode.BEARER, "planted-key");
        doThrow(new IllegalArgumentException("private")).when(egress).validate(ADDRESS);
        assertThatThrownBy(() -> payments.permittedAddress(attempt)).hasMessage("unbound");
        assertThat(row.getDispatchedAt()).isNull();
    }

    @Test
    void shouldCheckAgainWhenTheAddressChangedAfterTheCheck() {
        var row = callable(ADDRESS, LlmAuthMode.BEARER, "planted-key");
        assertThatThrownBy(
                        () -> payments.dispatch(attempt, route, row.getId().toString(), "https://earlier.example/v1"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageNotContaining("planted-key");
        assertThat(row.getDispatchedAt()).isNull();
    }

    @Test
    void shouldCountWhatEachImageCanCostBeforeTheReservation() {
        var frozen = mock(FrozenRunModel.class);
        when(models.freeze(route)).thenReturn(Optional.of(frozen));
        when(frozen.imageTokens()).thenReturn(null);
        assertThat(payments.imageTokens(route).isEmpty()).isTrue();
        assertThat(RuntimePayments.input(question(50, 2), null)).isEqualTo(50 + 2 * 256);
        when(frozen.imageTokens()).thenReturn(4096);
        assertThat(payments.imageTokens(route).path("imageTokens").asInt()).isEqualTo(4096);
        assertThat(RuntimePayments.input(question(50, 2), 4096)).isEqualTo(50 + 2 * (4096 + 256));
        assertThatThrownBy(() -> RuntimePayments.input(question(500_000, 3), 4096))
                .hasMessage("tooLarge");
    }

    private static RuntimePayments.Question question(int text, int images) {
        return new RuntimePayments.Question("1", "judge", text, images, true, true, null);
    }
}
