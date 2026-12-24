package de.tum.cit.aet.hephaestus.aimodels.usage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunBand;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunFence;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunKind;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunLease;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunRef;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunStopReason;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.agentruns.spi.ModelKind;
import de.tum.cit.aet.hephaestus.agentruns.spi.UsagePricingState;
import de.tum.cit.aet.hephaestus.agentruns.usage.LlmBudgetBlockReason;
import de.tum.cit.aet.hephaestus.agentruns.usage.ModelCallFailure;
import de.tum.cit.aet.hephaestus.agentruns.usage.UsageFundingSource;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmConnection;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmConnectionRepository;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmModel;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmModelPrice;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmModelPriceRepository;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmModelRepository;
import de.tum.cit.aet.hephaestus.aimodels.catalog.PricingMode;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.LlmCatalogTestFixtures;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/** The life of one model call's ledger row: opened before the call, measured at its end, settled with its claim. */
@Tag("integration")
class LlmUsageCallsIntegrationTest extends AbstractWorkspaceIntegrationTest {

    private static final LlmPriceSnapshot PRICED = new LlmPriceSnapshot(
            UsageFundingSource.INSTANCE,
            UsagePricingState.PRICED,
            null,
            null,
            new BigDecimal("2.00"),
            new BigDecimal("8.00"),
            null,
            null);

    @Autowired
    private LlmUsageAdminService admin;

    @Autowired
    private LlmUsageRecorder recorder;

    @Autowired
    private AgentRuns runs;

    @Autowired
    private LlmUsageRepricingSweeper sweeper;

    @Autowired
    private LlmConnectionRepository connections;

    @Autowired
    private LlmModelRepository models;

    @Autowired
    private LlmModelPriceRepository prices;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private LlmBudgetService budget;

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void shouldReadTheNewestFailureOfTheExactClaimByFailureTimeRatherThanCallOpenTime() {
        AgentRunLease lease = leasedRun("calls-failure-order");
        UUID older = open(lease, lease.epoch(), PRICED);
        UUID newer = open(lease, lease.epoch(), PRICED);
        var first = new ModelCallFailure("upstream_status", 502);
        var last = new ModelCallFailure("upstream_stalled", null);
        transactions.executeWithoutResult(tx -> recorder.complete(newer, lease.workspaceId(), null, first));
        Instant firstTime = failedAt(newer);
        transactions.executeWithoutResult(tx -> recorder.complete(older, lease.workspaceId(), null, last));
        assertThat(failedAt(older)).isAfter(firstTime);
        assertThat(occurredAt(older)).isBefore(occurredAt(newer));
        assertThat(recorder.latestFailure(lease.workspaceId(), lease.runId(), lease.epoch()))
                .isEqualTo(last);

        transactions.executeWithoutResult(tx -> recorder.complete(
                newer, lease.workspaceId(), LlmUsageRecorder.CallUsage.NONE, new ModelCallFailure("later", 503)));
        assertThat(failedAt(newer))
                .as("a repeated completion cannot move a call's failure")
                .isEqualTo(firstTime);
        assertThat(failure(newer)).isEqualTo(first);
        assertThat(row(newer)).containsEntry("call_state", "ENDED").containsEntry("unreported_calls", 1);
        assertThat(recorder.latestFailure(lease.workspaceId(), lease.runId(), lease.epoch()))
                .isEqualTo(last);

        UUID anotherEpoch = open(lease, lease.epoch() + 1, PRICED);
        transactions.executeWithoutResult(tx ->
                recorder.complete(anotherEpoch, lease.workspaceId(), null, new ModelCallFailure("other_epoch", 500)));
        assertThat(recorder.latestFailure(lease.workspaceId(), lease.runId(), lease.epoch()))
                .isEqualTo(last);
        assertThat(recorder.latestFailure(lease.workspaceId(), UUID.randomUUID(), lease.epoch()))
                .isNull();
        AgentRunLease otherWorkspace = leasedRun("calls-failure-other");
        assertThat(recorder.latestFailure(otherWorkspace.workspaceId(), lease.runId(), lease.epoch()))
                .isNull();
        transactions.executeWithoutResult(tx -> recorder.complete(
                older, otherWorkspace.workspaceId(), null, new ModelCallFailure("wrong_workspace", 403)));
        assertThat(failure(older)).isEqualTo(last);
    }

    @Test
    void shouldKeepReportedUsageWhenTheProviderReturnsANonStandardStatus() {
        AgentRunLease lease = leasedRun("calls-nonstandard-status");
        UUID call = open(lease, lease.epoch(), PRICED);

        transactions.executeWithoutResult(tx -> recorder.complete(
                call,
                lease.workspaceId(),
                new LlmUsageRecorder.CallUsage(10, 2, 0, 0, 0, 0),
                new ModelCallFailure("upstream_status", 600)));

        assertThat(row(call))
                .containsEntry("call_state", "ENDED")
                .containsEntry("input_tokens", 10L)
                .containsEntry("output_tokens", 2L)
                .containsEntry("measurement_verification", "VERIFIED")
                .containsEntry("pricing_state", "PRICED");
        assertThat((BigDecimal) row(call).get("cost_usd")).isEqualByComparingTo("0.000036");
        var failure = new ModelCallFailure("upstream_status", null);
        assertThat(failure(call)).isEqualTo(failure);
        assertThat(recorder.latestFailure(lease.workspaceId(), lease.runId(), lease.epoch()))
                .isEqualTo(failure);
    }

    @Test
    void shouldKeepMeasuredUsageWhenTheFirstFailureArrivesAfterCompletion() {
        AgentRunLease lease = leasedRun("calls-failure-after-usage");
        UUID call = open(lease, lease.epoch(), PRICED);
        complete(lease, call, new LlmUsageRecorder.CallUsage(10, 2, 0, 0, 0, 0));
        var measured = row(call);
        var failure = new ModelCallFailure("stream_failed", 200);

        transactions.executeWithoutResult(tx -> recorder.complete(call, lease.workspaceId(), null, failure));
        Instant failed = failedAt(call);
        transactions.executeWithoutResult(tx -> recorder.complete(
                call, lease.workspaceId(), LlmUsageRecorder.CallUsage.NONE, new ModelCallFailure("later", 503)));

        assertThat(row(call)).containsAllEntriesOf(measured);
        assertThat(failure(call)).isEqualTo(failure);
        assertThat(failedAt(call)).isEqualTo(failed);
    }

    @Test
    void shouldKeepTheFirstFailureWhenSettledUsageArrivesLate() {
        AgentRunLease lease = leasedRun("calls-failure-late");
        UUID call = open(lease, lease.epoch(), PRICED);
        transactions.executeWithoutResult(tx -> runs.end(fence(lease), AgentRunStopReason.COMPLETED));
        assertThat(endedAt(call)).as("nobody saw the call end yet").isNull();
        var failure = new ModelCallFailure("upstream_stalled", null);
        transactions.executeWithoutResult(tx -> recorder.complete(call, lease.workspaceId(), null, failure));
        Instant failed = failedAt(call);
        assertThat(row(call)).containsEntry("call_state", "SETTLED");
        Instant ended = endedAt(call);
        assertThat(ended).as("a call without usage ended too").isAfterOrEqualTo(failed);
        transactions.executeWithoutResult(tx -> recorder.complete(call, lease.workspaceId(), null, failure));
        assertThat(endedAt(call))
                .as("a repeated end of a settled call cannot move the first")
                .isEqualTo(ended);

        complete(lease, call, new LlmUsageRecorder.CallUsage(10, 2, 0, 0, 0, 0));
        assertThat(endedAt(call)).as("late usage cannot move the end").isEqualTo(ended);

        assertThat(row(call))
                .containsEntry("call_state", "ENDED")
                .containsEntry("input_tokens", 10L)
                .containsEntry("output_tokens", 2L);
        assertThat(failedAt(call)).isEqualTo(failed);
        assertThat(failure(call)).isEqualTo(failure);
        assertThat(recorder.latestFailure(lease.workspaceId(), lease.runId(), lease.epoch()))
                .isEqualTo(failure);
    }

    @Test
    void shouldWriteOneMeasuredRowWhenACallOpensAndCompletes() {
        AgentRunLease lease = leasedRun("calls-measured");
        UUID call = open(lease, lease.epoch(), PRICED);

        assertThat(row(call))
                .as("open before the call leaves, at zero until it ends")
                .containsEntry("call_state", "OPEN")
                .containsEntry("pricing_state", "PRICED")
                .containsEntry("measurement_verification", "UNKNOWN");
        assertThat(endedAt(call)).as("an open call has no end").isNull();

        complete(lease, call, new LlmUsageRecorder.CallUsage(1_000_000, 100_000, 0, 0, 0, 0));

        Instant ended = endedAt(call);
        assertThat(ended).isAfter(occurredAt(call));
        complete(lease, call, new LlmUsageRecorder.CallUsage(1, 1, 0, 0, 0, 0));
        assertThat(endedAt(call))
                .as("a repeated completion cannot move the end")
                .isEqualTo(ended);

        assertThat(row(call))
                .containsEntry("call_state", "ENDED")
                .containsEntry("input_tokens", 1_000_000L)
                .containsEntry("output_tokens", 100_000L)
                .containsEntry("total_calls", 1)
                .containsEntry("unreported_calls", 0)
                .containsEntry("usage_provenance", "PROXY")
                .containsEntry("measurement_verification", "VERIFIED")
                .containsEntry("pricing_state", "PRICED");
        assertThat((BigDecimal) row(call).get("cost_usd")).isEqualByComparingTo("2.80");
    }

    @Test
    void shouldEndACallWithoutUsageUnverifiableAndUnpricedNeverAtZero() {
        AgentRunLease lease = leasedRun("calls-no-usage");
        UUID call = open(lease, lease.epoch(), PRICED);

        complete(lease, call, null);

        assertThat(row(call))
                .containsEntry("call_state", "ENDED")
                .containsEntry("measurement_verification", "UNVERIFIABLE")
                .containsEntry("pricing_state", "UNPRICED")
                .containsEntry("unreported_calls", 1)
                .containsEntry("cost_usd", null);
        assertThat(endedAt(call)).isAfter(occurredAt(call));
    }

    @Test
    void shouldSettleTheOpenCallsOfTheEndingClaimOnlyWhenTheRunEnds() {
        AgentRunLease lease = leasedRun("calls-settle");
        UUID open = open(lease, lease.epoch(), PRICED);
        UUID measured = open(lease, lease.epoch(), PRICED);
        complete(lease, measured, new LlmUsageRecorder.CallUsage(10, 0, 0, 0, 0, 0));
        UUID otherClaim = open(lease, lease.epoch() + 1, PRICED);

        transactions.executeWithoutResult(tx ->
                assertThat(runs.end(fence(lease), AgentRunStopReason.COMPLETED)).isEqualTo(AgentRuns.EndOutcome.ENDED));

        assertThat(row(open))
                .containsEntry("call_state", "SETTLED")
                .containsEntry("measurement_verification", "UNVERIFIABLE")
                .containsEntry("pricing_state", "UNPRICED")
                .containsEntry("unreported_calls", 1)
                .containsEntry("cost_usd", null);
        assertThat(row(measured))
                .as("a measured call keeps its measurement")
                .containsEntry("measurement_verification", "VERIFIED")
                .containsEntry("pricing_state", "PRICED");
        assertThat(row(otherClaim)).as("another claim's call is not this end's").containsEntry("call_state", "OPEN");
    }

    @Test
    void shouldMeasureASettledCallAgainWhenItsAnswerArrivesAfterItsClaimEnded() {
        AgentRunLease lease = leasedRun("calls-late");
        UUID call = open(lease, lease.epoch(), PRICED);
        transactions.executeWithoutResult(
                tx -> assertThat(runs.requeue(fence(lease), AgentRuns.Charge.FREE, Duration.ZERO, null))
                        .isTrue());
        Instant dated = occurredAt(call);
        assertThat(row(call)).containsEntry("measurement_verification", "UNVERIFIABLE");

        complete(lease, call, new LlmUsageRecorder.CallUsage(500, 50, 0, 0, 0, 0));

        // The measurement replaces the settlement at the price frozen before the call left.
        assertThat(row(call))
                .containsEntry("call_state", "ENDED")
                .containsEntry("input_tokens", 500L)
                .containsEntry("output_tokens", 50L)
                .containsEntry("unreported_calls", 0)
                .containsEntry("measurement_verification", "VERIFIED")
                .containsEntry("pricing_state", "PRICED")
                .containsEntry("usage_provenance", "PROXY");
        assertThat(occurredAt(call)).as("the call keeps its date").isEqualTo(dated);

        // A second answer of the same call changes nothing.
        complete(lease, call, new LlmUsageRecorder.CallUsage(9_999, 0, 0, 0, 0, 0));
        assertThat(row(call)).containsEntry("input_tokens", 500L);
    }

    @ParameterizedTest
    @EnumSource(
            value = UsagePricingState.class,
            names = {"PRICED", "NO_CHARGE"})
    void shouldPriceLateUsageAtTheFrozenModeWhenItsClaimEndedFirst(UsagePricingState state) {
        AgentRunLease lease =
                leasedRun(state == UsagePricingState.PRICED ? "calls-frozen-priced" : "calls-frozen-free");
        var price = new LlmPriceSnapshot(
                UsageFundingSource.WORKSPACE,
                state,
                null,
                999999L,
                new BigDecimal("2.00"),
                new BigDecimal("8.00"),
                null,
                null);
        UUID call = open(lease, lease.epoch(), price, new BigDecimal("3.00"));
        UUID error = open(lease, lease.epoch(), price, new BigDecimal("3.00"));
        transactions.executeWithoutResult(tx -> runs.end(fence(lease), AgentRunStopReason.COMPLETED));
        complete(lease, call, new LlmUsageRecorder.CallUsage(1_000_000, 100_000, 0, 0, 0, 0));
        complete(lease, error, LlmUsageRecorder.CallUsage.NONE);
        assertThat(row(call)).containsEntry("pricing_state", state.name());
        assertThat((BigDecimal) row(call).get("cost_usd"))
                .isEqualByComparingTo(state == UsagePricingState.PRICED ? "2.80" : "0");
        assertThat(row(error)).containsEntry("pricing_state", state.name());
        assertThat((BigDecimal) row(error).get("cost_usd")).isZero();
    }

    @Test
    void shouldRefuseAReopenedOrResettledMeasuredCallAndAnEditedInitialPrice() {
        AgentRunLease lease = leasedRun("calls-transition-guard");
        UUID call = open(lease, lease.epoch(), PRICED);
        complete(lease, call, LlmUsageRecorder.CallUsage.NONE);
        for (String state : new String[] {"OPEN", "SETTLED"})
            assertThatThrownBy(() -> jdbc.update("UPDATE llm_usage_event SET call_state = ? WHERE id = ?", state, call))
                    .hasMessageContaining("Illegal usage call transition");
        assertThatThrownBy(() -> jdbc.update(
                        "UPDATE llm_usage_event SET initial_pricing_state = 'NO_CHARGE' WHERE id = ?", call))
                .hasMessageContaining("A model call keeps its initial pricing state");
    }

    @Test
    void shouldKeepTheCallsOfADeletedRunWithoutTheirRun() {
        AgentRunLease lease = leasedRun("calls-deleted-run");
        UUID measured = open(lease, lease.epoch(), PRICED);
        complete(lease, measured, new LlmUsageRecorder.CallUsage(10, 0, 0, 0, 0, 0));
        UUID open = open(lease, lease.epoch(), PRICED);

        // A deleted turn deletes its run the same way.
        jdbc.update("DELETE FROM agent_run WHERE id = ?", lease.runId());

        assertThat(row(measured)).containsEntry("run_id", null).containsEntry("input_tokens", 10L);
        assertThat(row(open))
                .as("the run's deletion settles the call it left open")
                .containsEntry("run_id", null)
                .containsEntry("call_state", "SETTLED")
                .containsEntry("measurement_verification", "UNVERIFIABLE");
    }

    @Test
    void shouldPriceAnUnpricedVerifiedCallOfAnOlderMonth() {
        AgentRunLease lease = leasedRun("calls-reprice-older");
        LlmConnection connection = connections.save(LlmCatalogTestFixtures.connection("calls-reprice-conn"));
        LlmModel model = models.save(LlmCatalogTestFixtures.model(connection, "calls-reprice-model", "gpt-calls"));
        LlmModelPrice price = new LlmModelPrice();
        price.setModel(model);
        price.setPricingMode(PricingMode.UNPRICED);
        price.setEffectiveFrom(Instant.now().minus(200, ChronoUnit.DAYS));
        price = prices.saveAndFlush(price);
        var unpriced = new LlmPriceSnapshot(
                UsageFundingSource.INSTANCE, UsagePricingState.UNPRICED, price.getId(), null, null, null, null, null);
        UUID call = open(lease, lease.epoch(), unpriced);
        var failure = new ModelCallFailure("stream_failed", 200);
        transactions.executeWithoutResult(tx -> recorder.complete(
                call, lease.workspaceId(), new LlmUsageRecorder.CallUsage(1_000_000, 0, 0, 0, 0, 0), failure));
        Instant failed = failedAt(call);
        Instant threeMonthsAgo = Instant.now().minus(92, ChronoUnit.DAYS);
        jdbc.update(
                "UPDATE llm_usage_event SET started_at = ?, occurred_at = ? WHERE id = ?",
                Timestamp.from(threeMonthsAgo),
                Timestamp.from(threeMonthsAgo),
                call);
        price.setPricingMode(PricingMode.PRICED);
        price.setPer1mInputUsd(new BigDecimal("3.00"));
        price.setPer1mOutputUsd(new BigDecimal("9.00"));
        prices.saveAndFlush(price);

        sweeper.repriceNow();

        assertThat(row(call)).containsEntry("pricing_state", "PRICED");
        assertThat((BigDecimal) row(call).get("cost_usd")).isEqualByComparingTo("3.00");
        assertThat(failure(call)).isEqualTo(failure);
        assertThat(failedAt(call)).isEqualTo(failed);
    }

    /**
     * A provider timeout and a client abort both end the call without reported usage; a crash leaves it open until its
     * claim ends. Each way, the call keeps the upper bound it opened with.
     */
    @Test
    void shouldKeepTheUpperBoundWhenACallEndsWithoutUsageOrItsClaimEndsFirst() {
        AgentRunLease lease = leasedRun("calls-bound-kept");
        UUID cut = open(lease, lease.epoch(), PRICED, new BigDecimal("0.120000"));
        UUID crashed = open(lease, lease.epoch(), PRICED, new BigDecimal("0.340000"));

        complete(lease, cut, null);
        transactions.executeWithoutResult(tx ->
                assertThat(runs.end(fence(lease), AgentRunStopReason.COMPLETED)).isEqualTo(AgentRuns.EndOutcome.ENDED));

        assertThat(row(cut)).containsEntry("call_state", "ENDED");
        assertThat(row(crashed)).containsEntry("call_state", "SETTLED");
        for (UUID call : new UUID[] {cut, crashed})
            assertThat(row(call))
                    .containsEntry("measurement_verification", "UNVERIFIABLE")
                    .containsEntry("pricing_state", "UNPRICED")
                    .containsEntry("cost_usd", null);
        assertThat((BigDecimal) row(cut).get("cost_bound_usd")).isEqualByComparingTo("0.12");
        assertThat((BigDecimal) row(crashed).get("cost_bound_usd")).isEqualByComparingTo("0.34");
    }

    @Test
    void shouldDropTheUpperBoundWhenTheCallNeedsARateItsPriceLacks() {
        AgentRunLease lease = leasedRun("calls-bound-dropped");
        UUID call = open(lease, lease.epoch(), PRICED, new BigDecimal("0.500000"));

        // The frozen price has no cache-read rate, so neither the cost nor the bound is known.
        complete(lease, call, new LlmUsageRecorder.CallUsage(10, 10, 10, 0, 0, 0));

        assertThat(row(call))
                .containsEntry("measurement_verification", "VERIFIED")
                .containsEntry("pricing_state", "UNPRICED")
                .containsEntry("cost_bound_usd", null);
    }

    @Test
    void shouldCountEachOpenOrUnmeasuredCallAtItsUpperBoundAgainstTheMonthlyCap() {
        AgentRunLease lease = leasedRun("calls-bound-cap");
        jdbc.update("UPDATE workspace SET monthly_llm_budget_usd = 1.00 WHERE id = ?", lease.workspaceId());
        UUID unmeasured = open(lease, lease.epoch(), PRICED, new BigDecimal("0.400000"));
        complete(lease, unmeasured, null);
        UUID measured = open(lease, lease.epoch(), PRICED, new BigDecimal("0.900000"));
        complete(lease, measured, new LlmUsageRecorder.CallUsage(100_000, 0, 0, 0, 0, 0));

        LlmBudgetHeadroom headroom = budget.headroom(lease.workspaceId());
        assertThat(headroom.instanceSpentUsd())
                .as("the unmeasured call at its bound, the measured one at its cost")
                .isEqualByComparingTo("0.60");
        assertThat(headroom.decide().forFunding(UsageFundingSource.INSTANCE))
                .as("a bound keeps the month verifiable, and a later call within the cap may start")
                .isEqualTo(LlmBudgetBlockReason.NONE);

        // A call at its provider holds its bound too, so the next one finds the cap reached.
        open(lease, lease.epoch(), PRICED, new BigDecimal("0.400000"));

        assertThat(budget.headroom(lease.workspaceId()).instanceSpentUsd()).isEqualByComparingTo("1.00");
        assertThat(budget.decide(lease.workspaceId()).forFunding(UsageFundingSource.INSTANCE))
                .isEqualTo(LlmBudgetBlockReason.EXHAUSTED);
    }

    @Test
    void shouldBlockTheCapWhenAnUnmeasuredCallHasNoUpperBound() {
        AgentRunLease lease = leasedRun("calls-no-bound-cap");
        jdbc.update("UPDATE workspace SET monthly_llm_budget_usd = 1.00 WHERE id = ?", lease.workspaceId());
        UUID call = open(lease, lease.epoch(), PRICED);
        complete(lease, call, null);

        assertThat(budget.decide(lease.workspaceId()).forFunding(UsageFundingSource.INSTANCE))
                .isEqualTo(LlmBudgetBlockReason.UNPRICED_USAGE_BLOCKED);
    }

    @Test
    void shouldNeverRepriceAnUnmeasuredCallThatCountsAtItsBound() {
        AgentRunLease lease = leasedRun("calls-bound-reprice");
        LlmConnection connection = connections.save(LlmCatalogTestFixtures.connection("calls-bound-conn"));
        LlmModel model = models.save(LlmCatalogTestFixtures.model(connection, "calls-bound-model", "gpt-bound"));
        LlmModelPrice price = new LlmModelPrice();
        price.setModel(model);
        price.setPricingMode(PricingMode.PRICED);
        price.setPer1mInputUsd(new BigDecimal("3.00"));
        price.setPer1mOutputUsd(new BigDecimal("9.00"));
        price.setEffectiveFrom(Instant.now().minus(1, ChronoUnit.DAYS));
        price = prices.saveAndFlush(price);
        var frozen = new LlmPriceSnapshot(
                UsageFundingSource.INSTANCE,
                UsagePricingState.PRICED,
                price.getId(),
                null,
                new BigDecimal("3.00"),
                new BigDecimal("9.00"),
                null,
                null);
        UUID call = open(lease, lease.epoch(), frozen, new BigDecimal("0.250000"));
        complete(lease, call, null);

        sweeper.repriceNow();

        assertThat(row(call))
                .containsEntry("measurement_verification", "UNVERIFIABLE")
                .containsEntry("pricing_state", "UNPRICED")
                .containsEntry("cost_usd", null);
        assertThat((BigDecimal) row(call).get("cost_bound_usd")).isEqualByComparingTo("0.25");
    }

    @Test
    void shouldMeasureAnInstanceDraftWithoutAWorkspace() {
        var draft = openInstanceDraft();
        UUID call = draft.call();
        assertThat(row(call))
                .containsEntry("workspace_id", null)
                .containsEntry("run_id", draft.lease().runId())
                .containsEntry("call_state", "OPEN");
        var usage = new LlmUsageRecorder.CallUsage(1_000_000, 100_000, 0, 0, 0, 0);
        Boolean first = transactions.execute(tx -> recorder.complete(call, null, usage));
        Boolean duplicate = transactions.execute(tx -> recorder.complete(call, null, usage));
        assertThat(first).isTrue();
        assertThat(duplicate).isFalse();
        assertThat(row(call)).containsEntry("call_state", "ENDED").containsEntry("input_tokens", 1_000_000L);
        assertThat((BigDecimal) row(call).get("cost_usd")).isEqualByComparingTo("2.80");
        assertThatThrownBy(() -> jdbc.update(
                        "UPDATE llm_usage_event SET call_state='ENDED',source_type='REVIEW_JOB' WHERE id=?", call))
                .hasMessageContaining("ck_llm_usage_event_scope");
    }

    @Test
    void shouldKeepTheBoundWhenAnInstanceDraftEndsWithoutUsage() {
        var draft = openInstanceDraft();
        UUID call = draft.call();
        transactions.executeWithoutResult(tx -> recorder.complete(call, null, null));
        assertThat(row(call))
                .containsEntry("call_state", "ENDED")
                .containsEntry("pricing_state", "UNPRICED")
                .containsEntry("unreported_calls", 1)
                .containsEntry("cost_usd", null);
        assertThat((BigDecimal) row(call).get("cost_bound_usd")).isEqualByComparingTo("0.25");
    }

    @Test
    void shouldSettleAnEndedDraftCallAndAcceptLateMeasurementAtTheFrozenPrice() {
        var draft = openInstanceDraft();
        UUID call = draft.call();
        endDraft(draft);
        assertThat(row(call))
                .containsEntry("call_state", "SETTLED")
                .containsEntry("measurement_verification", "UNVERIFIABLE")
                .containsEntry("pricing_state", "UNPRICED")
                .containsEntry("cost_usd", null);
        assertThat((BigDecimal) row(call).get("cost_bound_usd")).isEqualByComparingTo("0.25");
        transactions.executeWithoutResult(
                tx -> recorder.complete(call, null, new LlmUsageRecorder.CallUsage(1_000_000, 100_000, 0, 0, 0, 0)));
        assertThat(row(call)).containsEntry("call_state", "ENDED").containsEntry("pricing_state", "PRICED");
        assertThat((BigDecimal) row(call).get("cost_usd")).isEqualByComparingTo("2.80");
    }

    @Test
    void shouldKeepAnInstanceCallsFirstFailureWhenItsSettledUsageArrivesLate() {
        var draft = openInstanceDraft();
        UUID call = draft.call();
        var other = leasedRun("instance-failure-other");
        var firstFailure = new ModelCallFailure("upstream_stalled", null);
        Boolean wrongScope =
                transactions.execute(tx -> recorder.complete(call, other.workspaceId(), null, firstFailure));
        assertThat(wrongScope).isFalse();
        assertThat(jdbc.queryForObject("SELECT failed_at FROM llm_usage_event WHERE id=?", Timestamp.class, call))
                .isNull();
        endDraft(draft);
        Boolean unmeasured = transactions.execute(tx -> recorder.complete(call, null, null, firstFailure));
        assertThat(unmeasured).isFalse();
        Instant firstTime = failedAt(call);
        assertThat(failure(call)).isEqualTo(firstFailure);
        var usage = new LlmUsageRecorder.CallUsage(1_000_000, 100_000, 0, 0, 0, 0);
        var laterFailure = new ModelCallFailure("upstream_status", 503);
        Boolean measured = transactions.execute(tx -> recorder.complete(call, null, usage, laterFailure));
        Boolean duplicate = transactions.execute(tx -> recorder.complete(call, null, usage, laterFailure));
        assertThat(measured).isTrue();
        assertThat(duplicate).isFalse();
        assertThat(failure(call)).isEqualTo(firstFailure);
        assertThat(failedAt(call)).isEqualTo(firstTime);
        assertThat(row(call))
                .containsEntry("workspace_id", null)
                .containsEntry("run_id", draft.lease().runId())
                .containsEntry("call_state", "ENDED")
                .containsEntry("input_tokens", 1_000_000L);
        assertThat((BigDecimal) row(call).get("cost_usd")).isEqualByComparingTo("2.80");
    }

    @Test
    void shouldSettleOnlyTheCallOwnedByTheEndingDraft() {
        var selected = openInstanceDraft();
        var other = openInstanceDraft();
        endDraft(selected);
        assertThat(row(selected.call())).containsEntry("call_state", "SETTLED");
        assertThat(row(other.call())).containsEntry("call_state", "OPEN");
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldRecoverOnlyExpiredRunlessProbesAndAcceptTheirLateFrozenMeasurement(boolean workspaceProbe) {
        Long workspaceId = workspaceProbe ? leasedRun("probe-scope").workspaceId() : null;
        UUID expired = openProbe(workspaceId, Instant.now().minusSeconds(1));
        UUID live = openProbe(workspaceId, Instant.now().plusSeconds(60));
        recorder.recoverInstanceCalls();
        recorder.recoverInstanceCalls();
        assertThat(row(expired))
                .containsEntry("call_state", "SETTLED")
                .containsEntry("measurement_verification", "UNVERIFIABLE")
                .containsEntry("pricing_state", "UNPRICED")
                .containsEntry("cost_usd", null);
        assertThat(row(live)).containsEntry("call_state", "OPEN");
        assertThat((BigDecimal) row(expired).get("cost_bound_usd")).isEqualByComparingTo("0.25");
        var firstFailure = new ModelCallFailure("upstream_stalled", null);
        Long wrongWorkspace =
                workspaceProbe ? null : leasedRun("probe-wrong-scope").workspaceId();
        Boolean wrongScope = transactions.execute(tx -> recorder.complete(expired, wrongWorkspace, null, firstFailure));
        assertThat(wrongScope).isFalse();
        assertThat(jdbc.queryForObject(
                        "SELECT call_failure::text FROM llm_usage_event WHERE id=?", String.class, expired))
                .isNull();
        Boolean unmeasured = transactions.execute(tx -> recorder.complete(expired, workspaceId, null, firstFailure));
        assertThat(unmeasured).isFalse();
        Instant firstTime = failedAt(expired);
        var lateUsage = new LlmUsageRecorder.CallUsage(1_000_000, 100_000, 0, 0, 0, 0);
        var laterFailure = new ModelCallFailure("upstream_status", 503);
        Boolean measured = transactions.execute(tx -> recorder.complete(expired, workspaceId, lateUsage, laterFailure));
        Boolean duplicate =
                transactions.execute(tx -> recorder.complete(expired, workspaceId, lateUsage, laterFailure));
        assertThat(measured).isTrue();
        assertThat(duplicate).isFalse();
        assertThat(failure(expired)).isEqualTo(firstFailure);
        assertThat(failedAt(expired)).isEqualTo(firstTime);
        assertThat(row(expired)).containsEntry("call_state", "ENDED").containsEntry("pricing_state", "PRICED");
        assertThat((BigDecimal) row(expired).get("cost_usd")).isEqualByComparingTo("2.80");
    }

    @ParameterizedTest
    @EnumSource(
            value = UsageSourceType.class,
            names = {"PERSONAL_CONVERSATION", "MENTOR_ATTEMPT"})
    void shouldRequireTheMatchingPositiveEpochAndOpenBoundsWhenAMentorCallNamesARun(UsageSourceType source) {
        boolean personal = source == UsageSourceType.PERSONAL_CONVERSATION;
        String scope = personal ? "personal" : "team";
        long reviewed = Objects.requireNonNull(createWorkspace(
                        "mentor-calls-" + scope,
                        "Mentor",
                        "mentor-org-" + scope,
                        AccountType.ORG,
                        persistUser("mentor-owner-" + scope))
                .getId());
        Long workspaceId = personal ? null : reviewed;
        long asker = Objects.requireNonNull(persistAccount("Asker").getId());
        Long payer = personal ? asker : null;
        UUID run = UUID.randomUUID();
        UUID call = UUID.randomUUID();
        jdbc.update(
                """
                INSERT INTO agent_run(id, workspace_id, holder, kind, band, concurrency_key, deadline,
                    state, started_at, lease_epoch, leased_until, authorization_stamp)
                VALUES (?, ?, 'SERVER', 'ANSWER', 'INTERACTIVE', ?, now() + interval '1 hour',
                    'LEASED', now(), 3, now() + interval '1 minute', CAST(? AS jsonb))
                """,
                run,
                workspaceId,
                "place:" + UUID.randomUUID(),
                personal ? "{\"account\":1}" : "{\"workspace\":1}");
        // The table owner seeds the attempt. The application role opens the call with no owner bound, as the proxy
        // does: row-level security hides the attempt from it, and the guard still finds the attempt's run.
        UUID attempt = mentorAttempt(PostgreSQLTestContainer.ownerJdbc(), asker, reviewed, workspaceId, run);
        jdbc.update(
                """
                INSERT INTO llm_usage_event(id, workspace_id, job_type, source_type, source_id, source_attempt,
                    run_id, lease_epoch, model_kind, funding_source, payer_account_id, call_state, cost_bound_usd,
                    settle_after, occurred_at, started_at)
                VALUES (?, ?, ?, ?, ?, 3, ?, 3, 'CHAT', ?, ?, 'OPEN', 1, now() + interval '1 minute', now(), now())
                """,
                call,
                workspaceId,
                source.name(),
                source.name(),
                attempt,
                run,
                personal ? "INSTANCE" : "WORKSPACE",
                payer);
        assertThat(row(call)).containsEntry("run_id", run).containsEntry("call_state", "OPEN");

        assertThatThrownBy(() -> jdbc.update("UPDATE llm_usage_event SET source_attempt = 2 WHERE id = ?", call))
                .hasMessageContaining("ck_llm_usage_event_scope");
        assertThatThrownBy(() -> jdbc.update(
                        "UPDATE llm_usage_event SET source_attempt = 0, lease_epoch = 0 WHERE id = ?", call))
                .hasMessageContaining("ck_llm_usage_event_scope");
        assertThatThrownBy(() -> jdbc.update("UPDATE llm_usage_event SET cost_bound_usd = NULL WHERE id = ?", call))
                .hasMessageContaining("ck_mentor_open_bounds");
        assertThatThrownBy(() -> jdbc.update("UPDATE llm_usage_event SET settle_after = NULL WHERE id = ?", call))
                .hasMessageContaining("ck_mentor_open_bounds");
        if (personal) {
            assertThatThrownBy(
                            () -> jdbc.update("UPDATE llm_usage_event SET payer_account_id = NULL WHERE id = ?", call))
                    .hasMessageContaining("ck_mentor_open_bounds");
        }
        jdbc.update("UPDATE llm_usage_event SET call_state = 'ENDED' WHERE id = ?", call);
        assertThatThrownBy(() -> jdbc.update("UPDATE llm_usage_event SET lease_epoch = NULL WHERE id = ?", call))
                .hasMessageContaining("ck_llm_usage_event_scope");
        jdbc.update("DELETE FROM agent_run WHERE id = ?", run);
        assertThat(row(call)).containsEntry("run_id", null).containsEntry("call_state", "ENDED");
    }

    /** A personal attempt of a review request that links {@code run}; it names a workspace when it works for one. */
    private static UUID mentorAttempt(
            JdbcTemplate owner, long account, long reviewed, @Nullable Long workspaceId, UUID run) {
        Long item = owner.queryForObject(
                """
                INSERT INTO item(workspace_id, kind, source_id, created_at) VALUES (?, 'test.item', ?, now())
                RETURNING id
                """, Long.class, reviewed, ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE));
        UUID review = UUID.randomUUID();
        owner.update("""
                INSERT INTO review(id, workspace_id, item_id, kind, item_version, origin, ordered_at, version_kind,
                    audience)
                VALUES (?, ?, ?, 'ITEM', 'test:1', 'REQUEST', now(), 'ITEM_REVISION', 'PERSONAL')
                """, review, reviewed, item);
        UUID request = UUID.randomUUID();
        owner.update("""
                INSERT INTO mentor_request(id, account_id, kind, event_id, review_id, workspace_id, version, state,
                    opened_at, deadline, owner_kind)
                VALUES (?, ?, 'REVIEW', ?, ?, ?, 1, 'RUNNING', now(), now() + interval '2 hours', 'PERSONAL')
                """, request, account, UUID.randomUUID(), review, reviewed);
        UUID attempt = UUID.randomUUID();
        owner.update("""
                INSERT INTO mentor_attempt(id, account_id, request_id, request_version, work_class, state, claims,
                    lease_epoch, due_at, deadline, created_at, owner_kind, workspace_id, run_id)
                VALUES (?, ?, ?, 1, 'BACKGROUND', 'QUEUED', 0, 0, now(), now() + interval '2 hours', now(), 'PERSONAL',
                    ?, ?)
                """, attempt, account, request, workspaceId, run);
        return attempt;
    }

    /**
     * A legacy Mentor call has no run whose end settles it. A replica that stopped during the call leaves the row
     * open, and recovery settles it unverifiable at its bound once its deadline passed.
     */
    @Test
    void shouldSettleAnAbandonedMentorCallAfterItsDeadline() {
        long workspaceId = leasedRun("mentor-crash").workspaceId();
        UUID expired = openMentorCall(workspaceId, Instant.now().minusSeconds(1));
        UUID live = openMentorCall(workspaceId, Instant.now().plusSeconds(60));

        recorder.recoverInstanceCalls();

        assertThat(row(expired))
                .containsEntry("call_state", "SETTLED")
                .containsEntry("measurement_verification", "UNVERIFIABLE")
                .containsEntry("cost_usd", null);
        assertThat((BigDecimal) row(expired).get("cost_bound_usd")).isEqualByComparingTo("0.25");
        assertThat(row(live)).containsEntry("call_state", "OPEN");
    }

    private UUID openMentorCall(long workspaceId, Instant deadline) {
        var price = new LlmPriceSnapshot(
                UsageFundingSource.WORKSPACE,
                PRICED.pricingState(),
                null,
                null,
                PRICED.per1mInputUsd(),
                PRICED.per1mOutputUsd(),
                null,
                null);
        return Objects.requireNonNull(transactions.execute(tx -> recorder.open(new LlmUsageRecorder.OpenCall(
                workspaceId,
                null,
                null,
                UsageSourceType.MENTOR_ATTEMPT.name(),
                UsageSourceType.MENTOR_ATTEMPT,
                UUID.randomUUID(),
                3,
                null,
                ModelKind.CHAT,
                null,
                "mentor-model",
                price,
                new BigDecimal("0.25"),
                null,
                deadline))));
    }

    @Test
    void shouldRejectFictionalScopeOrMissingRecoveryOwnershipForAProbe() {
        UUID call = openProbe(null, Instant.now().plusSeconds(60));
        assertThatThrownBy(() -> jdbc.update(
                        "UPDATE llm_usage_event SET call_state='ENDED',source_type='REVIEW_JOB' WHERE id=?", call))
                .hasMessageContaining("ck_llm_usage_event_scope");
        assertThatThrownBy(() -> jdbc.update("UPDATE llm_usage_event SET funding_source='WORKSPACE' WHERE id=?", call))
                .hasMessageContaining("ck_llm_usage_event_scope");
        assertThatThrownBy(() -> jdbc.update("UPDATE llm_usage_event SET action_id=gen_random_uuid() WHERE id=?", call))
                .hasMessageContaining("ck_llm_usage_event_scope");
        assertThatThrownBy(() -> jdbc.update("UPDATE llm_usage_event SET lease_epoch=1 WHERE id=?", call))
                .hasMessageContaining("ck_llm_usage_event_scope");
        assertThatThrownBy(() -> jdbc.update("UPDATE llm_usage_event SET settle_after=NULL WHERE id=?", call))
                .hasMessageContaining("ck_llm_usage_event_open_call");
    }

    @Test
    void shouldCostVerifiedZeroUnitsWithoutAPriceButKeepMissingUsageUnknown() {
        UUID zero = openUnpricedProbe();
        UUID missing = openUnpricedProbe();
        transactions.executeWithoutResult(tx -> recorder.complete(zero, null, LlmUsageRecorder.CallUsage.NONE));
        transactions.executeWithoutResult(tx -> recorder.complete(missing, null, null));
        assertThat(row(zero))
                .containsEntry("pricing_state", "NO_CHARGE")
                .containsEntry("measurement_verification", "VERIFIED");
        assertThat((BigDecimal) row(zero).get("cost_usd")).isZero();
        assertThat(row(missing))
                .containsEntry("pricing_state", "UNPRICED")
                .containsEntry("cost_usd", null)
                .containsEntry("measurement_verification", "UNVERIFIABLE");
    }

    private UUID openUnpricedProbe() {
        return Objects.requireNonNull(transactions.execute(tx -> recorder.open(new LlmUsageRecorder.OpenCall(
                null,
                null,
                null,
                "MODEL_CAPABILITY_PROBE",
                UsageSourceType.PROBE,
                UUID.randomUUID(),
                0,
                null,
                ModelKind.CHAT,
                null,
                "synthetic-probe",
                LlmPriceSnapshot.unpricedInstance(),
                null,
                null,
                Instant.now().plusSeconds(60)))));
    }

    private UUID openProbe(@Nullable Long workspaceId, Instant deadline) {
        var price = new LlmPriceSnapshot(
                workspaceId == null ? UsageFundingSource.INSTANCE : UsageFundingSource.WORKSPACE,
                PRICED.pricingState(),
                null,
                null,
                PRICED.per1mInputUsd(),
                PRICED.per1mOutputUsd(),
                null,
                null);
        return Objects.requireNonNull(transactions.execute(tx -> recorder.open(new LlmUsageRecorder.OpenCall(
                workspaceId,
                null,
                null,
                "MODEL_CAPABILITY_PROBE",
                UsageSourceType.PROBE,
                UUID.randomUUID(),
                0,
                null,
                ModelKind.CHAT,
                null,
                "synthetic-probe",
                price,
                new BigDecimal("0.25"),
                null,
                deadline))));
    }

    @Test
    void shouldHoldOnlyOneConcurrentDraftAndReportItsBoundApartFromMeasuredSpend() throws Exception {
        jdbc.update("INSERT INTO llm_budget VALUES ('INSTALLATION', 0.27, 'ADMIN', 0)");
        UUID probe = openProbe(null, Instant.now().plusSeconds(60));
        transactions.executeWithoutResult(
                tx -> recorder.complete(probe, null, new LlmUsageRecorder.CallUsage(10_000, 0, 0, 0, 0, 0)));
        var workspace = leasedRun("installation-control");
        open(workspace, workspace.epoch(), PRICED);
        var first = draftRequest().row();
        var second = draftRequest().row();
        var holder = HeldTransaction.holdIn(
                transactions,
                jdbc,
                () -> assertThat(recorder.openInstallation(first, recorder.lockInstallationBudget()))
                        .isPresent());
        var follower = CompletableFuture.runAsync(() -> transactions.executeWithoutResult(
                tx -> assertThat(recorder.openInstallation(second, recorder.lockInstallationBudget()))
                        .isEmpty()));
        holder.commitAfter(
                follower, () -> assertThat(holder.blockedStatements()).anyMatch(sql -> sql.contains("llm_budget")));
        follower.get(10, TimeUnit.SECONDS);
        assertThat(jdbc.queryForList(
                        "SELECT source_id FROM llm_usage_event WHERE source_id IN (?,?) AND call_state='OPEN'",
                        UUID.class,
                        first.sourceId(),
                        second.sourceId()))
                .containsExactly(first.sourceId());
        var month = YearMonth.now(ZoneOffset.UTC);
        var report = admin.getReport(month).installation();
        assertThat(report.resetsAt())
                .isEqualTo(LlmBudgetService.MonthWindow.of(month).to());
        assertThat(admin.getReport(month.minusMonths(1)).installation().resetsAt())
                .isNull();
        assertThat(report.choice()).isEqualTo(AdminLlmUsageReportDTO.InstallationBudgetChoice.ADMIN);
        assertThat(report.monthlyBudgetUsd()).isEqualByComparingTo("0.27");
        assertThat(report.confirmedCostUsd()).isEqualByComparingTo("0.02");
        assertThat(report.unmeasured().upperBoundUsd()).isEqualByComparingTo("0.25");
        assertThat(report.unknown()).isFalse();
    }

    @Test
    void shouldRefuseABoundedDraftWhenAnEarlierProbeHasUnknownCost() {
        jdbc.update("INSERT INTO llm_budget VALUES ('INSTALLATION', 10, 'ADMIN', 0)");
        openUnpricedProbe();
        var call = draftRequest().row();
        transactions.executeWithoutResult(
                tx -> assertThat(recorder.openInstallation(call, recorder.lockInstallationBudget()))
                        .isEmpty());
        assertThat(jdbc.queryForList("SELECT id FROM llm_usage_event WHERE source_id=?", call.sourceId()))
                .isEmpty();
        assertThat(admin.getReport(YearMonth.now(ZoneOffset.UTC)).installation().unknown())
                .isTrue();
    }

    private record DraftRequest(LlmUsageRecorder.OpenCall row, AgentRunLease lease) {}

    private DraftCall openInstanceDraft() {
        return Objects.requireNonNull(transactions.execute(tx -> {
            var request = draftRequest();
            return new DraftCall(recorder.open(request.row()), request.lease());
        }));
    }

    private DraftRequest draftRequest() {
        UUID report = UUID.randomUUID();
        String key = "draft:" + report + ":1";
        return Objects.requireNonNull(transactions.execute(tx -> {
            runs.enqueueReportDraft(key, Duration.ofMinutes(1));
            var lease = runs.claimSubject(AgentRunRef.INSTANCE_SCOPE, key, Set.of(AgentRunKind.DRAFT_REPORT))
                    .orElseThrow();
            var row = new LlmUsageRecorder.OpenCall(
                    null,
                    lease.runId(),
                    lease.epoch(),
                    "REPORT_DRAFT",
                    UsageSourceType.PRODUCT_FEEDBACK_DRAFT,
                    report,
                    1,
                    null,
                    ModelKind.CHAT,
                    null,
                    "draft-model",
                    PRICED,
                    new BigDecimal("0.25"));
            return new DraftRequest(row, lease);
        }));
    }

    private void endDraft(DraftCall draft) {
        transactions.executeWithoutResult(tx -> runs.end(draft.lease().fence(), AgentRunStopReason.CANCELLED));
    }

    private record DraftCall(UUID call, AgentRunLease lease) {}

    /** A run of a new workspace, leased by its first claim. */
    private AgentRunLease leasedRun(String slug) {
        Workspace workspace =
                createWorkspace(slug, "Calls " + slug, slug + "-org", AccountType.ORG, persistUser(slug + "-owner"));
        long workspaceId = workspace.getId();
        String subject = "calls:" + UUID.randomUUID();
        return Objects.requireNonNull(transactions.execute(tx -> {
            runs.enqueue(workspaceId, AgentRunKind.REVIEW, AgentRunBand.BATCH, subject, null);
            return runs.claimSubject(workspaceId, subject, Set.of(AgentRunKind.REVIEW))
                    .orElseThrow();
        }));
    }

    private static AgentRunFence fence(AgentRunLease lease) {
        return new AgentRunFence(lease.runId(), lease.workspaceId(), lease.epoch());
    }

    private UUID open(AgentRunLease lease, int epoch, LlmPriceSnapshot price) {
        return open(lease, epoch, price, null);
    }

    private UUID open(AgentRunLease lease, int epoch, LlmPriceSnapshot price, @Nullable BigDecimal bound) {
        return Objects.requireNonNull(transactions.execute(tx -> recorder.open(new LlmUsageRecorder.OpenCall(
                lease.workspaceId(),
                lease.runId(),
                epoch,
                "PRACTICE_REVIEW",
                UsageSourceType.REVIEW_JOB,
                UUID.randomUUID(),
                epoch - 1,
                null,
                ModelKind.CHAT,
                null,
                "gpt-calls",
                price,
                bound))));
    }

    private void complete(AgentRunLease lease, UUID call, LlmUsageRecorder.@Nullable CallUsage usage) {
        transactions.executeWithoutResult(tx -> recorder.complete(call, lease.workspaceId(), usage));
    }

    private Instant failedAt(UUID call) {
        return Objects.requireNonNull(jdbc.queryForObject(
                        "SELECT failed_at FROM llm_usage_event WHERE id = ?", Timestamp.class, call))
                .toInstant();
    }

    private ModelCallFailure failure(UUID call) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT call_failure ->> 'kind', (call_failure ->> 'status')::integer FROM llm_usage_event WHERE id = ?",
                (rs, number) -> new ModelCallFailure(rs.getString(1), rs.getObject(2, Integer.class)),
                call));
    }

    private @Nullable Instant endedAt(UUID call) {
        Timestamp ended =
                jdbc.queryForObject("SELECT ended_at FROM llm_usage_event WHERE id = ?", Timestamp.class, call);
        return ended == null ? null : ended.toInstant();
    }

    private Instant occurredAt(UUID call) {
        return Objects.requireNonNull(jdbc.queryForObject(
                        "SELECT occurred_at FROM llm_usage_event WHERE id = ?", Timestamp.class, call))
                .toInstant();
    }

    private Map<String, @Nullable Object> row(UUID call) {
        return jdbc.queryForMap(
                "SELECT workspace_id, source_id, call_state, run_id, input_tokens, output_tokens, total_calls, unreported_calls, usage_provenance,"
                        + " measurement_verification, pricing_state, cost_usd, cost_bound_usd FROM llm_usage_event"
                        + " WHERE id = ?",
                call);
    }
}
