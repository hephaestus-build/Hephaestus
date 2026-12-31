package de.tum.cit.aet.hephaestus.ai.usage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.ai.catalog.LlmConnection;
import de.tum.cit.aet.hephaestus.ai.catalog.LlmConnectionRepository;
import de.tum.cit.aet.hephaestus.ai.catalog.LlmModel;
import de.tum.cit.aet.hephaestus.ai.catalog.LlmModelPrice;
import de.tum.cit.aet.hephaestus.ai.catalog.LlmModelPriceRepository;
import de.tum.cit.aet.hephaestus.ai.catalog.LlmModelRepository;
import de.tum.cit.aet.hephaestus.ai.catalog.PricingMode;
import de.tum.cit.aet.hephaestus.ai.spi.ModelKind;
import de.tum.cit.aet.hephaestus.ai.spi.UsagePricingState;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.LlmCatalogTestFixtures;
import de.tum.cit.aet.hephaestus.testconfig.ReportFilings;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/** The life of one model call's ledger row: opened before the call, measured at its end, settled at its deadline. */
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
    private WorkspaceBudgets budgets;

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void shouldKeepTheFirstFailureOfACallAndRefuseAnotherWorkspace() {
        long workspaceId = workspace("calls-first-failure");
        UUID call = open(workspaceId, PRICED);
        var first = new ModelCallFailure("upstream_status", 502);
        transactions.executeWithoutResult(tx -> recorder.complete(call, workspaceId, null, first));
        Instant firstTime = failedAt(call);

        transactions.executeWithoutResult(tx -> recorder.complete(
                call, workspaceId, LlmUsageRecorder.CallUsage.NONE, new ModelCallFailure("later", 503)));
        assertThat(failedAt(call))
                .as("a repeated completion cannot move a call's failure")
                .isEqualTo(firstTime);
        assertThat(failure(call)).isEqualTo(first);
        assertThat(row(call)).containsEntry("call_state", "ENDED").containsEntry("unreported_calls", 1);

        UUID untouched = open(workspaceId, PRICED);
        long otherWorkspace = workspace("calls-failure-other");
        transactions.executeWithoutResult(
                tx -> recorder.complete(untouched, otherWorkspace, null, new ModelCallFailure("wrong_workspace", 403)));
        assertThat(row(untouched)).containsEntry("call_state", "OPEN");
    }

    @Test
    void shouldKeepReportedUsageWhenTheProviderReturnsANonStandardStatus() {
        long workspaceId = workspace("calls-nonstandard-status");
        UUID call = open(workspaceId, PRICED);

        transactions.executeWithoutResult(tx -> recorder.complete(
                call,
                workspaceId,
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
    }

    @Test
    void shouldKeepMeasuredUsageWhenTheFirstFailureArrivesAfterCompletion() {
        long workspaceId = workspace("calls-failure-after-usage");
        UUID call = open(workspaceId, PRICED);
        complete(workspaceId, call, new LlmUsageRecorder.CallUsage(10, 2, 0, 0, 0, 0));
        var measured = row(call);
        var failure = new ModelCallFailure("stream_failed", 200);

        transactions.executeWithoutResult(tx -> recorder.complete(call, workspaceId, null, failure));
        Instant failed = failedAt(call);
        transactions.executeWithoutResult(tx -> recorder.complete(
                call, workspaceId, LlmUsageRecorder.CallUsage.NONE, new ModelCallFailure("later", 503)));

        assertThat(row(call)).containsAllEntriesOf(measured);
        assertThat(failure(call)).isEqualTo(failure);
        assertThat(failedAt(call)).isEqualTo(failed);
    }

    @Test
    void shouldKeepTheFirstFailureWhenSettledUsageArrivesLate() {
        long workspaceId = workspace("calls-failure-late");
        UUID call = open(workspaceId, PRICED);
        abandon(call);
        assertThat(endedAt(call)).as("nobody saw the call end yet").isNull();
        var failure = new ModelCallFailure("upstream_stalled", null);
        transactions.executeWithoutResult(tx -> recorder.complete(call, workspaceId, null, failure));
        Instant failed = failedAt(call);
        assertThat(row(call)).containsEntry("call_state", "SETTLED");
        Instant ended = endedAt(call);
        assertThat(ended).as("a call without usage ended too").isAfterOrEqualTo(failed);
        transactions.executeWithoutResult(tx -> recorder.complete(call, workspaceId, null, failure));
        assertThat(endedAt(call))
                .as("a repeated end of a settled call cannot move the first")
                .isEqualTo(ended);

        complete(workspaceId, call, new LlmUsageRecorder.CallUsage(10, 2, 0, 0, 0, 0));
        assertThat(endedAt(call)).as("late usage cannot move the end").isEqualTo(ended);

        assertThat(row(call))
                .containsEntry("call_state", "ENDED")
                .containsEntry("input_tokens", 10L)
                .containsEntry("output_tokens", 2L);
        assertThat(failedAt(call)).isEqualTo(failed);
        assertThat(failure(call)).isEqualTo(failure);
    }

    @Test
    void shouldWriteOneMeasuredRowWhenACallOpensAndCompletes() {
        long workspaceId = workspace("calls-measured");
        UUID call = open(workspaceId, PRICED);

        assertThat(row(call))
                .as("open before the call leaves, at zero until it ends")
                .containsEntry("call_state", "OPEN")
                .containsEntry("pricing_state", "PRICED")
                .containsEntry("measurement_verification", "UNKNOWN");
        assertThat(endedAt(call)).as("an open call has no end").isNull();

        complete(workspaceId, call, new LlmUsageRecorder.CallUsage(1_000_000, 100_000, 0, 0, 0, 0));

        Instant ended = endedAt(call);
        assertThat(ended).isAfter(occurredAt(call));
        complete(workspaceId, call, new LlmUsageRecorder.CallUsage(1, 1, 0, 0, 0, 0));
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
        long workspaceId = workspace("calls-no-usage");
        UUID call = open(workspaceId, PRICED);

        complete(workspaceId, call, null);

        assertThat(row(call))
                .containsEntry("call_state", "ENDED")
                .containsEntry("measurement_verification", "UNVERIFIABLE")
                .containsEntry("pricing_state", "UNPRICED")
                .containsEntry("unreported_calls", 1)
                .containsEntry("cost_usd", null);
        assertThat(endedAt(call)).isAfter(occurredAt(call));
    }

    @Test
    void shouldSettleOnlyTheOpenCallsAtTheirDeadline() {
        long workspaceId = workspace("calls-settle");
        UUID open = open(workspaceId, PRICED);
        UUID measured = open(workspaceId, PRICED);
        complete(workspaceId, measured, new LlmUsageRecorder.CallUsage(10, 0, 0, 0, 0, 0));

        abandon(open, measured);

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
    }

    @Test
    void shouldMeasureASettledCallAgainWhenItsAnswerArrivesAfterItsDeadline() {
        long workspaceId = workspace("calls-late");
        UUID call = open(workspaceId, PRICED);
        abandon(call);
        Instant dated = occurredAt(call);
        assertThat(row(call)).containsEntry("measurement_verification", "UNVERIFIABLE");

        complete(workspaceId, call, new LlmUsageRecorder.CallUsage(500, 50, 0, 0, 0, 0));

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
        complete(workspaceId, call, new LlmUsageRecorder.CallUsage(9_999, 0, 0, 0, 0, 0));
        assertThat(row(call)).containsEntry("input_tokens", 500L);
    }

    @ParameterizedTest
    @EnumSource(
            value = UsagePricingState.class,
            names = {"PRICED", "NO_CHARGE"})
    void shouldPriceLateUsageAtTheFrozenModeWhenItsDeadlinePassedFirst(UsagePricingState state) {
        long workspaceId = workspace(state == UsagePricingState.PRICED ? "calls-frozen-priced" : "calls-frozen-free");
        var price = new LlmPriceSnapshot(
                UsageFundingSource.WORKSPACE,
                state,
                null,
                999999L,
                new BigDecimal("2.00"),
                new BigDecimal("8.00"),
                null,
                null);
        UUID call = open(workspaceId, price, new BigDecimal("3.00"));
        UUID error = open(workspaceId, price, new BigDecimal("3.00"));
        abandon(call, error);
        complete(workspaceId, call, new LlmUsageRecorder.CallUsage(1_000_000, 100_000, 0, 0, 0, 0));
        complete(workspaceId, error, LlmUsageRecorder.CallUsage.NONE);
        assertThat(row(call)).containsEntry("pricing_state", state.name());
        assertThat((BigDecimal) row(call).get("cost_usd"))
                .isEqualByComparingTo(state == UsagePricingState.PRICED ? "2.80" : "0");
        assertThat(row(error)).containsEntry("pricing_state", state.name());
        assertThat((BigDecimal) row(error).get("cost_usd")).isZero();
    }

    @Test
    void shouldRefuseAReopenedOrResettledMeasuredCallAndAnEditedInitialPrice() {
        long workspaceId = workspace("calls-transition-guard");
        UUID call = open(workspaceId, PRICED);
        complete(workspaceId, call, LlmUsageRecorder.CallUsage.NONE);
        for (String state : new String[] {"OPEN", "SETTLED"})
            assertThatThrownBy(() -> jdbc.update("UPDATE llm_usage_event SET call_state = ? WHERE id = ?", state, call))
                    .hasMessageContaining("Illegal usage call transition");
        assertThatThrownBy(() -> jdbc.update(
                        "UPDATE llm_usage_event SET initial_pricing_state = 'NO_CHARGE' WHERE id = ?", call))
                .hasMessageContaining("A model call keeps its initial pricing state");
    }

    @Test
    void shouldPriceAnUnpricedVerifiedCallOfAnOlderMonth() {
        long workspaceId = workspace("calls-reprice-older");
        LlmConnection connection = connections.save(LlmCatalogTestFixtures.connection("calls-reprice-conn"));
        LlmModel model = models.save(LlmCatalogTestFixtures.model(connection, "calls-reprice-model", "gpt-calls"));
        LlmModelPrice price = new LlmModelPrice();
        price.setModel(model);
        price.setPricingMode(PricingMode.UNPRICED);
        price.setEffectiveFrom(Instant.now().minus(200, ChronoUnit.DAYS));
        price = prices.saveAndFlush(price);
        var unpriced = new LlmPriceSnapshot(
                UsageFundingSource.INSTANCE, UsagePricingState.UNPRICED, price.getId(), null, null, null, null, null);
        UUID call = open(workspaceId, unpriced);
        var failure = new ModelCallFailure("stream_failed", 200);
        transactions.executeWithoutResult(tx -> recorder.complete(
                call, workspaceId, new LlmUsageRecorder.CallUsage(1_000_000, 0, 0, 0, 0, 0), failure));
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
     * deadline. Each way, the call keeps the upper bound it opened with.
     */
    @Test
    void shouldKeepTheUpperBoundWhenACallEndsWithoutUsageOrItsDeadlinePasses() {
        long workspaceId = workspace("calls-bound-kept");
        UUID cut = open(workspaceId, PRICED, new BigDecimal("0.120000"));
        UUID crashed = open(workspaceId, PRICED, new BigDecimal("0.340000"));

        complete(workspaceId, cut, null);
        abandon(cut, crashed);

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
        long workspaceId = workspace("calls-bound-dropped");
        UUID call = open(workspaceId, PRICED, new BigDecimal("0.500000"));

        // The frozen price has no cache-read rate, so neither the cost nor the bound is known.
        complete(workspaceId, call, new LlmUsageRecorder.CallUsage(10, 10, 10, 0, 0, 0));

        assertThat(row(call))
                .containsEntry("measurement_verification", "VERIFIED")
                .containsEntry("pricing_state", "UNPRICED")
                .containsEntry("cost_bound_usd", null);
    }

    @Test
    void shouldCountEachOpenOrUnmeasuredCallAtItsUpperBoundAgainstTheMonthlyCap() {
        long workspaceId = workspace("calls-bound-cap");
        WorkspaceTestFixtures.inWorkspace(
                jdbc,
                workspaceId,
                boundJdbc -> boundJdbc.update(
                        "UPDATE llm_budget SET monthly_usd = 1.00, origin = NULL WHERE workspace_id = ? AND purse = 'INSTANCE'",
                        workspaceId));
        UUID unmeasured = open(workspaceId, PRICED, new BigDecimal("0.400000"));
        complete(workspaceId, unmeasured, null);
        UUID measured = open(workspaceId, PRICED, new BigDecimal("0.900000"));
        complete(workspaceId, measured, new LlmUsageRecorder.CallUsage(100_000, 0, 0, 0, 0, 0));

        assertThat(budgets.read(workspaceId).instance().spent())
                .as("the unmeasured call at its bound, the measured one at its cost")
                .isEqualByComparingTo("0.60");
        assertThat(budget.decide(workspaceId).forFunding(UsageFundingSource.INSTANCE))
                .as("a bound keeps the month verifiable, and a later call within the cap may start")
                .isEqualTo(LlmBudgetBlockReason.NONE);

        // A call at its provider holds its bound too, so the next one finds the cap reached.
        open(workspaceId, PRICED, new BigDecimal("0.400000"));

        assertThat(budgets.read(workspaceId).instance().spent()).isEqualByComparingTo("1.00");
        assertThat(budget.decide(workspaceId).forFunding(UsageFundingSource.INSTANCE))
                .isEqualTo(LlmBudgetBlockReason.EXHAUSTED);
    }

    @Test
    void shouldBlockTheCapWhenAnUnmeasuredCallHasNoUpperBound() {
        long workspaceId = workspace("calls-no-bound-cap");
        WorkspaceTestFixtures.inWorkspace(
                jdbc,
                workspaceId,
                boundJdbc -> boundJdbc.update(
                        "UPDATE llm_budget SET monthly_usd = 1.00, origin = NULL WHERE workspace_id = ? AND purse = 'INSTANCE'",
                        workspaceId));
        // Every call of a Mentor has a bound. A call of a session in the runtime can have none.
        UUID call = Objects.requireNonNull(transactions.execute(tx -> recorder.open(new LlmUsageRecorder.OpenCall(
                workspaceId,
                "RUNTIME_SESSION",
                UsageSourceType.CONVERSATION_TURN,
                UUID.randomUUID(),
                1,
                null,
                ModelKind.CHAT,
                null,
                "gpt-calls",
                PRICED,
                null,
                null,
                Instant.now().plusSeconds(300)))));
        complete(workspaceId, call, null);

        assertThat(budget.decide(workspaceId).forFunding(UsageFundingSource.INSTANCE))
                .isEqualTo(LlmBudgetBlockReason.UNPRICED_USAGE_BLOCKED);
    }

    @Test
    void shouldNeverRepriceAnUnmeasuredCallThatCountsAtItsBound() {
        long workspaceId = workspace("calls-bound-reprice");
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
        UUID call = open(workspaceId, frozen, new BigDecimal("0.250000"));
        complete(workspaceId, call, null);

        sweeper.repriceNow();

        assertThat(row(call))
                .containsEntry("measurement_verification", "UNVERIFIABLE")
                .containsEntry("pricing_state", "UNPRICED")
                .containsEntry("cost_usd", null);
        assertThat((BigDecimal) row(call).get("cost_bound_usd")).isEqualByComparingTo("0.25");
    }

    @Test
    void shouldMeasureAnInstanceDraftWithoutAWorkspace() {
        UUID call = openInstanceDraft();
        assertThat(row(call)).containsEntry("workspace_id", null).containsEntry("call_state", "OPEN");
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
        UUID call = openInstanceDraft();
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
        UUID call = openInstanceDraft();
        abandon(call);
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
        UUID call = openInstanceDraft();
        long other = workspace("instance-failure-other");
        var firstFailure = new ModelCallFailure("upstream_stalled", null);
        Boolean wrongScope = transactions.execute(tx -> recorder.complete(call, other, null, firstFailure));
        assertThat(wrongScope).isFalse();
        assertThat(jdbc.queryForObject("SELECT failed_at FROM llm_usage_event WHERE id=?", Timestamp.class, call))
                .isNull();
        abandon(call);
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
                .containsEntry("call_state", "ENDED")
                .containsEntry("input_tokens", 1_000_000L);
        assertThat((BigDecimal) row(call).get("cost_usd")).isEqualByComparingTo("2.80");
    }

    @Test
    void shouldSettleOnlyTheAbandonedDraft() {
        UUID selected = openInstanceDraft();
        UUID other = openInstanceDraft();
        abandon(selected);
        assertThat(row(selected)).containsEntry("call_state", "SETTLED");
        assertThat(row(other)).containsEntry("call_state", "OPEN");
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldRecoverOnlyExpiredRunlessProbesAndAcceptTheirLateFrozenMeasurement(boolean workspaceProbe) {
        Long workspaceId = workspaceProbe ? workspace("probe-scope") : null;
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
        Long wrongWorkspace = workspaceProbe ? null : workspace("probe-wrong-scope");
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

    /**
     * A replica that stopped during a call leaves the row open, and recovery settles it unverifiable at its bound once its deadline passed.
     */
    @Test
    void shouldSettleAnAbandonedMentorCallAfterItsDeadline() {
        long workspaceId = workspace("mentor-crash");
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
        BudgetFixtures.installation(jdbc, new BigDecimal("0.27"));
        UUID probe = openProbe(null, Instant.now().plusSeconds(60));
        transactions.executeWithoutResult(
                tx -> recorder.complete(probe, null, new LlmUsageRecorder.CallUsage(10_000, 0, 0, 0, 0, 0)));
        open(workspace("installation-control"), PRICED);
        var first = draftCall();
        var second = draftCall();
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
        BudgetFixtures.installation(jdbc, new BigDecimal("10"));
        openUnpricedProbe();
        var call = draftCall();
        transactions.executeWithoutResult(
                tx -> assertThat(recorder.openInstallation(call, recorder.lockInstallationBudget()))
                        .isEmpty());
        assertThat(jdbc.queryForList("SELECT id FROM llm_usage_event WHERE source_id=?", call.sourceId()))
                .isEmpty();
        assertThat(admin.getReport(YearMonth.now(ZoneOffset.UTC)).installation().unknown())
                .isTrue();
    }

    /** The server checks this before it opens the call. The database holds it too, as the role of the server. */
    @ParameterizedTest
    @CsvSource({
        "DRAFT_QUEUED, true",
        "DRAFTING, true",
        "DRAFT_WAITING, true",
        "ANSWERED, false",
        "SAVED, false",
        ", false"
    })
    void shouldOpenACallOnlyForAReportThatWaitsForItsDraft(@Nullable String state, boolean admitted) {
        assertThat(jdbc.queryForObject("SELECT current_user", String.class)).isEqualTo("hephaestus_app");
        var call = draftCall(state == null ? UUID.randomUUID() : report(state));
        Supplier<UUID> open = () -> Objects.requireNonNull(transactions.execute(tx -> recorder.open(call)));

        if (admitted) assertThat(row(open.get())).containsEntry("call_state", "OPEN");
        else
            assertThatThrownBy(open::get)
                    .hasStackTraceContaining("An open report call needs a report that waits for its draft");
    }

    private UUID report(String state) {
        UUID report = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO product_feedback(id,account_id,kind,message,submission_minute,created_at)
                VALUES (?,?,'BUG','Synthetic report',clock_timestamp(),clock_timestamp())
                """, report, accountId(persistUser("draft-" + report)));
        ReportFilings.in(jdbc, state, report);
        return report;
    }

    private UUID openInstanceDraft() {
        var call = draftCall();
        return Objects.requireNonNull(transactions.execute(tx -> recorder.open(call)));
    }

    private LlmUsageRecorder.OpenCall draftCall() {
        return draftCall(report("DRAFTING"));
    }

    private static LlmUsageRecorder.OpenCall draftCall(UUID report) {
        return new LlmUsageRecorder.OpenCall(
                null,
                "REPORT_DRAFT",
                UsageSourceType.PRODUCT_FEEDBACK_DRAFT,
                report,
                1,
                null,
                ModelKind.CHAT,
                null,
                "draft-model",
                PRICED,
                new BigDecimal("0.25"),
                null,
                Instant.now().plusSeconds(60));
    }

    /** The deadline of each call passes. */
    private void abandon(UUID... calls) {
        for (UUID call : calls)
            jdbc.update("UPDATE llm_usage_event SET settle_after=clock_timestamp() WHERE id=?", call);
        recorder.recoverInstanceCalls();
    }

    private long workspace(String slug) {
        return Objects.requireNonNull(
                createWorkspace(slug, "Calls " + slug, slug + "-org", AccountType.ORG, persistUser(slug + "-owner"))
                        .getId());
    }

    private UUID open(long workspaceId, LlmPriceSnapshot price) {
        return open(workspaceId, price, new BigDecimal("1.00"));
    }

    private UUID open(long workspaceId, LlmPriceSnapshot price, BigDecimal bound) {
        return Objects.requireNonNull(transactions.execute(tx -> recorder.open(new LlmUsageRecorder.OpenCall(
                workspaceId,
                UsageSourceType.MENTOR_ATTEMPT.name(),
                UsageSourceType.MENTOR_ATTEMPT,
                UUID.randomUUID(),
                1,
                null,
                ModelKind.CHAT,
                null,
                "gpt-calls",
                price,
                bound,
                null,
                Instant.now().plusSeconds(300)))));
    }

    private void complete(long workspaceId, UUID call, LlmUsageRecorder.@Nullable CallUsage usage) {
        transactions.executeWithoutResult(tx -> recorder.complete(call, workspaceId, usage));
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
                "SELECT workspace_id, source_id, call_state, input_tokens, output_tokens, total_calls, unreported_calls, usage_provenance,"
                        + " measurement_verification, pricing_state, cost_usd, cost_bound_usd FROM llm_usage_event"
                        + " WHERE id = ?",
                call);
    }
}
