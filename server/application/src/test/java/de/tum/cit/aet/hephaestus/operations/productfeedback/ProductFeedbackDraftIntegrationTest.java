package de.tum.cit.aet.hephaestus.operations.productfeedback;

import static de.tum.cit.aet.hephaestus.operations.health.metrics.ProductFeedbackMetrics.STEPS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;

import de.tum.cit.aet.hephaestus.accounts.account.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.account.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.ai.models.LlmConnectionRepository;
import de.tum.cit.aet.hephaestus.ai.models.LlmModel;
import de.tum.cit.aet.hephaestus.ai.models.LlmModelPrice;
import de.tum.cit.aet.hephaestus.ai.models.LlmModelPriceRepository;
import de.tum.cit.aet.hephaestus.ai.models.LlmModelRepository;
import de.tum.cit.aet.hephaestus.ai.models.PricingMode;
import de.tum.cit.aet.hephaestus.ai.usage.BudgetFixtures;
import de.tum.cit.aet.hephaestus.ai.usage.metrics.AgentMetrics;
import de.tum.cit.aet.hephaestus.ai.usage.productfeedback.DraftCallFixture;
import de.tum.cit.aet.hephaestus.ai.usage.productfeedback.ReportDraftRuns;
import de.tum.cit.aet.hephaestus.ai.usage.productfeedback.drafting.ProductFeedbackDrafts.Subject;
import de.tum.cit.aet.hephaestus.operations.productfeedback.FeedbackDTOs.FeedbackRequestDTO;
import de.tum.cit.aet.hephaestus.operations.productfeedback.adapter.ReportDeletion;
import de.tum.cit.aet.hephaestus.platform.runtime.RuntimeClient;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.LlmCatalogTestFixtures;
import de.tum.cit.aet.hephaestus.testconfig.MeetingTransactions;
import de.tum.cit.aet.hephaestus.testconfig.MeetingTransactions.Tx;
import de.tum.cit.aet.hephaestus.testconfig.ScheduledLocks;
import de.tum.cit.aet.hephaestus.testconfig.SharedTestDoubles;
import de.tum.cit.aet.hephaestus.testconfig.UnboundEntryPoint;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.AopTestUtils;
import org.springframework.transaction.support.TransactionTemplate;

class ProductFeedbackDraftIntegrationTest extends AbstractProductFeedbackFilingIntegrationTest {
    private static final String PRIVATE_REPOSITORY = "acme/feedback-private";
    private static final String ANSWER = "{\"disposition\":\"ISSUE\"}";

    @Autowired
    private FeedbackService feedbackService;

    @Autowired
    private ReportDraftRuns runs;

    @Autowired
    private RuntimeClient runtime;

    @Autowired
    private ProductFeedbackDestinationRepository destinationRows;

    @Autowired
    private ProductFeedbackFilingRepository filings;

    @Autowired
    private LlmConnectionRepository connections;

    @Autowired
    private LlmModelRepository models;

    @Autowired
    private LlmModelPriceRepository prices;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private MeterRegistry meters;

    @Autowired
    private MeetingTransactions meetings;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate fixtureRows;

    @Autowired
    private MyReportsService reports;

    @Autowired
    private ProductFeedbackRepository feedbackRows;

    @Autowired
    private ReportDeletion deletion;

    @Autowired
    private TransactionTemplate transactions;

    private LlmModel model;
    private @Nullable String previousPublic;
    private @Nullable String previousPrivate;
    private @Nullable Long previousModel;
    private boolean previousPaused;
    private int previousDailyLimit;
    private final List<UUID> reportsCreated = new ArrayList<>();

    @BeforeEach
    void setUp() {
        feedbackService = fixtureSql.asCaller(feedbackService);
        runs = fixtureSql.asCaller(runs);
        destinationRows = fixtureSql.asCaller(destinationRows);
        filings = fixtureSql.asCaller(filings);
        models = fixtureSql.asCaller(models);
        accounts = fixtureSql.asCaller(accounts);
        reports = fixtureSql.asCaller(reports);
        feedbackRows = fixtureSql.asCaller(feedbackRows);
        transactions = fixtureSql.asCaller(transactions);
        reset(runtime);
        BudgetFixtures.installation(jdbc, null);
        var connection = connections.save(LlmCatalogTestFixtures.connection("draft-" + System.nanoTime()));
        model = models.save(LlmCatalogTestFixtures.model(connection, "draft-" + System.nanoTime(), "draft-upstream"));
        // A model without a price serves no call.
        var price = new LlmModelPrice();
        price.setModel(model);
        price.setPricingMode(PricingMode.PRICED);
        price.setPer1mInputUsd(new BigDecimal("2"));
        price.setPer1mOutputUsd(new BigDecimal("8"));
        price.setEffectiveFrom(Instant.now());
        prices.save(price);
        ProductFeedbackDestination destination = destination();
        previousPublic = destination.getPublicRepository();
        previousPrivate = destination.getPrivateRepository();
        previousModel = destination.getLlmModelId();
        previousPaused = destination.isPaused();
        previousDailyLimit = destination.getDailyDraftLimit();
        destination.setPublicRepository(null);
        destination.setPrivateRepository(PRIVATE_REPOSITORY, null);
        destination.setLlmModelId(model.getId());
        destination.setPaused(false);
        destination.setDailyDraftLimit(50);
        destinationRows.save(destination);
    }

    @AfterEach
    void tearDown() {
        transactions.executeWithoutResult(status -> deletion.selected(reportsCreated));
        BudgetFixtures.installation(jdbc, null);
        ProductFeedbackDestination destination = destination();
        destination.setPublicRepository(previousPublic);
        destination.setPrivateRepository(previousPrivate, null);
        destination.setLlmModelId(previousModel);
        destination.setPaused(previousPaused);
        destination.setDailyDraftLimit(previousDailyLimit);
        destinationRows.save(destination);
    }

    @UnboundEntryPoint
    @Test
    void shouldSettleADraftOfAReporterWhoBelongsToNoWorkspace() {
        UUID report = report();
        var started = Instant.now();
        assertThat(mine(report).draftDeadline())
                .isBetween(started.plus(DraftingService.EXPIRY).minusSeconds(5), started.plus(DraftingService.EXPIRY));
        var stored = filings.findById(report).orElseThrow();
        verify(runtime)
                .startText(
                        eq(subject(report).key()),
                        eq(DraftPrompt.SYSTEM),
                        contains("The list jumps"),
                        eq(Objects.requireNonNull(DraftingService.deadline(stored))));

        var draft = call(report);
        UUID call = draft.open();
        assertThat(filings.findById(report).orElseThrow().getState()).isEqualTo(FilingState.DRAFTING);
        // The runtime repeats a request whose reply was lost.
        assertThat(draft.open()).isEqualTo(call);
        assertThat(draft.send(call).path("state").asString()).isEqualTo("send");
        assertThat(draft.send(call).path("state").asString()).isEqualTo("reconcile");
        draft.complete(call);
        draft.complete(call);
        runs.ended(subject(report).key(), ANSWER, null);
        runs.ended(subject(report).key(), "Another answer", null);

        assertThat(usage(call))
                .containsEntry("workspace_id", null)
                .containsEntry("review_id", null)
                .containsEntry("source_type", "PRODUCT_FEEDBACK_DRAFT")
                .containsEntry("source_id", report)
                .containsEntry("applied_instance_model_id", model.getId())
                .containsEntry("call_state", "ENDED")
                .containsEntry("input_tokens", 10L)
                .containsEntry("output_tokens", 2L);
        var filing = filings.findById(report).orElseThrow();
        assertThat(filing.getState()).isEqualTo(FilingState.ANSWERED);
        assertThat(filing.getAnswer()).isEqualTo(ANSWER);
        assertThat(filing.getInputTokens()).isEqualTo(10);
        assertThat(filing.getOutputTokens()).isEqualTo(2);
        assertThat(mine(report).draftDeadline()).isNull();
        verify(runtime, atLeastOnce()).eraseText(subject(report).key());
    }

    @Test
    void shouldTakeNoCallForAnotherGenerationOrAnotherLease() {
        UUID report = report();
        var stale = new DraftCallFixture(runs, new Subject(report, 2));
        assertThatThrownBy(stale::open).hasMessage("denied");
        assertThatThrownBy(() -> new DraftCallFixture(runs, new Subject(UUID.randomUUID(), 1)).open())
                .hasMessage("denied");
        var draft = call(report);
        UUID call = draft.open();
        UUID foreign = call(report()).open();
        assertThatThrownBy(() -> draft.send(foreign)).hasMessage("denied");
        assertThatThrownBy(() -> draft.complete(foreign)).hasMessage("denied");
        assertThat(draft.send(call).path("state").asString()).isEqualTo("send");
        assertThat(filings.findById(report).orElseThrow().getState()).isEqualTo(FilingState.DRAFTING);
    }

    @ParameterizedTest
    @EnumSource(
            value = FilingState.class,
            mode = EnumSource.Mode.EXCLUDE,
            names = {"DRAFT_QUEUED", "DRAFTING", "DRAFT_WAITING"})
    void shouldOpenNoCallForAReportThatNoLongerWaitsForItsDraft(FilingState state) {
        UUID report = report();
        fixtureRows.update("UPDATE product_feedback_filing SET state=? WHERE feedback_id=?", state.name(), report);

        assertThatThrownBy(() -> call(report).open()).hasMessage("denied");

        assertThat(calls(report)).isZero();
        assertThat(filings.findById(report).orElseThrow().getState()).isEqualTo(state);
    }

    @UnboundEntryPoint
    @Test
    void shouldWithholdThePromptAndTheQuotaForAReportWithoutDisclosure() {
        UUID report = report();
        UUID unstarted = report();
        fixtureRows.update(
                "UPDATE product_feedback_filing SET file_disclosed=false WHERE feedback_id IN (?,?)",
                report,
                unstarted);
        reset(runtime);

        runs.start(new ReportDraftRuns.Start(subject(unstarted)));
        assertThatThrownBy(() -> call(report).open()).hasMessage("denied");

        verify(runtime, never()).startText(anyString(), anyString(), anyString(), any());
        for (UUID withheld : List.of(report, unstarted)) {
            var filing = filings.findById(withheld).orElseThrow();
            assertThat(filing.getState()).isEqualTo(FilingState.ANSWERED);
            assertThat(filing.getDraftAdmittedAt()).isNull();
            assertThat(calls(withheld)).isZero();
        }
    }

    @Test
    void shouldWaitForRoomInTheModelsPoolAndSayThatItWaits() {
        fixtureRows.update("UPDATE llm_call_pool SET max_concurrent_calls=1 WHERE id=?", model.getCallPoolId());
        UUID first = report();
        UUID second = report();
        UUID call = call(first).open();

        for (int i = 0; i < 2; i++) {
            assertThat(call(second).reserve().path("state").asString()).isEqualTo("waiting");
            assertThat(mine(second).waitingForModel()).isTrue();
        }
        assertThat(filings.findById(second).orElseThrow().getDraftAdmittedAt()).isNull();
        assertThat(calls(second)).isZero();

        call(first).send(call);
        call(first).complete(call);
        assertThat(call(second).open()).isNotNull();
        assertThat(mine(second).waitingForModel()).isFalse();
    }

    @Test
    void shouldAskAgainAfterALostAnswerAndKeepItsCharge() {
        UUID report = report();
        var draft = call(report);
        UUID lost = draft.open();
        draft.send(lost);
        assertThatThrownBy(() -> draft.again().open()).hasMessage("outOfOrder");
        draft.lose(lost);

        UUID next = draft.again().open();

        assertThat(next).isNotEqualTo(lost);
        assertThat(usage(lost)).containsEntry("call_state", "OPEN");
        draft.again().send(next);
        draft.again().complete(next);
        assertThat(filings.findById(report).orElseThrow().getInputTokens()).isEqualTo(10);
    }

    @UnboundEntryPoint
    @ParameterizedTest
    @CsvSource({
        "BUDGET_REACHED, budget_blocked",
        "MODEL_UNBOUND, model_unavailable",
        "UNCERTAIN, model_unavailable",
        "TIME_LIMIT, deadline",
        "ANSWER_TOO_LONG, model_failed",
        "INVALID_ANSWER, model_failed"
    })
    void shouldRouteWithoutADraftAndCountWhyTheRunFailed(String reason, String outcome) {
        UUID report = report();
        var counter = drafts(outcome);
        double before = counter.count();

        runs.ended(subject(report).key(), null, reason);

        assertThat(counter.count()).isEqualTo(before + 1);
        var filing = filings.findById(report).orElseThrow();
        assertThat(filing.getState()).isEqualTo(FilingState.ANSWERED);
        assertThat(filing.getAnswer()).isNull();
        verify(runtime, atLeastOnce()).eraseText(subject(report).key());
    }

    @UnboundEntryPoint
    @Test
    void shouldKeepNoLateAnswerOfAWithdrawnDraft() {
        UUID report = report();
        fixtureRows.update("UPDATE product_feedback_filing SET state='STOPPED' WHERE feedback_id=?", report);

        runs.ended(subject(report).key(), "A late draft", null);

        var filing = filings.findById(report).orElseThrow();
        assertThat(filing.getState()).isEqualTo(FilingState.STOPPED);
        assertThat(filing.getAnswer()).isNull();
        verify(runtime, atLeastOnce()).eraseText(subject(report).key());
    }

    @UnboundEntryPoint
    @Test
    void shouldRouteAReportWhoseRunNeverAnswered() {
        UUID report = report();
        UUID current = report();
        fixtureRows.update(
                "UPDATE product_feedback_filing SET drafting_started_at=drafting_started_at-interval '11 minutes'"
                        + " WHERE feedback_id=?",
                report);
        var counter = drafts("deadline");
        double before = counter.count();

        ScheduledLocks.free(jdbc, ReportDraftRuns.class, "expire");
        runs.expire();
        ScheduledLocks.free(jdbc, ReportDraftRuns.class, "expire");
        runs.expire();

        assertThat(counter.count()).isEqualTo(before + 1);
        assertThat(filings.findById(report).orElseThrow().getState()).isEqualTo(FilingState.ANSWERED);
        assertThat(filings.findById(current).orElseThrow().getState()).isEqualTo(FilingState.DRAFT_QUEUED);
        verify(runtime, atLeastOnce()).eraseText(subject(report).key());
        verify(runtime, never()).eraseText(subject(current).key());
    }

    @Test
    void shouldReserveTheDailyAllowanceAndRecordAQuotaRefusal() {
        UUID first = report();
        UUID second = report();
        var destination = destination();
        destination.setDailyDraftLimit(1);
        destinationRows.save(destination);
        var quota = drafts("quota_exhausted");
        double before = quota.count();

        assertThat(call(first).open()).isNotNull();
        assertThatThrownBy(() -> call(second).open()).hasMessage("denied");

        assertThat(filings.findById(first).orElseThrow().getDraftAdmittedAt()).isNotNull();
        assertThat(quota.count()).isEqualTo(before + 1);
        var filing = filings.findById(second).orElseThrow();
        assertThat(filing.getState()).isEqualTo(FilingState.ANSWERED);
        assertThat(filing.getAnswer()).isNull();
        assertThat(filing.getDraftAdmittedAt()).isNull();
        assertThat(calls(second)).isZero();
    }

    @Test
    void shouldKeepTheDailyAllowanceWhenTheInstallationBudgetRefuses() {
        BudgetFixtures.installation(jdbc, new BigDecimal("0.000001"));
        UUID report = report();
        var blocked = meters.counter(AgentMetrics.LLM_BUDGET_BLOCKED, "surface", "model_call", "cap", "installation");
        double before = blocked.count();

        assertThatThrownBy(() -> call(report).open()).hasMessage("budget");

        assertThat(blocked.count()).isEqualTo(before + 1);

        assertThat(filings.findById(report).orElseThrow().getDraftAdmittedAt()).isNull();
        assertThat(calls(report)).isZero();
    }

    @Test
    void shouldNotSendACallAfterTheOperatorDisabledTheModel() {
        UUID report = report();
        UUID call = call(report).open();
        model.setEnabled(false);
        models.save(model);

        assertThatThrownBy(() -> call(report).send(call)).hasMessage("unbound");

        assertThat(usage(call)).containsEntry("dispatched_at", null);
    }

    @UnboundEntryPoint
    @ParameterizedTest
    @ValueSource(strings = {"conflict", "gone"})
    void shouldAcceptARepeatedStart(String reason) {
        UUID report = report();
        doReturn(SharedTestDoubles.runtimeRefusal(reason))
                .when(runtime)
                .startText(anyString(), anyString(), anyString(), any());

        listeners().start(new ReportDraftRuns.Start(subject(report)));

        assertThat(filings.findById(report).orElseThrow().getState()).isEqualTo(FilingState.DRAFT_QUEUED);
    }

    @UnboundEntryPoint
    @Test
    void shouldRepeatAStartOrAnEraseThatTheRuntimeDidNotConfirm() {
        UUID report = report();
        doReturn(SharedTestDoubles.runtimeRefusal("invalid"))
                .when(runtime)
                .startText(anyString(), anyString(), anyString(), any());
        doReturn(SharedTestDoubles.runtimeState("running")).when(runtime).eraseText(anyString());

        // The listeners run on another thread; their own object throws to the caller.
        ReportDraftRuns listeners = listeners();
        assertThatThrownBy(() -> listeners.start(new ReportDraftRuns.Start(subject(report))))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("The runtime refused a request for a report draft.");
        assertThatThrownBy(() -> listeners.erase(new ReportDraftRuns.Erase(subject(report))))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("The runtime has not confirmed the erase of a report draft.");
    }

    @Test
    void shouldEraseTheRunAndSettleItsCallWhenTheReportIsErased() {
        UUID report = report();
        UUID call = call(report).open();

        transactions.executeWithoutResult(status -> deletion.selected(List.of(report)));

        verify(runtime).eraseText(subject(report).key());
        assertThat(usage(call)).containsEntry("call_state", "SETTLED").doesNotContainEntry("source_id", report);
        assertThatThrownBy(() -> call(report).send(call)).hasMessage("denied");
    }

    @UnboundEntryPoint
    @ParameterizedTest
    @CsvSource({"reserve, true", "reserve, false", "end, true", "end, false"})
    void shouldSerializeTheCallAndTheEndWithReportDeletion(String operation, boolean deleteFirst) {
        UUID report = report();
        Supplier<Boolean> write = operation.equals("reserve")
                ? () -> call(report).openIfCurrent().isPresent()
                // One transaction: after its commit, the waiting deletion can remove the report.
                : () -> Boolean.TRUE.equals(transactions.execute(status -> {
                    runs.ended(subject(report).key(), ANSWER, null);
                    // The end of a run whose report is gone changes nothing. After the commit the erasure can win.
                    return filings.existsById(report);
                }));
        Supplier<Boolean> erase =
                () -> Boolean.TRUE.equals(transactions.execute(status -> deletion.selected(List.of(report)) == 1));

        var met = deleteFirst
                ? meetings.meet(Tx.stopping(erase, "ORDER BY feedback_id FOR UPDATE"), Tx.running(write))
                : meetings.meet(Tx.stopping(write, "for no key update"), Tx.running(erase));

        // In one assertion, so a failure also shows whether each of them found the report.
        assertThat(met).isEqualTo(new MeetingTransactions.Outcome<>(true, true, !deleteFirst));
        assertThat(filings.findById(report)).isEmpty();
        assertThat(calls(report)).isZero();
        verify(runtime, atLeastOnce()).eraseText(subject(report).key());
    }

    private ReportDraftRuns listeners() {
        return fixtureSql.asCaller(AopTestUtils.<ReportDraftRuns>getUltimateTargetObject(runs));
    }

    private static Subject subject(UUID report) {
        return new Subject(report, 1);
    }

    private DraftCallFixture call(UUID report) {
        return new DraftCallFixture(runs, subject(report));
    }

    private Counter drafts(String outcome) {
        return meters.counter(STEPS, "step", "draft", "outcome", outcome);
    }

    private Map<String, @Nullable Object> usage(UUID call) {
        return fixtureRows.queryForMap("SELECT * FROM llm_usage_event WHERE workspace_id IS NULL AND id = ?", call);
    }

    private long calls(UUID report) {
        return Objects.requireNonNull(fixtureRows.queryForObject(
                "SELECT count(*) FROM llm_usage_event WHERE workspace_id IS NULL AND source_id = ?",
                Long.class,
                report));
    }

    // The report as its reporter reads it in Your reports.
    private FilingDTOs.MyProductFeedbackDTO mine(UUID id) {
        long account =
                Objects.requireNonNull(feedbackRows.findById(id).orElseThrow().getAccountId());
        return reports.mine(account, false).stream()
                .filter(report -> report.id().equals(id))
                .findFirst()
                .orElseThrow();
    }

    private ProductFeedbackDestination destination() {
        return destinationRows
                .findById(ProductFeedbackDestination.SINGLETON)
                .orElseGet(ProductFeedbackDestination::new);
    }

    private UUID report() {
        Account account = new Account("Draft reporter");
        account.setPrimaryEmail(UUID.randomUUID() + "@hephaestus.test");
        account.setPrimaryEmailVerifiedAt(Instant.now());
        Account reporter = accounts.save(account);
        UUID id = feedbackService
                .add(
                        new FeedbackRequestDTO(ProductFeedback.Kind.BUG, "The list jumps", null, false),
                        Objects.requireNonNull(reporter.getId()),
                        null,
                        false)
                .id();
        reportsCreated.add(id);
        return id;
    }
}
