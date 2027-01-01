package de.tum.cit.aet.hephaestus.ai.usage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.SoftAssertions.assertSoftly;

import de.tum.cit.aet.hephaestus.accounts.account.auth.AccountDirectoryService;
import de.tum.cit.aet.hephaestus.accounts.account.domain.AiChoice;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataBundles;
import de.tum.cit.aet.hephaestus.ai.privacy.adapter.AgentPersonDataCatalog;
import de.tum.cit.aet.hephaestus.ai.usage.metrics.AgentMetrics;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.spi.CheckOutcome;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.GaugeFixtures;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.UnboundEntryPoint;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The personal purse pays for conversations of accounts with no workspace. Its rows carry the payer, sum by UTC month
 * for the shared cap and for each account, survive retention for the month they count in, and lose their payer on
 * erasure while their cost stays in the purse. Each test uses its own month, so rows of other tests never count.
 */
@Tag("integration")
class PersonalPurseLedgerIntegrationTest extends AbstractWorkspaceIntegrationTest {

    @Autowired
    private LlmUsageEventRepository ledger;

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private AgentPersonDataCatalog catalog;

    @Autowired
    private AccountDirectoryService accounts;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate fixtureRows;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private LlmUsageRecorder recorder;

    @Test
    void shouldSumOneMonthOfThePersonalPurseForItsSharedCapAndForEachAccount() {
        YearMonth month = YearMonth.now(ZoneOffset.UTC);
        long ada = accountId(persistUser("purse-ada"));
        long bob = accountId(persistUser("purse-bob"));
        personal(ada, "ENDED", "PRICED", "1.00", null, at(month, 2));
        personal(ada, "OPEN", "UNPRICED", null, "0.50", at(month, 3));
        personal(bob, "ENDED", "PRICED", "2.00", null, at(month, 4));
        personal(ada, "ENDED", "PRICED", "5.00", null, at(month.minusMonths(1), 20));
        instanceProbe("3.00", at(month, 5));

        var spend = ledger.personalSpend(ada, start(month), start(month.plusMonths(1)));

        assertThat(spend.getShared()).isEqualByComparingTo("3.50");
        assertThat(spend.getAccount()).isEqualByComparingTo("1.50");
        assertThat(spend.getUnknown()).isFalse();
    }

    @Test
    void shouldFlagAPersonalCallWhoseCostNobodyKnows() {
        YearMonth month = YearMonth.now(ZoneOffset.UTC);
        long ada = accountId(persistUser("purse-unknown"));
        personal(ada, "ENDED", "UNPRICED", null, null, at(month, 2));

        var spend = ledger.personalSpend(ada, start(month), start(month.plusMonths(1)));

        assertThat(spend.getUnknown()).isTrue();
        assertThat(spend.getShared()).isEqualByComparingTo(BigDecimal.ZERO);
    }

    /** The steps of an export and of an erasure each run in a transaction. */
    private <T> T inTransaction(Supplier<T> step) {
        return Objects.requireNonNull(new TransactionTemplate(transactionManager).execute(tx -> step.get()));
    }

    /**
     * The gauge counts this month's calls of unknown cost by source. Rows of this month would refuse other tests'
     * personal calls, so the rows and both reads share one transaction that rolls back.
     */
    @UnboundEntryPoint
    @Test
    void shouldCountThisMonthsCallsOfUnknownCostBySource() {
        long ada = accountId(persistUser("purse-gauge"));
        var meters = new SimpleMeterRegistry();
        var gauges = GaugeFixtures.stored(meters, fixtureSql.first());
        new UnknownCostSampler(ledger, gauges);
        fixtureSql.asCaller(new TransactionTemplate(transactionManager)).executeWithoutResult(status -> {
            gauges.sample();
            double personalBefore = unknownCostCalls(meters, "personal_conversation");
            double probesBefore = unknownCostCalls(meters, "probe");
            Instant now = Instant.now();
            personal(ada, "ENDED", "UNPRICED", null, null, now);
            personal(ada, "OPEN", "UNPRICED", null, "0.50", now);
            personal(ada, "ENDED", "UNPRICED", null, null, now.minus(Duration.ofDays(40)));
            fixtureRows.update(
                    "INSERT INTO llm_usage_event(id,job_type,source_type,source_id,source_attempt,model_kind,"
                            + "funding_source,settle_after,call_state,initial_pricing_state,pricing_state,"
                            + "occurred_at,started_at) VALUES (gen_random_uuid(),'PROBE','PROBE',gen_random_uuid(),0,"
                            + "'CHAT','INSTANCE',now(),'ENDED','UNPRICED','UNPRICED',now(),now())");

            gauges.sample();

            assertThat(unknownCostCalls(meters, "personal_conversation")).isEqualTo(personalBefore + 1);
            assertThat(unknownCostCalls(meters, "probe")).isEqualTo(probesBefore + 1);
            status.setRollbackOnly();
        });
    }

    /**
     * A personal call that never returned settles after its deadline and keeps counting at its bound, so the purse never
     * reads it as an unknown cost. A call within its deadline stays open.
     */
    @Test
    void shouldSettleAnAbandonedPersonalCallAtItsBound() {
        YearMonth month = YearMonth.of(2025, 6);
        long ada = accountId(persistUser("purse-abandoned"));
        UUID abandoned = personal(ada, "OPEN", "PRICED", "0", "0.50", at(month, 2));
        UUID running = personal(ada, "OPEN", "PRICED", "0", "0.25", Instant.now());

        Integer settled =
                new TransactionTemplate(transactionManager).execute(tx -> ledger.settleAbandonedInstanceCalls());

        assertThat(settled).isPositive();
        assertThat(column(abandoned, "call_state")).isEqualTo("SETTLED");
        assertThat(column(abandoned, "pricing_state")).isEqualTo("UNPRICED");
        assertThat(column(abandoned, "cost_usd")).isNull();
        assertThat(column(abandoned, "measurement_verification")).isEqualTo("UNVERIFIABLE");
        assertThat(column(abandoned, "unreported_calls")).isEqualTo("1");
        assertThat(column(running, "call_state")).isEqualTo("OPEN");
        var spend = ledger.personalSpend(ada, start(month), start(month.plusMonths(1)));
        assertThat(spend.getUnknown()).isFalse();
        assertThat(spend.getAccount()).isEqualByComparingTo("0.50");
    }

    /** A late measurement of a settled personal call replaces its bound with the cost at its frozen rates. */
    @Test
    void shouldReplaceTheBoundOfASettledPersonalCallWithItsLateMeasurement() {
        YearMonth month = YearMonth.of(2025, 7);
        long ada = accountId(persistUser("purse-late"));
        UUID abandoned = personal(ada, "OPEN", "PRICED", "0", "0.50", at(month, 2));
        fixtureRows.update(
                "UPDATE llm_usage_event SET applied_per_1m_input_usd = 1, applied_per_1m_output_usd = 1,"
                        + " applied_per_1m_cache_read_usd = 1, applied_per_1m_cache_write_usd = 1 WHERE id = ?",
                abandoned);
        var transactions = new TransactionTemplate(transactionManager);
        transactions.executeWithoutResult(tx -> ledger.settleAbandonedInstanceCalls());
        assertThat(column(abandoned, "call_state")).isEqualTo("SETTLED");

        Boolean measured = transactions.execute(tx ->
                recorder.complete(abandoned, null, new LlmUsageRecorder.CallUsage(1_000_000, 100_000, 0, 0, 0, 0)));

        assertThat(measured).isTrue();
        assertThat(column(abandoned, "call_state")).isEqualTo("ENDED");
        assertThat(column(abandoned, "pricing_state")).isEqualTo("PRICED");
        assertThat(column(abandoned, "unreported_calls")).isEqualTo("0");
        var spend = ledger.personalSpend(ada, start(month), start(month.plusMonths(1)));
        assertThat(spend.getUnknown()).isFalse();
        assertThat(spend.getAccount()).isEqualByComparingTo("1.10");
    }

    @Test
    void shouldRefuseAPersonalRowWithAWorkspaceAndAPayerOnAnotherSource() {
        long ada = accountId(persistUser("purse-scope"));
        long workspace = createWorkspace(
                        "purse-scope", "Purse", "purse-org", AccountType.ORG, persistUser("purse-owner"))
                .getId();

        assertThatThrownBy(() -> fixtureRows.update(
                        "INSERT INTO llm_usage_event(id,job_type,source_type,source_id,model_kind,funding_source,"
                                + "workspace_id,payer_account_id,call_state,initial_pricing_state,pricing_state,"
                                + "occurred_at,started_at) VALUES (gen_random_uuid(),'PERSONAL_CONVERSATION',"
                                + "'PERSONAL_CONVERSATION',gen_random_uuid(),'CHAT','INSTANCE',?,?,'ENDED','PRICED',"
                                + "'PRICED',now(),now())",
                        workspace,
                        ada))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> fixtureRows.update(
                        "INSERT INTO llm_usage_event(id,job_type,source_type,source_id,source_attempt,model_kind,"
                                + "funding_source,payer_account_id,settle_after,call_state,initial_pricing_state,"
                                + "pricing_state,occurred_at,started_at) VALUES (gen_random_uuid(),'PROBE','PROBE',"
                                + "gen_random_uuid(),0,'CHAT','INSTANCE',?,now(),'ENDED','UNPRICED','UNPRICED',"
                                + "now(),now())",
                        ada))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> fixtureRows.update(
                        "INSERT INTO llm_usage_event(id,job_type,source_type,source_id,model_kind,funding_source,"
                                + "payer_account_id,call_state,initial_pricing_state,pricing_state,cost_bound_usd,"
                                + "occurred_at,started_at) VALUES (gen_random_uuid(),'PERSONAL_CONVERSATION',"
                                + "'PERSONAL_CONVERSATION',gen_random_uuid(),'CHAT','INSTANCE',?,'OPEN','PRICED',"
                                + "'UNPRICED',1,now(),now())",
                        ada))
                .as("an open personal call needs its attempt's epoch and a settling deadline")
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void shouldKeepPersonalRowsOfThisAndThePreviousMonthThroughRetention() {
        long ada = accountId(persistUser("purse-retention"));
        YearMonth now = YearMonth.now(ZoneOffset.UTC);
        Instant lastMonth = start(now.minusMonths(1)).plusSeconds(3600);
        UUID kept = personal(ada, "ENDED", "PRICED", "1.00", null, lastMonth);
        UUID expired = personal(ada, "ENDED", "PRICED", "1.00", null, start(now.minusMonths(3)));
        UUID probe = instanceProbe("1.00", start(now.minusMonths(3)));

        new TransactionTemplate(transactionManager)
                .executeWithoutResult(status -> ledger.deleteExpired(lastMonth.plusSeconds(3600), 10_000));

        assertThat(exists(kept)).as("the purse still counts it").isTrue();
        assertThat(exists(expired)).isFalse();
        assertThat(exists(probe)).isFalse();
    }

    @Test
    void shouldDetachAnErasedAccountsPersonalCallsAndKeepTheirCostInThePurse() {
        YearMonth month = YearMonth.now(ZoneOffset.UTC);
        long ada = accountId(persistUser("purse-erased"));
        long bob = accountId(persistUser("purse-kept"));
        UUID ended = personal(ada, "ENDED", "PRICED", "1.00", null, at(month, 2));
        UUID open = personal(ada, "OPEN", "UNPRICED", null, "0.50", at(month, 3));
        UUID other = personal(bob, "ENDED", "PRICED", "2.00", null, at(month, 4));
        UUID source = UUID.fromString(column(ended, "source_id"));
        var before = ledger.personalSpend(ada, start(month), start(month.plusMonths(1)));
        var scope = new PersonScope(ada, List.of(), List.of());
        var store = ledgerStore();

        var selection = inTransaction(() -> store.select(scope));
        assertThat(PersonDataBundles.records(store, selection, scope).toString())
                .contains("\"cost_usd\":1.0", "\"cost_bound_usd\":0.5")
                .doesNotContain(ended.toString(), open.toString(), source.toString());
        inTransaction(() -> store.erase(selection, scope));

        assertThat(column(ended, "payer_account_id")).isNull();
        assertThat(column(open, "payer_account_id")).isNull();
        assertThat(column(ended, "source_id")).isNull();
        assertThat(column(open, "source_id")).isNull();
        assertThat(column(open, "call_state")).isEqualTo("SETTLED");
        assertThat(column(other, "payer_account_id")).isEqualTo(Long.toString(bob));
        var after = ledger.personalSpend(ada, start(month), start(month.plusMonths(1)));
        assertThat(after.getShared()).as("the open call counts at its bound").isEqualByComparingTo(before.getShared());
        assertThat(after.getAccount()).isEqualByComparingTo(BigDecimal.ZERO);
    }

    @Test
    void shouldOmitThePersonalAttemptIdFromOperatorExport() {
        long account = accountId(persistUser("purse-export"));
        UUID call = personal(account, "ENDED", "PRICED", "4.32", null, at(YearMonth.of(2031, 6), 2));
        UUID source = UUID.fromString(column(call, "source_id"));
        var scope = new PersonScope(account, List.of(), List.of());
        var store = ledgerStore();

        String export = PersonDataBundles.records(store, inTransaction(() -> store.select(scope)), scope)
                .toString();
        assertThat(export).contains("4.32").doesNotContain(source.toString());
    }

    @Test
    void shouldNullTheAttemptIdWhenErasureSettlesAPersonalCall() {
        long account = accountId(persistUser("purse-erase-source"));
        UUID call = personal(account, "OPEN", "UNPRICED", null, "0.50", at(YearMonth.of(2031, 7), 2));
        var scope = new PersonScope(account, List.of(), List.of());
        var store = ledgerStore();

        inTransaction(() -> store.erase(store.select(scope), scope));

        assertThat(column(call, "call_state")).isEqualTo("SETTLED");
        assertThat(column(call, "payer_account_id")).isNull();
        assertThat(column(call, "source_id")).isNull();
    }

    @Test
    void shouldLeaveAnInstanceProbeWithTheSameSourceIdUntouchedOnPersonalErasure() {
        long account = accountId(persistUser("purse-erase-probe"));
        Instant occurredAt = at(YearMonth.of(2031, 8), 2);
        UUID call = personal(account, "OPEN", "UNPRICED", null, "0.50", occurredAt);
        UUID probe = instanceProbe("1.00", occurredAt);
        UUID source = UUID.fromString(column(call, "source_id"));
        fixtureRows.update("UPDATE llm_usage_event SET source_id = ? WHERE id = ?", source, probe);
        var scope = new PersonScope(account, List.of(), List.of());
        var store = ledgerStore();

        inTransaction(() -> store.erase(store.select(scope), scope));

        assertThat(column(probe, "source_id")).isEqualTo(source.toString());
    }

    @Test
    void shouldLockPersonalCallsBeforeAnErasureSettlesADraft() throws Exception {
        long account = accountId(persistUser("purse-draft-owner"));
        UUID call = personal(account, "OPEN", "UNPRICED", null, "0.50", Instant.now());
        UUID report = UUID.randomUUID();
        fixtureRows.update("""
                INSERT INTO product_feedback(id,account_id,kind,message,submission_minute,created_at)
                VALUES (?,?,'BUG','Synthetic report',clock_timestamp(),clock_timestamp())
                """, report, account);
        UUID draft = UUID.randomUUID();
        fixtureRows.update("""
                INSERT INTO llm_usage_event(id,job_type,source_type,source_id,source_attempt,model_kind,funding_source,
                    settle_after,initial_pricing_state,pricing_state,call_state,cost_bound_usd,occurred_at,started_at)
                VALUES (?,'REPORT_DRAFT','PRODUCT_FEEDBACK_DRAFT',?,1,'CHAT','INSTANCE',
                    clock_timestamp()+interval '10 minutes','PRICED','UNPRICED',
                    'OPEN',0.25,clock_timestamp(),clock_timestamp())
                """, draft, report);
        var scope = new PersonScope(account, List.of(), List.of());
        var store = ledgerStore();
        var selection = inTransaction(() -> store.select(scope));
        var transactions = new TransactionTemplate(transactionManager);
        // Recovery can settle both a personal call and an instance probe in one statement.
        var recovery = HeldTransaction.holdIn(
                transactions,
                jdbc,
                () -> assertThat(ledger.lockCall(call, null)).isPresent(),
                () -> assertThat(fixtureRows.queryForObject(
                                "SELECT purse FROM llm_budget WHERE workspace_id IS NULL AND purse = 'INSTALLATION' FOR UPDATE NOWAIT",
                                String.class))
                        .isEqualTo("INSTALLATION"));
        var removal = CompletableFuture.runAsync(
                OrganizationJobs.capture(() -> transactions.executeWithoutResult(tx -> store.erase(selection, scope))),
                Thread::startVirtualThread);
        recovery.commitAfter(removal, () -> assertThat(removal).isNotDone());
        removal.get(20, TimeUnit.SECONDS);

        assertThat(column(draft, "call_state")).isEqualTo("SETTLED");
        assertThat(column(call, "call_state")).isEqualTo("SETTLED");
        assertThat(column(call, "payer_account_id")).isNull();
    }

    @Test
    void shouldKeepAPersonalCallOutOfAnotherAccountsReportExportAndErasure() {
        long reporter = accountId(persistUser("purse-report-owner"));
        long payer = accountId(persistUser("purse-report-other-payer"));
        UUID call = personal(payer, "OPEN", "UNPRICED", null, "0.75", at(YearMonth.of(2031, 9), 2));
        UUID source = UUID.fromString(column(call, "source_id"));
        fixtureRows.update("""
                INSERT INTO product_feedback(id,account_id,kind,message,submission_minute,created_at)
                VALUES (?,?,'BUG','Synthetic report',clock_timestamp(),clock_timestamp())
                """, source, reporter);
        var scope = new PersonScope(reporter, List.of(), List.of());
        var store = ledgerStore();

        var selection = inTransaction(() -> store.select(scope));
        var exported = PersonDataBundles.records(store, selection, scope);
        inTransaction(() -> store.erase(selection, scope));

        assertSoftly(softly -> {
            softly.assertThat(exported.toString())
                    .as("the reporter's export excludes the other payer's personal call")
                    .doesNotContain(call.toString());
            softly.assertThat(column(call, "source_id"))
                    .as("erasing the reporter preserves the other payer's attempt ID")
                    .isEqualTo(source.toString());
        });
    }

    @Test
    void shouldKeepAPersonalCallOutOfAReviewSubjectsSelectionWhenItSharesAReviewsUuid() {
        var scenario = data.scenario();
        UUID job = Objects.requireNonNull(
                data.check(scenario, CheckOutcome.NOT_MET, Instant.now()).getReviewId());
        long payer = accountId(persistUser("purse-job-other-payer"));
        UUID call = personal(payer, "OPEN", "UNPRICED", null, "0.40", at(YearMonth.of(2031, 10), 2));
        fixtureRows.update("UPDATE llm_usage_event SET source_id = ? WHERE id = ?", job, call);
        var scope = new PersonScope(Objects.requireNonNull(scenario.account().getId()), List.of(), List.of());
        var store = ledgerStore();

        var selection = inTransaction(() -> store.select(scope));
        var exported = PersonDataBundles.records(store, selection, scope);
        inTransaction(() -> store.erase(selection, scope));

        assertSoftly(softly -> {
            softly.assertThat(selection.rows())
                    .as("no source key comes from another payer's personal call")
                    .noneMatch(row -> job.toString().equals(row.columns().get("source_id"))
                            && !row.columns().containsKey("workspace_id"));
            softly.assertThat(exported.toString())
                    .as("the subject's export excludes the other payer's personal call")
                    .doesNotContain(call.toString());
            softly.assertThat(column(call, "source_id"))
                    .as("erasing the subject leaves the other payer's call as it was")
                    .isEqualTo(job.toString());
        });
    }

    @Test
    void shouldClearThePersonalConfirmationWhenTheChoiceChangesWithoutOne() {
        long ada = accountId(persistUser("purse-scope-cleared"));
        // Only an active account chooses how Hephaestus may use AI.
        fixtureRows.update("UPDATE account SET status = 'ACTIVE' WHERE id = ?", ada);
        accounts.setAiChoice(ada, AiChoice.CLOUD, "2026-12-23");
        fixtureRows.update("UPDATE account SET ai_personal_scope_at = now() WHERE id = ?", ada);

        accounts.setAiChoice(ada, AiChoice.IN_HOUSE_ONLY, "2026-12-23");

        assertThat(fixtureRows.queryForObject(
                        "SELECT ai_personal_scope_at IS NULL FROM account WHERE id = ?", Boolean.class, ada))
                .isTrue();
    }

    private PersonDataContributor ledgerStore() {
        return personDataSteps.of(catalog).stream()
                .filter(contributor -> contributor.store().equals("llm_usage_event"))
                .findFirst()
                .orElseThrow();
    }

    private UUID personal(
            long payer,
            String callState,
            String pricing,
            @Nullable String cost,
            @Nullable String bound,
            Instant occurredAt) {
        UUID id = UUID.randomUUID();
        boolean open = callState.equals("OPEN");
        fixtureRows.update(
                "INSERT INTO llm_usage_event(id,job_type,source_type,source_id,model_kind,funding_source,"
                        + "payer_account_id,call_state,lease_epoch,settle_after,initial_pricing_state,pricing_state,"
                        + "cost_usd,cost_bound_usd,occurred_at,started_at) VALUES (?,'PERSONAL_CONVERSATION',"
                        + "'PERSONAL_CONVERSATION',gen_random_uuid(),'CHAT','INSTANCE',?,?,?,?,'PRICED',?,"
                        + "CAST(? AS numeric),CAST(? AS numeric),?,?)",
                id,
                payer,
                callState,
                open ? 1 : null,
                open ? Timestamp.from(occurredAt.plusSeconds(300)) : null,
                pricing,
                cost,
                bound,
                Timestamp.from(occurredAt),
                Timestamp.from(occurredAt));
        return id;
    }

    private UUID instanceProbe(String cost, Instant occurredAt) {
        UUID id = UUID.randomUUID();
        fixtureRows.update(
                "INSERT INTO llm_usage_event(id,job_type,source_type,source_id,source_attempt,model_kind,"
                        + "funding_source,settle_after,call_state,initial_pricing_state,pricing_state,cost_usd,"
                        + "occurred_at,started_at) VALUES (?,'PROBE','PROBE',gen_random_uuid(),0,'CHAT','INSTANCE',?,"
                        + "'ENDED','PRICED','PRICED',CAST(? AS numeric),?,?)",
                id,
                Timestamp.from(occurredAt),
                cost,
                Timestamp.from(occurredAt),
                Timestamp.from(occurredAt));
        return id;
    }

    private static double unknownCostCalls(SimpleMeterRegistry meters, String source) {
        return meters.get(AgentMetrics.LLM_USAGE_UNKNOWN_COST_CALLS)
                .tag("source", source)
                .gauge()
                .value();
    }

    private boolean exists(UUID id) {
        return Boolean.TRUE.equals(fixtureRows.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM llm_usage_event WHERE id = ?)", Boolean.class, id));
    }

    private @Nullable String column(UUID id, String column) {
        return fixtureRows.queryForObject(
                "SELECT CAST(" + column + " AS text) FROM llm_usage_event WHERE id = ?", String.class, id);
    }

    private static Instant start(YearMonth month) {
        return month.atDay(1).atStartOfDay().toInstant(ZoneOffset.UTC);
    }

    private static Instant at(YearMonth month, int day) {
        return month.atDay(day).atTime(12, 0).toInstant(ZoneOffset.UTC);
    }
}
