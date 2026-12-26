package de.tum.cit.aet.hephaestus.aimodels.usage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.assertj.core.api.Assertions.within;

import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunBand;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunHold;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunKind;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.agentruns.spi.ModelKind;
import de.tum.cit.aet.hephaestus.agentruns.spi.UsagePricingState;
import de.tum.cit.aet.hephaestus.agentruns.usage.LlmBudgetBlockReason;
import de.tum.cit.aet.hephaestus.agentruns.usage.UsageFundingSource;
import de.tum.cit.aet.hephaestus.aimodels.catalog.CompleteLlmModelPriceRequestDTO;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmConnection;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmConnectionRepository;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmModel;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmModelPrice;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmModelPriceRepository;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmModelRepository;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmModelService;
import de.tum.cit.aet.hephaestus.aimodels.catalog.PricingMode;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJob;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobRepository;
import de.tum.cit.aet.hephaestus.reviews.job.RuntimeJobTestData;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewJobStatus;
import de.tum.cit.aet.hephaestus.testconfig.LlmCatalogTestFixtures;
import de.tum.cit.aet.hephaestus.testconfig.ReviewJobFixtures;
import de.tum.cit.aet.hephaestus.testconfig.Unique;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import io.micrometer.core.instrument.MeterRegistry;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

@Tag("integration")
class LlmUsageLedgerIntegrationTest extends AbstractWorkspaceIntegrationTest {

    @Autowired
    private LlmUsageRecorder recorder;

    @Autowired
    private AgentRuns agentRuns;

    @Autowired
    private LlmUsageEventRepository usageRepository;

    @Autowired
    private LlmBudgetService budgetService;

    @Autowired
    private WorkspaceRepository workspaceRepository;

    @Autowired
    private MeterRegistry meterRegistry;

    @Autowired
    private TransactionTemplate transactionTemplate;

    @Autowired
    private ReviewJobRepository jobRepository;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private LlmConnectionRepository llmConnectionRepository;

    @Autowired
    private LlmModelRepository llmModelRepository;

    @Autowired
    private LlmModelPriceRepository priceRepository;

    @Autowired
    private LlmUsageRepricer repricer;

    @Autowired
    private LlmUsageService llmUsageService;

    @Autowired
    private LlmUsageAdminService llmUsageAdminService;

    @Autowired
    private LlmModelService models;

    private Workspace setupWorkspace(String slug) {
        User owner = persistUser(slug + "-owner");
        return createWorkspace(slug, "Usage " + slug, slug + "-org", AccountType.ORG, owner);
    }

    private Sample sample(
            String jobType,
            UsageSourceType sourceType,
            UUID sourceId,
            int sourceAttempt,
            String model,
            long inputTokens,
            long outputTokens,
            LlmPriceSnapshot price) {
        return new Sample(
                null,
                jobType,
                sourceType,
                sourceId,
                sourceAttempt,
                model,
                inputTokens,
                outputTokens,
                0,
                0,
                0,
                0,
                1,
                price,
                UsageProvenance.RUNNER,
                MeasurementVerification.VERIFIED,
                Instant.now());
    }

    private Sample agentSample(UUID sourceId, int sourceAttempt, long inputTokens, LlmPriceSnapshot price) {
        return sample(
                "PRACTICE_REVIEW", UsageSourceType.REVIEW_JOB, sourceId, sourceAttempt, "gpt-5", inputTokens, 0, price);
    }

    private Sample agentSample(
            UUID sourceId,
            int sourceAttempt,
            long inputTokens,
            LlmPriceSnapshot price,
            MeasurementVerification verification) {
        return new Sample(
                null,
                "PRACTICE_REVIEW",
                UsageSourceType.REVIEW_JOB,
                sourceId,
                sourceAttempt,
                "gpt-5",
                inputTokens,
                0,
                0,
                0,
                0,
                0,
                1,
                price,
                UsageProvenance.RUNNER,
                verification,
                Instant.now());
    }

    /** What a test asks the ledger to hold for one call. */
    private record Sample(
            @Nullable UUID reviewId,
            String jobType,
            UsageSourceType sourceType,
            UUID sourceId,
            int sourceAttempt,
            String model,
            long inputTokens,
            long outputTokens,
            long cacheReadTokens,
            long cacheWriteTokens,
            long reasoningTokens,
            long searchUnits,
            int totalCalls,
            LlmPriceSnapshot price,
            UsageProvenance provenance,
            MeasurementVerification measurementVerification,
            Instant occurredAt) {}

    /**
     * Writes the sample as the proxy writes one call: opened under a run's claim, then measured. An unverifiable
     * sample ends without reported usage; a positive one then keeps the tokens a history row would hold.
     */
    private void record(Long workspaceId, Sample sample) {
        UUID call = Objects.requireNonNull(transactionTemplate.execute(status -> {
            var run = agentRuns.enqueue(
                    workspaceId, AgentRunKind.REVIEW, AgentRunBand.BATCH, "ledger:" + UUID.randomUUID(), null);
            return recorder.open(new LlmUsageRecorder.OpenCall(
                    workspaceId,
                    run.id(),
                    1,
                    sample.jobType(),
                    sample.sourceType(),
                    sample.sourceId(),
                    sample.sourceAttempt(),
                    sample.reviewId(),
                    ModelKind.CHAT,
                    null,
                    sample.model(),
                    sample.price(),
                    null));
        }));
        boolean verified = sample.measurementVerification() == MeasurementVerification.VERIFIED;
        transactionTemplate.executeWithoutResult(status -> recorder.complete(
                call,
                workspaceId,
                verified
                        ? new LlmUsageRecorder.CallUsage(
                                sample.inputTokens(),
                                sample.outputTokens(),
                                sample.cacheReadTokens(),
                                sample.cacheWriteTokens(),
                                sample.reasoningTokens(),
                                sample.searchUnits())
                        : null));
        if (!verified)
            jdbc.update(
                    "UPDATE llm_usage_event SET input_tokens = ?, output_tokens = ?, search_units = ? WHERE id = ?",
                    sample.inputTokens(),
                    sample.outputTokens(),
                    sample.searchUnits(),
                    call);
    }

    /**
     * Production never reads the ledger row by row — every caller goes through one of the aggregates
     * — so this read lives here rather than as a finder on the repository.
     */
    private List<LlmUsageEvent> eventsOf(Workspace workspace) {
        return usageRepository.findAllById(jdbc.query(
                "SELECT id FROM llm_usage_event WHERE workspace_id = ?",
                (row, _) -> row.getObject("id", UUID.class),
                workspace.getId()));
    }

    private LlmPriceSnapshot pricedInstance(String perMInput, String perMOutput) {
        return new LlmPriceSnapshot(
                UsageFundingSource.INSTANCE,
                UsagePricingState.PRICED,
                42L,
                null,
                new BigDecimal(perMInput),
                new BigDecimal(perMOutput),
                BigDecimal.ZERO,
                BigDecimal.ZERO);
    }

    /**
     * Give the workspace a PRACTICE_REVIEW binding funded by {@code fundingSource} — submission
     * resolves it first, because the cap that applies is the one belonging to whoever pays for it.
     */
    private LlmModel instanceModel(String slug) {
        LlmConnection connection = llmConnectionRepository.save(LlmCatalogTestFixtures.connection(Unique.slug(slug)));
        return llmModelRepository.save(LlmCatalogTestFixtures.model(connection, slug + "-model", "gpt-ledger"));
    }

    private ReviewJob queuedJob(Workspace workspace, Instant availableAt, @Nullable AgentRunHold hold) {
        ReviewJob job = new ReviewJob();
        RuntimeJobTestData.initialize(job, workspace.getId());

        ReviewJobFixtures.withStatus(job, ReviewJobStatus.QUEUED);
        job.setConfigSnapshot(new ObjectMapper().createObjectNode());
        job.prePersist();
        ReviewJob saved = jobRepository.saveAndFlush(RuntimeJobTestData.persistParent(jdbc, job));
        // The run offers the job no earlier than this.
        jdbc.update("UPDATE agent_run SET available_at=? WHERE id=?", Timestamp.from(availableAt), saved.getRunId());
        if (hold != null) RuntimeJobTestData.hold(jdbc, saved, hold);
        return jobRepository.findById(saved.getId()).orElseThrow();
    }

    @Test
    void shouldRecoverTheBudgetWhenThePriceFromTheTenthIsCompletedAfterARiseOnTheTwentieth() {
        var workspace = setupWorkspace("ledger-price-history");
        workspace.chooseInstanceLlmBudget(BigDecimal.TEN);
        workspaceRepository.saveAndFlush(workspace);
        var model = instanceModel("ledger-price-history");
        var month = YearMonth.now(ZoneOffset.UTC);
        var rise = month.atDay(20).atStartOfDay(ZoneOffset.UTC).toInstant();
        var old = new LlmModelPrice();
        old.setModel(model);
        old.setPricingMode(PricingMode.PRICED);
        old.setPer1mInputUsd(BigDecimal.ONE);
        old.setPer1mOutputUsd(BigDecimal.TEN);
        old.setEffectiveFrom(month.atDay(1).atStartOfDay(ZoneOffset.UTC).toInstant());
        old.setEffectiveTo(rise);
        priceRepository.saveAndFlush(old);
        var current = new LlmModelPrice();
        current.setModel(model);
        current.setPricingMode(PricingMode.PRICED);
        current.setPer1mInputUsd(new BigDecimal("3"));
        current.setPer1mOutputUsd(new BigDecimal("12"));
        current.setPer1mCacheReadUsd(new BigDecimal("2"));
        current.setEffectiveFrom(rise);
        priceRepository.saveAndFlush(current);
        recordCachedCall(
                workspace, old, month.atDay(10).atStartOfDay(ZoneOffset.UTC).toInstant());
        recordCachedCall(workspace, current, rise);
        var bystanders = setupWorkspace("ledger-price-bystander");
        var incomplete = new LlmModelPrice();
        incomplete.setModel(instanceModel("ledger-price-bystander"));
        incomplete.setPricingMode(PricingMode.PRICED);
        incomplete.setPer1mInputUsd(BigDecimal.ONE);
        incomplete.setPer1mOutputUsd(BigDecimal.TEN);
        incomplete.setEffectiveFrom(rise);
        priceRepository.saveAndFlush(incomplete);
        recordCachedCall(bystanders, incomplete, rise);
        assertThat(budgetService.decide(workspace.getId()).instanceFunded())
                .isEqualTo(LlmBudgetBlockReason.UNPRICED_USAGE_BLOCKED);
        assertThat(budgetService.headroom(workspace.getId()).instanceSpentUsd()).isEqualByComparingTo("5");

        models.completePrice(
                model.getId(), old.getId(), new CompleteLlmModelPriceRequestDTO(new BigDecimal("0.5"), null));

        assertThat(priceRepository.findById(old.getId()).orElseThrow().getEffectiveTo())
                .isEqualTo(rise);
        assertThat(Objects.requireNonNull(models.currentPrice(model.getId())).getId())
                .isEqualTo(current.getId());
        assertThat(eventsOf(workspace))
                .extracting(LlmUsageEvent::getAppliedPriceId, LlmUsageEvent::getCostUsd)
                .containsExactlyInAnyOrder(
                        tuple(old.getId(), new BigDecimal("1.500000")),
                        tuple(current.getId(), new BigDecimal("5.000000")));
        assertThat(budgetService.decide(workspace.getId()).instanceFunded()).isEqualTo(LlmBudgetBlockReason.NONE);
        assertThat(budgetService.headroom(workspace.getId()).instanceSpentUsd()).isEqualByComparingTo("6.50");
        assertThat(eventsOf(bystanders)).singleElement().satisfies(call -> {
            assertThat(call.getPricingState()).isEqualTo(UsagePricingState.UNPRICED);
            assertThat(call.getCostUsd()).isNull();
        });
    }

    private void recordCachedCall(Workspace workspace, LlmModelPrice price, Instant at) {
        UUID source = UUID.randomUUID();
        record(
                workspace.getId(),
                new Sample(
                        null,
                        "PRACTICE_REVIEW",
                        UsageSourceType.REVIEW_JOB,
                        source,
                        1,
                        "gpt-ledger",
                        1_000_000,
                        0,
                        1_000_000,
                        0,
                        0,
                        0,
                        1,
                        LlmAdmissionService.instanceSnapshot(price),
                        UsageProvenance.PROXY,
                        MeasurementVerification.VERIFIED,
                        at));
        jdbc.update(
                "UPDATE llm_usage_event SET occurred_at = ?, started_at = ? WHERE workspace_id = ? AND source_id = ?",
                Timestamp.from(at),
                Timestamp.from(at),
                workspace.getId(),
                source);
    }

    @Test
    void recordAppendsOneLedgerRowUsingTheAdmissionPriceSnapshot() {
        Workspace workspace = setupWorkspace("ledger-instance-priced");
        workspace.chooseInstanceLlmBudget(new BigDecimal("100.00"));
        workspaceRepository.save(workspace);
        UUID sourceId = UUID.randomUUID();

        record(
                workspace.getId(),
                sample(
                        "PRACTICE_REVIEW",
                        UsageSourceType.REVIEW_JOB,
                        sourceId,
                        2,
                        "gpt-5",
                        1_000_000,
                        1_000_000,
                        pricedInstance("3.00", "9.00")));

        var events = eventsOf(workspace);
        assertThat(events).hasSize(1);
        var event = events.getFirst();
        assertThat(event.getSourceId()).isEqualTo(sourceId);
        assertThat(event.getSourceType()).isEqualTo(UsageSourceType.REVIEW_JOB);
        assertThat(event.getSourceAttempt()).isEqualTo(2);
        assertThat(event.getCostUsd()).isEqualByComparingTo("12.00");
        assertThat(event.getPricingState()).isEqualTo(UsagePricingState.PRICED);
        assertThat(event.getFundingSource()).isEqualTo(UsageFundingSource.INSTANCE);
        assertThat(event.getAppliedPriceId()).isEqualTo(42L);
        assertThat(budgetService.headroom(workspace.getId()).instanceSpentUsd()).isEqualByComparingTo("12.00");
    }

    @Test
    void shouldPersistReviewIdentitySeparatelyFromTheRuntimeSourceAndPreserveUsageFields() {
        var workspace = setupWorkspace("ledger-review-identity");
        var job = queuedJob(workspace, Instant.now(), null);
        assertThat(job.getReviewId()).isNotEqualTo(job.getId());
        record(
                workspace.getId(),
                new Sample(
                        job.getReviewId(),
                        "PRACTICE_REVIEW",
                        UsageSourceType.REVIEW_JOB,
                        job.getId(),
                        7,
                        "gpt-ledger",
                        1234,
                        3456,
                        56,
                        78,
                        444,
                        0,
                        2,
                        pricedInstance("3.00", "9.00"),
                        UsageProvenance.PROXY,
                        MeasurementVerification.VERIFIED,
                        Instant.now()));
        var event = eventsOf(workspace).getFirst();
        assertThat(event.getReviewId()).isEqualTo(job.getReviewId());
        assertThat(event.getSourceId()).isEqualTo(job.getId());
        assertThat(event.getSourceAttempt()).isEqualTo(7);
        assertThat(event.getInputTokens()).isEqualTo(1234);
        assertThat(event.getOutputTokens()).isEqualTo(3456);
        assertThat(event.getCacheReadTokens()).isEqualTo(56);
        assertThat(event.getCacheWriteTokens()).isEqualTo(78);
        assertThat(event.getReasoningTokens()).isEqualTo(444);
        assertThat(event.getSearchUnits()).isZero();
        assertThat(event.getUnreportedCalls()).isZero();
        assertThat(event.getTotalCalls()).isEqualTo(1);
        assertThat(event.getUsageProvenance()).isEqualTo(UsageProvenance.PROXY);
    }

    @Test
    void noChargeAdmissionIsRecordedAsZeroCostAndNeverAlerts() {
        Workspace workspace = setupWorkspace("ledger-instance-free");
        workspace.chooseInstanceLlmBudget(new BigDecimal("50.00"));
        workspaceRepository.save(workspace);
        double before = meterRegistry.counter("llm.budget.exhausted").count();
        LlmPriceSnapshot noCharge = new LlmPriceSnapshot(
                UsageFundingSource.INSTANCE, UsagePricingState.NO_CHARGE, 43L, null, null, null, null, null);

        record(
                workspace.getId(),
                sample(
                        "CONVERSATION_TURN",
                        UsageSourceType.CONVERSATION_TURN,
                        UUID.randomUUID(),
                        0,
                        "local-model",
                        1000,
                        200,
                        noCharge));

        var event = eventsOf(workspace).getFirst();
        assertThat(event.getPricingState()).isEqualTo(UsagePricingState.NO_CHARGE);
        assertThat(event.getCostUsd()).isEqualByComparingTo("0");
        assertThat(budgetService.headroom(workspace.getId()).instanceSpentUsd()).isEqualByComparingTo("0");
        assertThat(budgetService.decide(workspace.getId()).blocks(UsageFundingSource.INSTANCE))
                .isFalse();
        assertThat(meterRegistry.counter("llm.budget.exhausted").count()).isEqualTo(before);
    }

    @Test
    void workspaceFundedSpendNeverCountsTowardTheInstanceBudget() {
        Workspace workspace = setupWorkspace("ledger-byo");
        workspace.chooseInstanceLlmBudget(new BigDecimal("1.00"));
        workspaceRepository.save(workspace);
        LlmPriceSnapshot workspacePrice = new LlmPriceSnapshot(
                UsageFundingSource.WORKSPACE,
                UsagePricingState.PRICED,
                null,
                84L,
                new BigDecimal("100.00"),
                new BigDecimal("100.00"),
                BigDecimal.ZERO,
                BigDecimal.ZERO);

        record(
                workspace.getId(),
                sample(
                        "CONVERSATION_TURN",
                        UsageSourceType.CONVERSATION_TURN,
                        UUID.randomUUID(),
                        0,
                        "byo-model",
                        1_000_000,
                        1_000_000,
                        workspacePrice));

        var event = eventsOf(workspace).getFirst();
        assertThat(event.getCostUsd()).isEqualByComparingTo("200.00");
        assertThat(event.getFundingSource()).isEqualTo(UsageFundingSource.WORKSPACE);
        assertThat(event.getAppliedWorkspaceModelId()).isEqualTo(84L);
        assertThat(budgetService.headroom(workspace.getId()).instanceSpentUsd()).isEqualByComparingTo("0");
        assertThat(budgetService.decide(workspace.getId()).blocks(UsageFundingSource.INSTANCE))
                .isFalse();
    }

    @Test
    void shouldWriteOneRowForEachCallOfAnAttempt() {
        Workspace workspace = setupWorkspace("ledger-calls");
        UUID sourceId = UUID.randomUUID();
        LlmPriceSnapshot price = pricedInstance("1.00", "0.00");

        record(workspace.getId(), agentSample(sourceId, 0, 1000, price));
        record(workspace.getId(), agentSample(sourceId, 0, 1000, price));
        record(workspace.getId(), agentSample(sourceId, 1, 1000, price));

        assertThat(eventsOf(workspace))
                .extracting(LlmUsageEvent::getSourceAttempt, LlmUsageEvent::getTotalCalls)
                .containsExactlyInAnyOrder(tuple(0, 1), tuple(0, 1), tuple(1, 1));
    }

    /** Only measured cost can trigger the alert. An open call's upper bound does not count as spend. */
    @Test
    void crossingTheBudgetOnMeasuredSpendFiresTheExhaustedCounterWhileAnOpenCallHoldsABoundAboveTheCap() {
        Workspace workspace = setupWorkspace("ledger-cross-bound");
        workspace.chooseInstanceLlmBudget(new BigDecimal("1.50"));
        workspaceRepository.save(workspace);
        LlmPriceSnapshot price = pricedInstance("1000.00", "0.00"); // $1.00 per 1000 input tokens
        transactionTemplate.executeWithoutResult(status -> {
            var run = agentRuns.enqueue(
                    workspace.getId(), AgentRunKind.REVIEW, AgentRunBand.BATCH, "ledger:" + UUID.randomUUID(), null);
            recorder.open(new LlmUsageRecorder.OpenCall(
                    workspace.getId(),
                    run.id(),
                    1,
                    "PRACTICE_REVIEW",
                    UsageSourceType.REVIEW_JOB,
                    UUID.randomUUID(),
                    0,
                    null,
                    ModelKind.CHAT,
                    null,
                    "gpt-5",
                    price,
                    new BigDecimal("5.00")));
        });
        double before = meterRegistry.counter("llm.budget.exhausted").count();

        record(workspace.getId(), agentSample(UUID.randomUUID(), 0, 1000, price));
        assertThat(meterRegistry.counter("llm.budget.exhausted").count()).isEqualTo(before);
        record(workspace.getId(), agentSample(UUID.randomUUID(), 0, 1000, price));
        record(workspace.getId(), agentSample(UUID.randomUUID(), 0, 1000, price));

        assertThat(meterRegistry.counter("llm.budget.exhausted").count()).isEqualTo(before + 1);
    }

    @Test
    void crossingTheBudgetFiresTheExhaustedCounterOnce() {
        Workspace workspace = setupWorkspace("ledger-cross");
        workspace.chooseInstanceLlmBudget(new BigDecimal("1.50"));
        workspaceRepository.save(workspace);
        LlmPriceSnapshot price = pricedInstance("1000.00", "0.00"); // $1.00 per 1000 input tokens
        double before = meterRegistry.counter("llm.budget.exhausted").count();

        record(workspace.getId(), agentSample(UUID.randomUUID(), 0, 1000, price));
        record(workspace.getId(), agentSample(UUID.randomUUID(), 0, 1000, price));
        record(workspace.getId(), agentSample(UUID.randomUUID(), 0, 1000, price));

        assertThat(meterRegistry.counter("llm.budget.exhausted").count()).isEqualTo(before + 1);
        assertThat(budgetService.decide(workspace.getId()).forFunding(UsageFundingSource.INSTANCE))
                .isEqualTo(LlmBudgetBlockReason.EXHAUSTED);
    }

    @Test
    void submitIsBlockedForAnExhaustedWorkspace() {
        Workspace workspace = setupWorkspace("ledger-block");
        workspace.chooseInstanceLlmBudget(new BigDecimal("0.50"));
        workspaceRepository.save(workspace);
        LlmPriceSnapshot price = pricedInstance("500.00", "0.00"); // $0.50 per 1000 input tokens
        record(workspace.getId(), agentSample(UUID.randomUUID(), 0, 1000, price));

        var decision = budgetService.decide(workspace.getId()).forFunding(UsageFundingSource.INSTANCE);

        assertThat(decision).isEqualTo(LlmBudgetBlockReason.EXHAUSTED);
    }

    /** Work funded by the workspace can still be queued when the instance-funded allowance is exhausted. */
    @Test
    void submitIsNotBlockedByTheInstanceCapWhenPracticeReviewRunsOnTheWorkspacesOwnProvider() {
        Workspace workspace = setupWorkspace("ledger-block-byo-open");
        workspace.chooseInstanceLlmBudget(new BigDecimal("0.50")); // host cap already reached
        workspaceRepository.save(workspace);
        record(workspace.getId(), agentSample(UUID.randomUUID(), 0, 1000, pricedInstance("500.00", "0.00")));

        var decision = budgetService.decide(workspace.getId()).forFunding(UsageFundingSource.WORKSPACE);

        assertThat(decision).isEqualTo(LlmBudgetBlockReason.NONE);
    }

    @Test
    void submitIsBlockedByTheWorkspacesOwnCapForOwnProviderPracticeReview() {
        Workspace workspace = setupWorkspace("ledger-block-byo");
        workspace.chooseOwnProviderLlmBudget(BigDecimal.ZERO); // an immediate pause switch
        workspaceRepository.save(workspace);

        var decision = budgetService.decide(workspace.getId()).forFunding(UsageFundingSource.WORKSPACE);

        assertThat(decision).isEqualTo(LlmBudgetBlockReason.EXHAUSTED);
    }

    @Test
    void theWorkspacesOwnCapNeverPausesSharedModelPracticeReview() {
        Workspace workspace = setupWorkspace("ledger-byo-cap-instance-work");
        workspace.chooseOwnProviderLlmBudget(BigDecimal.ZERO);
        workspaceRepository.save(workspace);

        var decision = budgetService.decide(workspace.getId()).forFunding(UsageFundingSource.INSTANCE);

        assertThat(decision).isEqualTo(LlmBudgetBlockReason.NONE);
    }

    /**
     * The workspace's own cap is measured against PRICED own-provider rows only, and its unverifiable
     * signal comes exclusively from unpriced OWN-PROVIDER rows — an unpriced shared model is the
     * host's blind spot and must never pause the workspace's own work.
     */
    @Test
    void theWorkspacesOwnCapReadsOnlyOwnProviderLedgerRows() {
        Workspace workspace = setupWorkspace("ledger-byo-reads");
        workspace.chooseOwnProviderLlmBudget(new BigDecimal("100.00"));
        workspace.chooseInstanceLlmBudget(new BigDecimal("100.00"));
        workspaceRepository.save(workspace);
        // An unpriced INSTANCE-funded event: it makes the host's month unverifiable, nothing more.
        record(
                workspace.getId(),
                agentSample(
                        UUID.randomUUID(),
                        0,
                        1000,
                        pricedInstance("3.00", "9.00"),
                        MeasurementVerification.UNVERIFIABLE));

        LlmBudgetDecision decision = budgetService.decide(workspace.getId());

        assertThat(decision.instanceFunded()).isEqualTo(LlmBudgetBlockReason.UNPRICED_USAGE_BLOCKED);
        assertThat(decision.workspaceFunded()).isEqualTo(LlmBudgetBlockReason.NONE);
    }

    @Test
    void unverifiableUsageRetainsAdmissionProvenanceWithoutInventingACost() {
        Workspace workspace = setupWorkspace("ledger-uncosted");
        double uncostedBefore = meterRegistry.counter("llm.usage.uncosted").count();

        record(
                workspace.getId(),
                agentSample(
                        UUID.randomUUID(), 3, 0, pricedInstance("3.00", "9.00"), MeasurementVerification.UNVERIFIABLE));

        var event = eventsOf(workspace).getFirst();
        assertThat(event.getCostUsd()).isNull();
        assertThat(event.getPricingState()).isEqualTo(UsagePricingState.UNPRICED);
        assertThat(event.getSourceAttempt()).isEqualTo(3);
        assertThat(event.getAppliedPriceId()).isEqualTo(42L);
        assertThat(meterRegistry.counter("llm.usage.uncosted").count()).isEqualTo(uncostedBefore + 1);
    }

    /**
     * Raising a cap takes effect on the next poll rather than up to an hour later. Its precision is
     * the point — it must not fast-forward a crash-retry backoff, which is a different kind of future
     * {@code available_at} entirely.
     */
    @Nested
    @DisplayName("Raising a cap releases the jobs it held")
    class BudgetHoldRelease {

        @Test
        @DisplayName("raising the workspace's own cap releases its budget-held jobs immediately")
        void updatingTheOwnProviderCapReleasesBudgetHolds() {
            Workspace workspace = setupWorkspace("hold-byo");
            Instant heldUntil = Instant.now().plus(Duration.ofHours(1));
            ReviewJob held = queuedJob(workspace, heldUntil, AgentRunHold.BUDGET);

            llmUsageService.updateOwnProviderBudget(workspace.getId(), new BigDecimal("50.00"));

            ReviewJob reloaded = jobRepository.findById(held.getId()).orElseThrow();
            assertThat(RuntimeJobTestData.hold(jdbc, reloaded)).isNull();
            assertThat(RuntimeJobTestData.availableAt(jdbc, reloaded)).isBefore(heldUntil);
            assertThat(reloaded.getStatus()).isEqualTo(ReviewJobStatus.QUEUED);
        }

        @Test
        @DisplayName("raising the instance cap releases that workspace's budget-held jobs too")
        void updatingTheInstanceCapReleasesBudgetHolds() {
            Workspace workspace = setupWorkspace("hold-instance");
            Instant heldUntil = Instant.now().plus(Duration.ofHours(1));
            ReviewJob held = queuedJob(workspace, heldUntil, AgentRunHold.BUDGET);

            llmUsageAdminService.updateBudget(
                    workspace.getWorkspaceSlug(), new UpdateLlmBudgetRequestDTO(new BigDecimal("50.00"), null));

            ReviewJob reloaded = jobRepository.findById(held.getId()).orElseThrow();
            assertThat(RuntimeJobTestData.hold(jdbc, reloaded)).isNull();
            assertThat(RuntimeJobTestData.availableAt(jdbc, reloaded)).isBefore(heldUntil);
        }

        @Test
        @DisplayName("a crash-retry backoff is never fast-forwarded by a cap change")
        void aCrashRetryBackoffIsNeverFastForwardedByACapChange() {
            // A QUEUED job with a future available_at and NO hold reason is backing off from a failed
            // attempt. Releasing it would send a crash-looping job straight back at a failing upstream.
            Workspace workspace = setupWorkspace("hold-retry-backoff");
            Instant backoffUntil = Instant.now().plus(Duration.ofHours(1));
            ReviewJob backingOff = queuedJob(workspace, backoffUntil, null);

            llmUsageService.updateOwnProviderBudget(workspace.getId(), new BigDecimal("50.00"));

            ReviewJob reloaded = jobRepository.findById(backingOff.getId()).orElseThrow();
            assertThat(RuntimeJobTestData.availableAt(jdbc, reloaded))
                    .isCloseTo(backoffUntil, within(1, ChronoUnit.MILLIS));
            assertThat(RuntimeJobTestData.hold(jdbc, reloaded)).isNull();
        }

        @Test
        @DisplayName("only QUEUED jobs are released — a running job is never rewound")
        void aRunningJobIsNeverReleased() {
            Workspace workspace = setupWorkspace("hold-running");
            Instant availableAt = Instant.now().plus(Duration.ofHours(1));
            ReviewJob running = queuedJob(workspace, availableAt, AgentRunHold.BUDGET);
            ReviewJobFixtures.withStatus(running, ReviewJobStatus.RUNNING);
            RuntimeJobTestData.save(transactionTemplate, jdbc, jobRepository, running);

            llmUsageService.updateOwnProviderBudget(workspace.getId(), new BigDecimal("50.00"));

            ReviewJob reloaded = jobRepository.findById(running.getId()).orElseThrow();
            assertThat(RuntimeJobTestData.availableAt(jdbc, reloaded))
                    .isCloseTo(availableAt, within(1, ChronoUnit.MILLIS));
            assertThat(RuntimeJobTestData.hold(jdbc, reloaded))
                    .as("the claim ended the hold")
                    .isNull();
        }

        @Test
        @DisplayName("the release is scoped to one workspace — another tenant's holds are untouched")
        void anotherWorkspacesHoldsAreUntouched() {
            Workspace mine = setupWorkspace("hold-mine");
            Workspace theirs = setupWorkspace("hold-theirs");
            Instant heldUntil = Instant.now().plus(Duration.ofHours(1));
            ReviewJob otherTenantJob = queuedJob(theirs, heldUntil, AgentRunHold.BUDGET);

            llmUsageService.updateOwnProviderBudget(mine.getId(), new BigDecimal("50.00"));

            ReviewJob reloaded = jobRepository.findById(otherTenantJob.getId()).orElseThrow();
            assertThat(RuntimeJobTestData.availableAt(jdbc, reloaded))
                    .isCloseTo(heldUntil, within(1, ChronoUnit.MILLIS));
            assertThat(RuntimeJobTestData.hold(jdbc, reloaded)).isEqualTo(AgentRunHold.BUDGET.name());
        }

        @Test
        @DisplayName("choosing no limit releases holds as well — no limit can pause nothing")
        void clearingTheOwnProviderCapAlsoReleasesHolds() {
            Workspace workspace = setupWorkspace("hold-clear");
            workspace.chooseOwnProviderLlmBudget(BigDecimal.ZERO);
            workspaceRepository.save(workspace);
            ReviewJob held = queuedJob(workspace, Instant.now().plus(Duration.ofHours(1)), AgentRunHold.BUDGET);

            llmUsageService.updateOwnProviderBudget(workspace.getId(), null);

            assertThat(RuntimeJobTestData.hold(
                            jdbc, jobRepository.findById(held.getId()).orElseThrow()))
                    .isNull();
            assertThat(workspaceRepository
                            .findById(workspace.getId())
                            .orElseThrow()
                            .getMonthlyByoLlmBudgetUsd())
                    .isNull();
        }
    }

    /**
     * The one UPDATE the ledger allows, against the real table.
     *
     * <p>Its eight assignments are bound out of a single {@link LlmPriceSnapshot} by accessor name, and
     * only a live database can say that each name reached the column it was meant for: a pair swapped
     * between two same-typed rates costs money and is invisible to a mock. Each rate below is therefore a
     * different number.
     */
    @Nested
    @DisplayName("Applying a resolved price to an unpriced row")
    class ApplyResolvedPrice {

        private UnpricedLedgerRow projection(LlmUsageEvent row) {
            return new UnpricedLedgerRow(
                    row.getId(),
                    row.getWorkspaceId(),
                    row.getModel(),
                    row.getFundingSource(),
                    row.getInputTokens(),
                    row.getOutputTokens(),
                    row.getCacheReadTokens(),
                    row.getCacheWriteTokens(),
                    row.getSearchUnits(),
                    row.getAppliedPriceId(),
                    row.getAppliedWorkspaceModelId(),
                    row.getMeasurementVerification(),
                    UsagePricingState.UNPRICED,
                    null,
                    null,
                    null,
                    null);
        }

        private LlmUsageEvent unpricedRow(String slug) {
            Workspace workspace = setupWorkspace(slug);
            record(
                    workspace.getId(),
                    agentSample(
                            UUID.randomUUID(),
                            1,
                            1_000_000,
                            new LlmPriceSnapshot(
                                    UsageFundingSource.INSTANCE,
                                    UsagePricingState.PRICED,
                                    42L,
                                    null,
                                    null,
                                    new BigDecimal("9.00"),
                                    BigDecimal.ZERO,
                                    BigDecimal.ZERO)));
            LlmUsageEvent row = eventsOf(workspace).getFirst();
            assertThat(row.getPricingState()).isEqualTo(UsagePricingState.UNPRICED);
            return row;
        }

        private int reprice(UUID eventId, BigDecimal costUsd, LlmPriceSnapshot price) {
            return reprice(eventId, costUsd, price, measured(reload(eventId), 0));
        }

        private int reprice(UUID eventId, BigDecimal costUsd, LlmPriceSnapshot price, UnpricedLedgerRow priced) {
            Integer updated = transactionTemplate.execute(
                    status -> usageRepository.applyResolvedPrice(eventId, costUsd, price, priced));
            return updated == null ? 0 : updated;
        }

        /** The row as the repricing pass read it, with {@code extraInput} tokens it no longer holds. */
        private UnpricedLedgerRow measured(LlmUsageEvent row, long extraInput) {
            return new UnpricedLedgerRow(
                    row.getId(),
                    row.getWorkspaceId(),
                    row.getModel(),
                    row.getFundingSource(),
                    row.getInputTokens() + extraInput,
                    row.getOutputTokens(),
                    row.getCacheReadTokens(),
                    row.getCacheWriteTokens(),
                    row.getSearchUnits(),
                    row.getAppliedPriceId(),
                    row.getAppliedWorkspaceModelId(),
                    row.getMeasurementVerification(),
                    UsagePricingState.UNPRICED,
                    null,
                    null,
                    null,
                    null);
        }

        @Test
        void shouldLeaveARowForTheNextPassWhenALateCallRemeasuredItAfterThePassReadIt() {
            LlmUsageEvent row = unpricedRow("reprice-stale-tokens");
            LlmPriceSnapshot price = new LlmPriceSnapshot(
                    UsageFundingSource.INSTANCE,
                    UsagePricingState.PRICED,
                    42L,
                    null,
                    new BigDecimal("1.00"),
                    new BigDecimal("9.00"),
                    BigDecimal.ZERO,
                    BigDecimal.ZERO);

            assertThat(reprice(row.getId(), new BigDecimal("1.000000"), price, measured(row, 5)))
                    .isZero();

            LlmUsageEvent unchanged = reload(row.getId());
            assertThat(unchanged.getPricingState()).isEqualTo(UsagePricingState.UNPRICED);
            assertThat(unchanged.getCostUsd()).isNull();
        }

        private LlmUsageEvent reload(UUID eventId) {
            return usageRepository.findById(eventId).orElseThrow();
        }

        /** A verified reranking row, unpriced when it was recorded, whose catalogue price is now PRICED. */
        private LlmUsageEvent rerankingRow(Workspace workspace, ReviewJob job, long inputTokens, long searchUnits) {
            LlmModelPrice price = new LlmModelPrice();
            price.setModel(instanceModel(workspace.getWorkspaceSlug()));
            price.setPricingMode(PricingMode.UNPRICED);
            price.setEffectiveFrom(Instant.now().minusSeconds(60));
            price = priceRepository.saveAndFlush(price);
            record(workspace.getId(), rerankingSample(job, price.getId(), inputTokens, searchUnits, 1));
            price.setPricingMode(PricingMode.PRICED);
            price.setPer1mInputUsd(new BigDecimal("3.00"));
            price.setPer1mOutputUsd(new BigDecimal("9.00"));
            priceRepository.saveAndFlush(price);
            return eventsOf(workspace).getFirst();
        }

        /** The attempt's reranking measurement, frozen at the unpriced snapshot it was recorded with. */
        private Sample rerankingSample(ReviewJob job, long priceId, long inputTokens, long searchUnits, int calls) {
            return new Sample(
                    null,
                    "PRACTICE_REVIEW",
                    UsageSourceType.PRACTICE_SCRIPT_RERANKING,
                    job.getId(),
                    job.getAttempt(),
                    "gpt-ledger",
                    inputTokens,
                    0,
                    0,
                    0,
                    0,
                    searchUnits,
                    calls,
                    new LlmPriceSnapshot(
                            UsageFundingSource.INSTANCE,
                            UsagePricingState.UNPRICED,
                            priceId,
                            null,
                            null,
                            null,
                            null,
                            null),
                    UsageProvenance.PROXY,
                    MeasurementVerification.VERIFIED,
                    Instant.now());
        }

        private List<UnpricedLedgerRow> workList() {
            return usageRepository.findUnpriced(PageRequest.of(0, LlmUsageRepricingSweeper.MAX_ROWS_PER_PASS));
        }

        @Test
        void shouldPriceTheReadTokenMeasurementWhenNoLateCallChangedIt() {
            Workspace workspace = setupWorkspace("reprice-search-units-control");
            ReviewJob job = queuedJob(workspace, Instant.now(), null);
            RuntimeJobTestData.passAttempt(jdbc, job);
            LlmUsageEvent row = rerankingRow(workspace, job, 1_000_000, 0);
            UnpricedLedgerRow read = workList().stream()
                    .filter(candidate -> candidate.id().equals(row.getId()))
                    .findFirst()
                    .orElseThrow();

            assertThat(repricer.reprice(read)).isEqualTo(LlmUsageRepricer.ResultOutcome.REPRICED);

            LlmUsageEvent repriced = reload(row.getId());
            assertThat(repriced.getPricingState()).isEqualTo(UsagePricingState.PRICED);
            assertThat(repriced.getCostUsd()).isEqualByComparingTo("3.00");
            assertThat(repriced.getSearchUnits()).isZero();
        }

        @Test
        void shouldNeverPriceAMeasurementOfSearchUnitsWithoutTokens() {
            Workspace workspace = setupWorkspace("reprice-search-units-only");
            ReviewJob job = queuedJob(workspace, Instant.now(), null);
            RuntimeJobTestData.passAttempt(jdbc, job);
            LlmUsageEvent row = rerankingRow(workspace, job, 0, 5);
            UnpricedLedgerRow read = projection(row);

            assertThat(workList()).extracting(UnpricedLedgerRow::id).doesNotContain(row.getId());
            assertThat(repricer.reprice(read)).isEqualTo(LlmUsageRepricer.ResultOutcome.NO_TOKEN_EVIDENCE);
            assertThat(reprice(
                            row.getId(),
                            new BigDecimal("1.000000"),
                            new LlmPriceSnapshot(
                                    UsageFundingSource.INSTANCE,
                                    UsagePricingState.PRICED,
                                    row.getAppliedPriceId(),
                                    null,
                                    new BigDecimal("3.00"),
                                    new BigDecimal("9.00"),
                                    null,
                                    null),
                            read))
                    .as("the update itself refuses a row without tokens, also with an exact read")
                    .isZero();

            LlmUsageEvent unchanged = reload(row.getId());
            assertThat(unchanged.getPricingState()).isEqualTo(UsagePricingState.UNPRICED);
            assertThat(unchanged.getCostUsd()).isNull();
            assertThat(unchanged.getSearchUnits()).isEqualTo(5);
        }

        @Test
        @DisplayName("every part of the resolved price lands in its own column")
        void theResolvedPriceIsWrittenColumnForColumn() {
            LlmUsageEvent row = unpricedRow("reprice-columns");

            int updated = reprice(
                    row.getId(),
                    new BigDecimal("1.234567"),
                    new LlmPriceSnapshot(
                            UsageFundingSource.INSTANCE,
                            UsagePricingState.PRICED,
                            42L,
                            84L,
                            new BigDecimal("1.11"),
                            new BigDecimal("2.22"),
                            new BigDecimal("3.33"),
                            new BigDecimal("4.44")));

            assertThat(updated).isEqualTo(1);
            LlmUsageEvent repriced = reload(row.getId());
            assertThat(repriced.getPricingState()).isEqualTo(UsagePricingState.PRICED);
            assertThat(repriced.getCostUsd()).isEqualByComparingTo("1.234567");
            assertThat(repriced.getAppliedPriceId()).isEqualTo(42L);
            assertThat(repriced.getAppliedWorkspaceModelId()).isEqualTo(84L);
            assertThat(repriced.getAppliedPer1mInputUsd()).isEqualByComparingTo("1.11");
            assertThat(repriced.getAppliedPer1mOutputUsd()).isEqualByComparingTo("2.22");
            assertThat(repriced.getAppliedPer1mCacheReadUsd()).isEqualByComparingTo("3.33");
            assertThat(repriced.getAppliedPer1mCacheWriteUsd()).isEqualByComparingTo("4.44");
            // The measurement was never in question, and the purse that paid is not repriceable.
            assertThat(repriced.getInputTokens()).isEqualTo(1_000_000L);
            assertThat(repriced.getFundingSource()).isEqualTo(UsageFundingSource.INSTANCE);
        }

        @Test
        @DisplayName("a free model settles as a real zero, with no rate invented and none left behind")
        void aNoChargePriceStoresZeroAndClearsEveryRate() {
            LlmUsageEvent row = unpricedRow("reprice-no-charge");

            int updated = reprice(
                    row.getId(),
                    BigDecimal.ZERO,
                    new LlmPriceSnapshot(
                            UsageFundingSource.INSTANCE,
                            UsagePricingState.NO_CHARGE,
                            null,
                            null,
                            null,
                            null,
                            null,
                            null));

            assertThat(updated).isEqualTo(1);
            LlmUsageEvent settled = reload(row.getId());
            assertThat(settled.getPricingState()).isEqualTo(UsagePricingState.NO_CHARGE);
            assertThat(settled.getCostUsd()).isEqualByComparingTo("0");
            // The provenance the admission guessed at is gone, not left pointing at a price nobody applied.
            assertThat(settled.getAppliedPriceId()).isNull();
            assertThat(settled.getAppliedPer1mInputUsd()).isNull();
            assertThat(settled.getAppliedPer1mOutputUsd()).isNull();
        }

        @Test
        @DisplayName("an unverified positive measurement is neither selected nor repriced")
        void shouldNeitherSelectNorRepriceWhenPositiveMeasurementIsUnverified() {
            Workspace workspace = setupWorkspace("reprice-unverified-positive");
            UUID sourceId = UUID.randomUUID();
            var sample = agentSample(
                    sourceId, 1, 1_000_000, pricedInstance("3.00", "9.00"), MeasurementVerification.UNVERIFIABLE);
            record(workspace.getId(), sample);
            LlmUsageEvent row = eventsOf(workspace).getFirst();

            assertThat(row.getSourceId()).isEqualTo(sourceId);
            assertThat(row.getSourceType()).isEqualTo(UsageSourceType.REVIEW_JOB);
            assertThat(row.getSourceAttempt()).isEqualTo(1);
            assertThat(row.getFundingSource()).isEqualTo(UsageFundingSource.INSTANCE);
            assertThat(row.getInputTokens()).isEqualTo(1_000_000L);
            assertThat(row.getMeasurementVerification()).isEqualTo(MeasurementVerification.UNVERIFIABLE);
            assertThat(row.getPricingState()).isEqualTo(UsagePricingState.UNPRICED);
            assertThat(row.getCostUsd()).isNull();
            assertThat(row.getAppliedPriceId()).isEqualTo(42L);
            assertThat(row.getAppliedPer1mInputUsd()).isEqualByComparingTo("3.00");
            assertThat(row.getAppliedPer1mOutputUsd()).isEqualByComparingTo("9.00");

            List<UnpricedLedgerRow> worklist =
                    usageRepository.findUnpriced(PageRequest.of(0, LlmUsageRepricingSweeper.MAX_ROWS_PER_PASS));
            int updated = reprice(
                    row.getId(),
                    new BigDecimal("1.110000"),
                    new LlmPriceSnapshot(
                            UsageFundingSource.INSTANCE,
                            UsagePricingState.PRICED,
                            42L,
                            84L,
                            new BigDecimal("1.11"),
                            new BigDecimal("2.22"),
                            new BigDecimal("3.33"),
                            new BigDecimal("4.44")));
            LlmUsageEvent after = reload(row.getId());

            SoftAssertions.assertSoftly(softly -> {
                softly.assertThat(worklist)
                        .as("repricing worklist")
                        .extracting(UnpricedLedgerRow::id)
                        .doesNotContain(row.getId());
                softly.assertThat(updated).as("atomic repricing update count").isZero();
                softly.assertThat(after.getPricingState()).isEqualTo(UsagePricingState.UNPRICED);
                softly.assertThat(after.getCostUsd()).isNull();
            });
        }

        @ParameterizedTest(name = "historical UNKNOWN, priced={0}")
        @ValueSource(booleans = {false, true})
        void shouldPreserveHistoricalCostAndBudgetBasisWhenVerificationIsUnknown(boolean priced) {
            Workspace workspace = setupWorkspace("reprice-historical-unknown-" + priced);
            workspace.chooseInstanceLlmBudget(new BigDecimal("100.00"));
            workspaceRepository.saveAndFlush(workspace);
            UUID sourceId = UUID.randomUUID();
            LlmPriceSnapshot admitted = new LlmPriceSnapshot(
                    UsageFundingSource.INSTANCE,
                    UsagePricingState.PRICED,
                    42L,
                    null,
                    priced ? new BigDecimal("3.00") : null,
                    new BigDecimal("9.00"),
                    BigDecimal.ZERO,
                    BigDecimal.ZERO);
            var sample = agentSample(sourceId, 2, 1_000_000, admitted);
            record(workspace.getId(), sample);
            LlmUsageEvent original = eventsOf(workspace).getFirst();
            assertThat(original.getMeasurementVerification()).isEqualTo(MeasurementVerification.VERIFIED);
            transactionTemplate.executeWithoutResult(status -> assertThat(jdbc.update(
                            "UPDATE llm_usage_event SET measurement_verification = 'UNKNOWN' WHERE id = ?",
                            original.getId()))
                    .isEqualTo(1));
            LlmUsageEvent historical = reload(original.getId());
            assertThat(historical.getMeasurementVerification()).isEqualTo(MeasurementVerification.UNKNOWN);

            List<UnpricedLedgerRow> worklist =
                    usageRepository.findUnpriced(PageRequest.of(0, LlmUsageRepricingSweeper.MAX_ROWS_PER_PASS));
            int updated = reprice(
                    original.getId(),
                    new BigDecimal("1.110000"),
                    new LlmPriceSnapshot(
                            UsageFundingSource.INSTANCE,
                            UsagePricingState.PRICED,
                            43L,
                            84L,
                            new BigDecimal("1.11"),
                            new BigDecimal("2.22"),
                            new BigDecimal("3.33"),
                            new BigDecimal("4.44")));
            LlmUsageEvent after = reload(original.getId());
            var headroom = budgetService.headroom(workspace.getId());

            SoftAssertions.assertSoftly(softly -> {
                softly.assertThat(worklist).extracting(UnpricedLedgerRow::id).doesNotContain(original.getId());
                softly.assertThat(updated).isZero();
                softly.assertThat(after.getMeasurementVerification()).isEqualTo(MeasurementVerification.UNKNOWN);
                softly.assertThat(after.getPricingState()).isEqualTo(original.getPricingState());
                softly.assertThat(after.getCostUsd()).isEqualTo(original.getCostUsd());
                softly.assertThat(after.getInputTokens()).isEqualTo(1_000_000L);
                softly.assertThat(after.getOutputTokens()).isZero();
                softly.assertThat(after.getCacheReadTokens()).isZero();
                softly.assertThat(after.getCacheWriteTokens()).isZero();
                softly.assertThat(after.getAppliedPriceId()).isEqualTo(42L);
                softly.assertThat(after.getAppliedWorkspaceModelId()).isNull();
                softly.assertThat(after.getAppliedPer1mInputUsd()).isEqualTo(original.getAppliedPer1mInputUsd());
                softly.assertThat(after.getAppliedPer1mOutputUsd()).isEqualByComparingTo("9.00");
                softly.assertThat(after.getAppliedPer1mCacheReadUsd()).isEqualByComparingTo("0");
                softly.assertThat(after.getAppliedPer1mCacheWriteUsd()).isEqualByComparingTo("0");
                softly.assertThat(after.getUsageProvenance()).isEqualTo(original.getUsageProvenance());
                softly.assertThat(after.getSourceId()).isEqualTo(sourceId);
                softly.assertThat(after.getSourceAttempt()).isEqualTo(2);
                softly.assertThat(after.getFundingSource()).isEqualTo(UsageFundingSource.INSTANCE);
                softly.assertThat(after.getOccurredAt()).isEqualTo(original.getOccurredAt());
                softly.assertThat(headroom.instanceSpentUsd()).isEqualByComparingTo(priced ? "3.00" : "0");
                softly.assertThat(headroom.instanceHasUnpricedSpend()).isEqualTo(!priced);
                softly.assertThat(headroom.decide().instanceFunded())
                        .isEqualTo(priced ? LlmBudgetBlockReason.NONE : LlmBudgetBlockReason.UNPRICED_USAGE_BLOCKED);
                softly.assertThat(headroom.decide().workspaceFunded()).isEqualTo(LlmBudgetBlockReason.NONE);
            });
        }

        @Test
        @DisplayName("a row with no measured token is never selected or settled, even at a free model")
        void aRowWithNoTokenEvidenceStaysUnknown() {
            Workspace workspace = setupWorkspace("reprice-no-evidence");
            Instant occurredAt = Instant.now();
            record(
                    workspace.getId(),
                    new Sample(
                            null,
                            "PRACTICE_REVIEW",
                            UsageSourceType.REVIEW_JOB,
                            UUID.randomUUID(),
                            0,
                            "gpt-5",
                            0,
                            0,
                            0,
                            0,
                            0,
                            0,
                            2,
                            pricedInstance("3.00", "9.00"),
                            UsageProvenance.NONE,
                            MeasurementVerification.UNVERIFIABLE,
                            occurredAt));
            LlmUsageEvent unmeasured = eventsOf(workspace).getFirst();
            LlmUsageEvent measured = unpricedRow("reprice-measured-beside");

            int updated = reprice(
                    unmeasured.getId(),
                    BigDecimal.ZERO,
                    new LlmPriceSnapshot(
                            UsageFundingSource.INSTANCE,
                            UsagePricingState.NO_CHARGE,
                            null,
                            null,
                            null,
                            null,
                            null,
                            null));

            assertThat(updated).isZero();
            LlmUsageEvent stillUnknown = reload(unmeasured.getId());
            assertThat(stillUnknown.getPricingState()).isEqualTo(UsagePricingState.UNPRICED);
            assertThat(stillUnknown.getCostUsd()).isNull();
            assertThat(stillUnknown.getAppliedPriceId()).isEqualTo(42L);
            assertThat(usageRepository.findUnpriced(PageRequest.of(0, LlmUsageRepricingSweeper.MAX_ROWS_PER_PASS)))
                    .extracting(UnpricedLedgerRow::id)
                    .contains(measured.getId())
                    .doesNotContain(unmeasured.getId());
        }

        @Test
        @DisplayName("a row that is no longer unpriced is left exactly as it was")
        void theUnpricedFenceHoldsAgainstASecondApplication() {
            LlmUsageEvent row = unpricedRow("reprice-fence");
            LlmPriceSnapshot resolved = new LlmPriceSnapshot(
                    UsageFundingSource.INSTANCE,
                    UsagePricingState.PRICED,
                    42L,
                    null,
                    new BigDecimal("1.11"),
                    null,
                    null,
                    null);
            assertThat(reprice(row.getId(), new BigDecimal("1.234567"), resolved))
                    .isEqualTo(1);

            // What a second pod, or a later sweep, would try: the amount somebody was charged is frozen.
            int again = reprice(row.getId(), new BigDecimal("99.999999"), resolved);

            assertThat(again).isZero();
            assertThat(reload(row.getId()).getCostUsd()).isEqualByComparingTo("1.234567");
        }
    }
}
