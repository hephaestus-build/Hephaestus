package de.tum.cit.aet.hephaestus.ai.budgets.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.account.auth.AccountDirectoryService;
import de.tum.cit.aet.hephaestus.accounts.account.domain.AiChoice;
import de.tum.cit.aet.hephaestus.accounts.account.spi.CommittedConsentQuery;
import de.tum.cit.aet.hephaestus.ai.budgets.LlmBudgetRepository;
import de.tum.cit.aet.hephaestus.ai.budgets.LlmUsageRecorder;
import de.tum.cit.aet.hephaestus.ai.models.DataHandlingFacts;
import de.tum.cit.aet.hephaestus.ai.models.InstanceLlmSettingsRepository;
import de.tum.cit.aet.hephaestus.ai.models.InstanceLlmSettingsService;
import de.tum.cit.aet.hephaestus.ai.models.LlmConnectionRepository;
import de.tum.cit.aet.hephaestus.ai.models.LlmDataOperator;
import de.tum.cit.aet.hephaestus.ai.models.LlmModel;
import de.tum.cit.aet.hephaestus.ai.models.LlmModelPrice;
import de.tum.cit.aet.hephaestus.ai.models.LlmModelPriceRepository;
import de.tum.cit.aet.hephaestus.ai.models.LlmModelRepository;
import de.tum.cit.aet.hephaestus.ai.models.PricingMode;
import de.tum.cit.aet.hephaestus.ai.models.config.ModelAssignmentLimits;
import de.tum.cit.aet.hephaestus.ai.models.config.PersonalModelAssignment;
import de.tum.cit.aet.hephaestus.ai.models.config.PersonalModelAssignmentRepository;
import de.tum.cit.aet.hephaestus.ai.models.run.model.RunModelCalls;
import de.tum.cit.aet.hephaestus.ai.models.run.personal.PersonalAdmission;
import de.tum.cit.aet.hephaestus.ai.models.run.personal.PersonalAttemptCredential;
import de.tum.cit.aet.hephaestus.ai.models.run.personal.PersonalAttemptLeases;
import de.tum.cit.aet.hephaestus.ai.models.run.personal.PersonalGrant;
import de.tum.cit.aet.hephaestus.ai.models.run.personal.PersonalModelAdmission;
import de.tum.cit.aet.hephaestus.ai.models.run.personal.PersonalReadiness;
import de.tum.cit.aet.hephaestus.ai.models.run.personal.PersonalResultAuthority;
import de.tum.cit.aet.hephaestus.ai.models.run.personal.PersonalRoute;
import de.tum.cit.aet.hephaestus.ai.usage.BudgetFixtures;
import de.tum.cit.aet.hephaestus.ai.usage.LlmUsageEvent;
import de.tum.cit.aet.hephaestus.ai.usage.LlmUsageEventRepository;
import de.tum.cit.aet.hephaestus.ai.usage.metrics.AgentMetrics;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.DataHandlingTier;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.LlmCatalogTestFixtures;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;
import org.awaitility.Awaitility;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Admission reads the committed account under its fence, the instance's caps and the personal assignment. The tier
 * slots and the caps belong to the organization, so each test sets both before it runs. The grant tests prove each
 * row of the dispatch grant, and each interleaving with two real transactions: one holds a lock until a latch lets it
 * commit, while the grant waits for it.
 */
@Tag("integration")
class PersonalModelAdmissionIntegrationTest extends AbstractWorkspaceIntegrationTest {

    @Autowired
    private PersonalModelAdmission admission;

    @Autowired
    private PersonalModelAssignmentRepository assignments;

    @Autowired
    private LlmConnectionRepository connections;

    @Autowired
    private LlmModelRepository models;

    @Autowired
    private LlmModelPriceRepository prices;

    @Autowired
    private AccountDirectoryService accounts;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private Removals removals;

    @Autowired
    private InstanceLlmSettingsRepository settings;

    @Autowired
    private LlmUsageEventRepository usage;

    @Autowired
    private PersonalCalls ownCalls;

    @Autowired
    private LlmBudgetRepository budgets;

    @Autowired
    private LlmUsageRecorder recorder;

    @Autowired
    private MeterRegistry meters;

    @Autowired
    private CommittedConsentQuery consents;

    @Autowired
    private InstanceLlmSettingsService settingsService;

    @Autowired
    private PersonalDispatchGrant dispatchGrant;

    /** The test context's stand-in for the agent runtime's in-process call. */
    @Autowired
    private RunModelCalls runModelCalls;

    /** What the stub lease bean answers; the runtime's bean needs a leased attempt, which the grant does not own. */
    private final AtomicBoolean leaseHeld = new AtomicBoolean(true);

    /** One thread for each transaction: the common pool can have fewer workers than the transactions that wait. */
    private final ExecutorService pool = Executors.newCachedThreadPool();

    /** Each task keeps the organization of the test, as the pools of the application do. */
    private final Executor threads = task -> pool.execute(OrganizationJobs.capture(task));

    @AfterEach
    void stopTheThreads() {
        pool.shutdownNow();
    }

    private LlmModel cloud;

    private long account;

    @BeforeEach
    void setUpTheInstance() {
        assignments.deleteAll();
        cloud = model(LlmDataOperator.PROVIDER);
        assignments.save(new PersonalModelAssignment(DataHandlingTier.CLOUD, cloud, Instant.now()));
        // The test cleanup deletes the seeded singleton, so the test writes the whole row.
        jdbc.update(
                "INSERT INTO instance_llm_settings (id, allow_workspace_connections) VALUES (1,true) ON CONFLICT (id) DO NOTHING");
        jdbc.update("""
                INSERT INTO llm_budget(id,purse,monthly_usd,account_limit_usd,version) VALUES (gen_random_uuid(),'PERSONAL',100,5,0)
                ON CONFLICT ON CONSTRAINT uk_llm_budget_purse DO UPDATE SET monthly_usd = 100, account_limit_usd = 5
                """);
        account = activeAccount();
    }

    private long activeAccount() {
        long id = accountId(persistUser("personal-admission-" + System.nanoTime()));
        jdbc.update(
                "UPDATE account SET status = 'ACTIVE', ai_choice = 'CLOUD', ai_choice_at = now(),"
                        + " ai_personal_scope_at = now() WHERE id = ?",
                id);
        return id;
    }

    @Test
    void shouldAdmitAndFreezeTheRouteWhenEverythingHolds() {
        var admitted = inTransaction(() -> admission.admit(account));

        long priceId = Objects.requireNonNull(prices.findByModelIdAndEffectiveToIsNull(cloud.getId())
                .orElseThrow()
                .getId());
        assertThat(admitted)
                .isEqualTo(new PersonalAdmission.Admitted(new PersonalRoute(
                        account,
                        cloud.getId(),
                        cloud.getConnection().getId(),
                        DataHandlingTier.CLOUD,
                        priceId,
                        100_000,
                        4_000)));
        assertThat(admission.status(account)).isEqualTo(PersonalReadiness.READY);
    }

    @Test
    void shouldRefuseAnAccountThatIsNotActive() {
        jdbc.update("UPDATE account SET status = 'BLOCKED' WHERE id = ?", account);

        assertThat(inTransaction(() -> admission.admit(account)))
                .isEqualTo(new PersonalAdmission.Refused(PersonalReadiness.PERSON_UNAVAILABLE));
        assertThat(admission.status(account)).isEqualTo(PersonalReadiness.PERSON_UNAVAILABLE);
    }

    @Test
    void shouldAskForConfirmationAgainWhenTheChoiceChangesWithoutOne() {
        accounts.setAiChoice(account, AiChoice.CLOUD, "2026-12-23");

        assertThat(admission.status(account)).isEqualTo(PersonalReadiness.CONFIRM_SCOPE);

        jdbc.update("UPDATE account SET ai_personal_scope_at = now() WHERE id = ?", account);
        assertThat(admission.status(account)).isEqualTo(PersonalReadiness.READY);
    }

    @Test
    void shouldNotBeSetUpWhenTheModelMissesARateOrItsConnectionIsOff() {
        jdbc.update("UPDATE llm_model_price SET per_1m_cache_write_usd = NULL WHERE model_id = ?", cloud.getId());
        assertThat(admission.status(account)).isEqualTo(PersonalReadiness.NOT_SET_UP);

        jdbc.update("UPDATE llm_model_price SET per_1m_cache_write_usd = 1 WHERE model_id = ?", cloud.getId());
        jdbc.update(
                "UPDATE llm_connection SET enabled = false WHERE id = ?",
                cloud.getConnection().getId());
        assertThat(admission.status(account)).isEqualTo(PersonalReadiness.NOT_SET_UP);
    }

    /**
     * A server without the agent runtime cannot make the call, so it offers no personal model and admits none. The
     * person's own steps still come first, so the status view asks for what only the person can do.
     */
    @Test
    void shouldNotBeSetUpWhenThisServerCannotMakeTheCall() {
        var withoutCalls = adapter(new StaticListableBeanFactory());

        assertThat(inTransaction(() -> withoutCalls.status(account))).isEqualTo(PersonalReadiness.NOT_SET_UP);
        assertThat(inTransaction(() -> withoutCalls.admit(account)))
                .isEqualTo(new PersonalAdmission.Refused(PersonalReadiness.NOT_SET_UP));

        var withCalls = new StaticListableBeanFactory();
        withCalls.addBean("calls", runModelCalls);
        assertThat(inTransaction(() -> adapter(withCalls).status(account))).isEqualTo(PersonalReadiness.READY);

        jdbc.update("UPDATE account SET ai_personal_scope_at = NULL WHERE id = ?", account);
        assertThat(inTransaction(() -> withoutCalls.status(account))).isEqualTo(PersonalReadiness.CONFIRM_SCOPE);
    }

    @Test
    void shouldFallBackToTheInHouseModelWhenTheCloudModelIsDisabled() {
        LlmModel inHouse = model(LlmDataOperator.OWN_ORGANISATION);
        assignments.save(new PersonalModelAssignment(DataHandlingTier.IN_HOUSE, inHouse, Instant.now()));
        jdbc.update("UPDATE llm_model SET enabled = false WHERE id = ?", cloud.getId());

        var admitted = inTransaction(() -> admission.admit(account));

        assertThat(admitted)
                .isInstanceOfSatisfying(
                        PersonalAdmission.Admitted.class,
                        route -> assertThat(route.route().modelId()).isEqualTo(inHouse.getId()));
    }

    @Test
    void shouldRefuseTheResultAfterAWithdrawalButNotAfterAReassignment() {
        var route = ((PersonalAdmission.Admitted) inTransaction(() -> admission.admit(account))).route();

        jdbc.update(
                "UPDATE personal_model_assignment SET llm_model_id = ? WHERE tier = 'CLOUD'",
                model(LlmDataOperator.PROVIDER).getId());
        assertThat(inTransaction(() -> admission.authorizeResult(route)))
                .as("the granted calls ran on a valid route")
                .isEqualTo(PersonalResultAuthority.AUTHORIZED);

        jdbc.update("UPDATE account SET ai_personal_scope_at = NULL WHERE id = ?", account);
        assertThat(inTransaction(() -> admission.authorizeResult(route)))
                .isEqualTo(PersonalResultAuthority.CONSENT_CHANGED);
    }

    @Test
    void shouldRequireTheCallersTransactionToAdmit() {
        assertThatThrownBy(() -> admission.admit(account)).isInstanceOf(IllegalTransactionStateException.class);
    }

    // Dispatch grant, row 8: the lease.

    @Test
    void staleLeaseRefuses() {
        var credential = credential(account);
        leaseHeld.set(false);
        assertThat(grant(credential, ONE, null)).isEqualTo(refused(PersonalGrant.Reason.STALE_ATTEMPT));

        leaseHeld.set(true);
        var tooLate = new PersonalAttemptCredential(
                account, credential.attemptId(), Integer.MAX_VALUE + 1L, credential.leaseToken(), credential.route());
        assertThat(grant(tooLate, ONE, null))
                .as("the ledger keeps the epoch as an int")
                .isEqualTo(refused(PersonalGrant.Reason.STALE_ATTEMPT));
        assertThat(callsOf(credential)).isZero();

        // The server's own lease bean knows no such attempt, and the grant commits on its own, counted once.
        double before = count("stale_attempt");
        assertThat(admission.grant(credential, ONE, null)).isEqualTo(refused(PersonalGrant.Reason.STALE_ATTEMPT));
        assertThat(count("stale_attempt")).isEqualTo(before + 1);
        assertThatThrownBy(() -> inTransaction(() -> admission.grant(credential, ONE, null)))
                .isInstanceOf(IllegalTransactionStateException.class);
    }

    @Test
    void noLeaseBeanRefuses() {
        var credential = credential(account);
        var withoutLeases = grants(null);

        assertThat(inTransaction(() -> withoutLeases.grant(credential, ONE, null)))
                .isEqualTo(refused(PersonalGrant.Reason.STALE_ATTEMPT));
        assertThat(callsOf(credential)).isZero();
    }

    // Row 9: the account and its consent now.

    @Test
    void withdrawnScopeRefusesGrant() {
        var credential = credential(account);
        jdbc.update("UPDATE account SET ai_personal_scope_at = NULL WHERE id = ?", account);

        assertThat(grant(credential, ONE, null)).isEqualTo(refused(PersonalGrant.Reason.CONSENT_CHANGED));
        assertThat(callsOf(credential)).isZero();

        jdbc.update("UPDATE account SET ai_personal_scope_at = now() WHERE id = ?", account);
        assertThat(grant(credential, ONE, null)).isInstanceOf(PersonalGrant.Granted.class);
    }

    @Test
    void blockedAccountRefusesGrant() {
        var credential = credential(account);
        jdbc.update("UPDATE account SET status = 'BLOCKED' WHERE id = ?", account);

        assertThat(grant(credential, ONE, null)).isEqualTo(refused(PersonalGrant.Reason.PERSON_UNAVAILABLE));
        assertThat(callsOf(credential)).isZero();
    }

    // Row 10: the ceiling against the frozen tier.

    @Test
    void ceilingLoweredRefusesCloudGrant() {
        var credential = credential(account);
        jdbc.update("UPDATE account SET ai_choice = 'IN_HOUSE_ONLY' WHERE id = ?", account);

        assertThat(grant(credential, ONE, null)).isEqualTo(refused(PersonalGrant.Reason.CONSENT_CHANGED));
        assertThat(callsOf(credential)).isZero();
    }

    // Row 11: the operator's side, one case each.

    @ParameterizedTest
    @ValueSource(
            strings = {
                "slot moved",
                "tier edited in place",
                "model disabled",
                "workspace only",
                "connection disabled",
                "shared cap cleared",
                "account share paused",
                "rate lost",
                "context window lost",
                "output limit lost"
            })
    void operatorChangeStopsTheGrant(String change) {
        var credential = credential(account);
        long other = Objects.requireNonNull(model(LlmDataOperator.PROVIDER).getId());
        switch (change) {
            case "slot moved" ->
                jdbc.update("UPDATE personal_model_assignment SET llm_model_id = ? WHERE tier = 'CLOUD'", other);
            case "tier edited in place" ->
                jdbc.update("UPDATE llm_model SET operated_by = 'OWN_ORGANISATION' WHERE id = ?", cloud.getId());
            case "workspace only" ->
                jdbc.update("UPDATE llm_model SET visibility = 'GRANTED' WHERE id = ?", cloud.getId());
            case "model disabled" -> jdbc.update("UPDATE llm_model SET enabled = false WHERE id = ?", cloud.getId());
            case "connection disabled" ->
                jdbc.update(
                        "UPDATE llm_connection SET enabled = false WHERE id = ?",
                        cloud.getConnection().getId());
            case "shared cap cleared" ->
                jdbc.update("UPDATE llm_budget SET monthly_usd = NULL WHERE purse = 'PERSONAL'");
            case "account share paused" ->
                jdbc.update("UPDATE llm_budget SET account_limit_usd = 0 WHERE purse = 'PERSONAL'");
            // A new current price without the cache write rate; the frozen price keeps every rate.
            case "rate lost" -> {
                Instant repriced = Instant.now();
                jdbc.update(
                        "UPDATE llm_model_price SET effective_to = ? WHERE model_id = ? AND effective_to IS NULL",
                        Timestamp.from(repriced),
                        cloud.getId());
                price(cloud, BigDecimal.ONE, repriced);
                jdbc.update(
                        "UPDATE llm_model_price SET per_1m_cache_write_usd = NULL WHERE model_id = ? AND effective_to"
                                + " IS NULL",
                        cloud.getId());
            }
            // The output limit stays known.
            case "context window lost" ->
                jdbc.update("UPDATE llm_model SET context_window = NULL WHERE id = ?", cloud.getId());
            // The window stays known, but too small to derive an output limit from.
            case "output limit lost" ->
                jdbc.update(
                        "UPDATE llm_model SET context_window = 3, max_output_tokens = NULL WHERE id = ?",
                        cloud.getId());
            default -> throw new IllegalArgumentException(change);
        }

        assertThat(grant(credential, ONE, null)).isEqualTo(refused(PersonalGrant.Reason.OPERATOR_STOPPED));
        assertThat(callsOf(credential)).isZero();
    }

    @Test
    void repriceKeepingRatesStillGrants() {
        var credential = credential(account);
        Instant repriced = Instant.now();
        jdbc.update(
                "UPDATE llm_model_price SET effective_to = ? WHERE model_id = ? AND effective_to IS NULL",
                Timestamp.from(repriced),
                cloud.getId());
        price(cloud, BigDecimal.TWO, repriced);

        UUID call = granted(grant(credential, ONE, null));

        assertThat(row(call))
                .as("the call is billed at the frozen price")
                .containsEntry("applied_price_id", credential.route().priceId())
                .satisfies(row -> assertThat((BigDecimal) row.get("applied_per_1m_input_usd"))
                        .isEqualByComparingTo(BigDecimal.ONE));
    }

    // Row 12: what bounds the call.

    @Test
    void boundlessCallRefuses() {
        var credential = credential(account);

        assertThat(grant(credential, null, null)).isEqualTo(refused(PersonalGrant.Reason.UNBOUNDED));
        assertThat(grant(credential, new BigDecimal("-0.01"), null)).isEqualTo(refused(PersonalGrant.Reason.UNBOUNDED));
        assertThat(grant(credential, new BigDecimal("-0.0000001"), null))
                .as("a negative fraction of a microdollar, which rounds up to zero")
                .isEqualTo(refused(PersonalGrant.Reason.UNBOUNDED));
        assertThat(grant(credential, new BigDecimal("1000000000"), null))
                .isEqualTo(refused(PersonalGrant.Reason.UNBOUNDED));
        assertThat(callsOf(credential)).isZero();
    }

    @Test
    void unknownSpendFailsClosed() {
        var credential = credential(account);
        unknownCall(activeAccount(), "date_trunc('month', timezone('UTC', now())) AT TIME ZONE 'UTC'");

        assertThat(grant(credential, ONE, null))
                .as("another person's call of an unknown cost stops this person's call too")
                .isEqualTo(refused(PersonalGrant.Reason.UNKNOWN_SPEND));
        assertThat(callsOf(credential)).isZero();
    }

    @Test
    void unknownLastMonthDoesNotBlock() {
        var credential = credential(account);
        unknownCall(account, "(date_trunc('month', timezone('UTC', now())) - interval '1 day') AT TIME ZONE 'UTC'");

        assertThat(grant(credential, ONE, null)).isInstanceOf(PersonalGrant.Granted.class);
    }

    @Test
    void reuseOfForeignRowRefuses() {
        var mine = credential(account);
        var other = credential(account);
        UUID theirs = granted(grant(other, ONE, null));

        assertThat(grant(mine, ONE, theirs)).isEqualTo(refused(PersonalGrant.Reason.UNBOUNDED));
        assertThat(grant(mine, ONE, UUID.randomUUID())).isEqualTo(refused(PersonalGrant.Reason.UNBOUNDED));
        assertThat(callsOf(mine)).isZero();
    }

    @Test
    void reuseOfSettledRowRefuses() {
        var credential = credential(account);
        UUID call = granted(grant(credential, ONE, null));
        inTransaction(() -> recorder.complete(call, null, LlmUsageEvent.CallUsage.NONE));

        assertThat(grant(credential, ONE, call)).isEqualTo(refused(PersonalGrant.Reason.UNBOUNDED));
        assertThat(callsOf(credential)).isEqualTo(1);
    }

    // Row 13: capacity.

    @Test
    void shouldChargeOnlyTheIncreaseOnReuseAndStopAtTheInstallationLimit() {
        BudgetFixtures.installation(jdbc, ONE);
        var first = credential(account);
        UUID id = granted(grant(first, new BigDecimal("0.75"), null));
        assertThat(granted(grant(first, ONE, id))).isEqualTo(id);
        var second = credential(activeAccount());
        assertThat(grant(second, ONE, null)).isEqualTo(refused(PersonalGrant.Reason.INSTALLATION_CAPACITY));
        assertThat(callsOf(second)).isZero();
        assertThat(admission.status(account)).isEqualTo(PersonalReadiness.INSTALLATION_LIMIT);
    }

    @Test
    void sharedCapRefuses() {
        caps("2", "5");
        granted(grant(credential(activeAccount()), new BigDecimal("1.5"), null));
        var credential = credential(account);

        assertThat(grant(credential, ONE, null)).isEqualTo(refused(PersonalGrant.Reason.CAPACITY));
        assertThat(grant(credential, new BigDecimal("0.5"), null))
                .as("the last half dollar still fits")
                .isInstanceOf(PersonalGrant.Granted.class);
    }

    @Test
    void accountShareRefuses() {
        caps("100", "1");
        granted(grant(credential(account), new BigDecimal("0.75"), null));

        assertThat(grant(credential(account), new BigDecimal("0.5"), null))
                .isEqualTo(refused(PersonalGrant.Reason.CAPACITY));
        assertThat(grant(credential(activeAccount()), new BigDecimal("0.5"), null))
                .as("another account has its own share")
                .isInstanceOf(PersonalGrant.Granted.class);
    }

    // Row 14: the grant and the decision 9 reuse.

    @Test
    void grantWritesOpenPersonalRow() {
        var credential = credential(account);

        UUID call = granted(grant(credential, new BigDecimal("0.0000001"), null));

        var row = row(call);
        assertThat(row)
                .containsEntry("call_state", "OPEN")
                .containsEntry("source_type", "PERSONAL_CONVERSATION")
                .containsEntry("source_id", credential.attemptId())
                .containsEntry("source_attempt", 1)
                .containsEntry("lease_epoch", 1)
                .containsEntry("payer_account_id", account)
                .containsEntry("funding_source", "INSTANCE")
                .containsEntry("pricing_state", "PRICED")
                .containsEntry("applied_price_id", credential.route().priceId())
                .containsEntry("applied_instance_model_id", cloud.getId())
                .containsEntry("model", cloud.getUpstreamModelId());
        assertThat(row.get("workspace_id")).isNull();
        assertThat((BigDecimal) row.get("cost_bound_usd"))
                .as("rounded up to the ledger's scale")
                .isEqualByComparingTo("0.000001");
        assertThat(row.get("occurred_at")).isEqualTo(row.get("started_at"));
        assertThat(instant(row, "settle_after"))
                .isEqualTo(instant(row, "occurred_at").plus(ModelAssignmentLimits.CONVERSATION_CALL_CEILING));
    }

    @Test
    void sameMonthReuseCountsOnce() {
        caps("100", "1");
        var credential = credential(account);
        UUID call = granted(grant(credential, ONE, null));

        assertThat(grant(credential, ONE, call)).isEqualTo(new PersonalGrant.Granted(call));
        assertThat(grant(credential, new BigDecimal("0.5"), call))
                .as("a smaller resend keeps the held bound")
                .isEqualTo(new PersonalGrant.Granted(call));
        assertThat((BigDecimal) row(call).get("cost_bound_usd")).isEqualByComparingTo("1");
        assertThat(callsOf(credential)).isEqualTo(1);
    }

    /** v4-1: a $2 resend on a $1 hold records the $2 that it checked, so a $1 grant against a $2 share refuses. */
    @Test
    void largerResendRaisesBound() {
        caps("100", "2");
        var credential = credential(account);
        UUID call = granted(grant(credential, ONE, null));

        assertThat(grant(credential, BigDecimal.TWO, call)).isEqualTo(new PersonalGrant.Granted(call));
        assertThat((BigDecimal) row(call).get("cost_bound_usd")).isEqualByComparingTo("2");

        assertThat(grant(credential(account), ONE, null)).isEqualTo(refused(PersonalGrant.Reason.CAPACITY));
    }

    @Test
    void acrossMonthSettlesAndReReserves() {
        caps("100", "1");
        var credential = credential(account);
        UUID lastMonth = granted(grant(credential, ONE, null));
        jdbc.update(
                "UPDATE llm_usage_event SET occurred_at = (date_trunc('month', timezone('UTC', now())) - interval '1"
                        + " hour') AT TIME ZONE 'UTC', started_at = (date_trunc('month', timezone('UTC', now()))"
                        + " - interval '1 hour') AT TIME ZONE 'UTC' WHERE id = ?",
                lastMonth);

        UUID resend = granted(grant(credential, ONE, lastMonth));

        assertThat(resend).isNotEqualTo(lastMonth);
        assertThat(row(lastMonth))
                .as("the refused send of last month ends at no cost")
                .containsEntry("call_state", "ENDED")
                .satisfies(row -> assertThat((BigDecimal) row.get("cost_usd")).isZero());
        assertThat(row(resend)).containsEntry("call_state", "OPEN");
        assertThat((BigDecimal) row(resend).get("cost_bound_usd")).isEqualByComparingTo("1");
        assertThat(grant(credential(account), new BigDecimal("0.01"), null))
                .as("the resend holds this month's whole share")
                .isEqualTo(refused(PersonalGrant.Reason.CAPACITY));
    }

    /** Decision 9 reaches back one month: an older row names no send that this resend repeats. */
    @Test
    void reuseOlderThanLastMonthRefuses() {
        var credential = credential(account);
        UUID older = granted(grant(credential, ONE, null));
        jdbc.update(
                "UPDATE llm_usage_event SET occurred_at = (date_trunc('month', timezone('UTC', now())) - interval '1"
                        + " month' - interval '1 hour') AT TIME ZONE 'UTC', started_at = (date_trunc('month',"
                        + " timezone('UTC', now())) - interval '1 month' - interval '1 hour') AT TIME ZONE 'UTC'"
                        + " WHERE id = ?",
                older);

        assertThat(grant(credential, ONE, older)).isEqualTo(refused(PersonalGrant.Reason.UNBOUNDED));
        assertThat(row(older)).as("left to the sweeper").containsEntry("call_state", "OPEN");
        assertThat(callsOf(credential)).isEqualTo(1);
    }

    /** A month's caps count only that month's spend: last month's full share leaves this month's whole. */
    @Test
    void lastMonthSpendDoesNotCount() {
        caps("1", "1");
        UUID lastMonth = granted(grant(credential(account), ONE, null));
        jdbc.update(
                "UPDATE llm_usage_event SET occurred_at = (date_trunc('month', timezone('UTC', now())) - interval '1"
                        + " hour') AT TIME ZONE 'UTC', started_at = (date_trunc('month', timezone('UTC', now()))"
                        + " - interval '1 hour') AT TIME ZONE 'UTC' WHERE id = ?",
                lastMonth);

        assertThat(grant(credential(account), ONE, null)).isInstanceOf(PersonalGrant.Granted.class);
    }

    // Interleavings: two real transactions.

    @Test
    void lastSlotAcrossAccounts() throws Exception {
        caps("1", "5");
        var first = credential(account);
        var second = credential(activeAccount());

        List<PersonalGrant> results = race(first, second);

        assertThat(results).filteredOn(PersonalGrant.Granted.class::isInstance).hasSize(1);
        assertThat(results).contains(refused(PersonalGrant.Reason.CAPACITY));
    }

    @Test
    void lastSlotSameAccount() throws Exception {
        caps("100", "1");

        List<PersonalGrant> results = race(credential(account), credential(account));

        assertThat(results).filteredOn(PersonalGrant.Granted.class::isInstance).hasSize(1);
        assertThat(results).contains(refused(PersonalGrant.Reason.CAPACITY));
    }

    @Test
    void withdrawalBeforeGrant() throws Exception {
        var credential = credential(account);
        try (var withdrawal =
                hold(() -> jdbc.update("UPDATE account SET ai_personal_scope_at = NULL WHERE id = ?", account))) {
            var pending = CompletableFuture.supplyAsync(
                    OrganizationJobs.captureSupplier(() -> grant(credential, ONE, null)), threads);
            awaitWaiting("FROM account WHERE id");
            withdrawal.commit();

            assertThat(pending.get(30, TimeUnit.SECONDS)).isEqualTo(refused(PersonalGrant.Reason.CONSENT_CHANGED));
        }
        assertThat(callsOf(credential)).isZero();
    }

    @Test
    void withdrawalAfterGrant() throws Exception {
        var credential = credential(account);
        CompletableFuture<PersonalGrant> pending;
        CompletableFuture<Integer> withdrawal;
        try (var settingsHeld = hold(() -> jdbc.queryForList("SELECT id FROM instance_llm_settings FOR UPDATE"))) {
            // The grant holds the account row once it waits for the settings row, so the withdrawal waits for it.
            pending = CompletableFuture.supplyAsync(
                    OrganizationJobs.captureSupplier(() -> grant(credential, ONE, null)), threads);
            awaitWaiting("instance_llm_settings");
            withdrawal = CompletableFuture.supplyAsync(
                    OrganizationJobs.captureSupplier(
                            () -> jdbc.update("UPDATE account SET ai_personal_scope_at = NULL WHERE id = ?", account)),
                    threads);
            awaitWaiting("UPDATE account SET ai_personal_scope_at");
            settingsHeld.commit();
        }
        UUID call = granted(pending.get(30, TimeUnit.SECONDS));
        assertThat(withdrawal.get(30, TimeUnit.SECONDS)).isEqualTo(1);

        assertThat(row(call)).as("the granted call stays billable").containsEntry("call_state", "OPEN");
        assertThat(inTransaction(() -> admission.authorizeResult(credential.route())))
                .isEqualTo(PersonalResultAuthority.CONSENT_CHANGED);
        assertThat(grant(credential, ONE, null)).isEqualTo(refused(PersonalGrant.Reason.CONSENT_CHANGED));
    }

    @Test
    void reassignmentMidAttempt() throws Exception {
        var credential = credential(account);
        granted(grant(credential, ONE, null));
        LlmModel next = model(LlmDataOperator.PROVIDER);
        try (var edit = hold(() -> {
            jdbc.queryForList("SELECT id FROM instance_llm_settings FOR UPDATE");
            jdbc.update("UPDATE personal_model_assignment SET llm_model_id = ? WHERE tier = 'CLOUD'", next.getId());
        })) {
            var pending = CompletableFuture.supplyAsync(
                    OrganizationJobs.captureSupplier(() -> grant(credential, ONE, null)), threads);
            awaitWaiting("instance_llm_settings");
            edit.commit();

            assertThat(pending.get(30, TimeUnit.SECONDS)).isEqualTo(refused(PersonalGrant.Reason.OPERATOR_STOPPED));
        }
        assertThat(credential(account).route().modelId()).as("a new attempt").isEqualTo(next.getId());
        assertThat(inTransaction(() -> admission.authorizeResult(credential.route())))
                .as("the granted calls ran on a valid route")
                .isEqualTo(PersonalResultAuthority.AUTHORIZED);
    }

    /**
     * The grant samples its clock after its locks: a grant that waited for the settings row is dated after the holder
     * committed, never at its transaction's start, which can lie in the month before.
     */
    @Test
    void monthBoundary() throws Exception {
        var credential = credential(account);
        Instant released;
        CompletableFuture<PersonalGrant> pending;
        try (var settingsHeld = hold(() -> jdbc.queryForList("SELECT id FROM instance_llm_settings FOR UPDATE"))) {
            pending = CompletableFuture.supplyAsync(
                    OrganizationJobs.captureSupplier(() -> grant(credential, ONE, null)), threads);
            awaitWaiting("instance_llm_settings");
            released = Objects.requireNonNull(jdbc.queryForObject("SELECT clock_timestamp()", Timestamp.class))
                    .toInstant();
            settingsHeld.commit();
        }
        UUID call = granted(pending.get(30, TimeUnit.SECONDS));

        assertThat(instant(row(call), "occurred_at")).isAfterOrEqualTo(released);
    }

    private static final BigDecimal ONE = BigDecimal.ONE;

    /** The grant with a stub lease bean, in its own transaction, as the adapter runs it. */
    private PersonalGrant grant(
            PersonalAttemptCredential credential, @Nullable BigDecimal bound, @Nullable UUID reuse) {
        var grants = grants(ignored -> leaseHeld.get());
        return inTransaction(() -> grants.grant(credential, bound, reuse));
    }

    /** Admission on this context's beans, with the model call that {@code beans} hold, if any. */
    private PersonalModelAdmissionAdapter adapter(StaticListableBeanFactory beans) {
        return new PersonalModelAdmissionAdapter(
                removals,
                consents,
                settingsService,
                assignments,
                prices,
                dispatchGrant,
                usage,
                ownCalls,
                budgets,
                beans.getBeanProvider(RunModelCalls.class),
                new SimpleMeterRegistry());
    }

    private PersonalDispatchGrant grants(@Nullable PersonalAttemptLeases leases) {
        var beans = new StaticListableBeanFactory();
        if (leases != null) beans.addBean("leases", leases);
        return new PersonalDispatchGrant(
                removals,
                accounts,
                beans.getBeanProvider(PersonalAttemptLeases.class),
                settings,
                assignments,
                models,
                prices,
                usage,
                ownCalls,
                recorder);
    }

    /** A new attempt of the account, admitted now, under its first claim. */
    private PersonalAttemptCredential credential(long accountId) {
        var route = ((PersonalAdmission.Admitted) inTransaction(() -> admission.admit(accountId))).route();
        return new PersonalAttemptCredential(accountId, UUID.randomUUID(), 1, UUID.randomUUID(), route);
    }

    /** Both grants wait for the settings row, which another transaction holds, then race for it. */
    private List<PersonalGrant> race(PersonalAttemptCredential first, PersonalAttemptCredential second)
            throws Exception {
        CompletableFuture<PersonalGrant> one;
        CompletableFuture<PersonalGrant> two;
        try (var settingsHeld = hold(() -> jdbc.queryForList("SELECT id FROM instance_llm_settings FOR UPDATE"))) {
            one = CompletableFuture.supplyAsync(
                    OrganizationJobs.captureSupplier(() -> grant(first, ONE, null)), threads);
            two = CompletableFuture.supplyAsync(
                    OrganizationJobs.captureSupplier(() -> grant(second, ONE, null)), threads);
            awaitWaiting("instance_llm_settings", 2);
            settingsHeld.commit();
        }
        return List.of(one.get(30, TimeUnit.SECONDS), two.get(30, TimeUnit.SECONDS));
    }

    /** Another transaction that runs {@code work} and keeps its locks until {@link Held#commit}. */
    private Held hold(Runnable work) throws Exception {
        var held = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var done = CompletableFuture.runAsync(
                OrganizationJobs.capture(
                        () -> new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
                            work.run();
                            held.countDown();
                            await(release);
                        })),
                threads);
        if (!held.await(30, TimeUnit.SECONDS)) throw new IllegalStateException("The holder did not take its locks");
        return new Held(release, done);
    }

    private record Held(CountDownLatch release, CompletableFuture<Void> done) implements AutoCloseable {
        void commit() throws Exception {
            release.countDown();
            done.get(30, TimeUnit.SECONDS);
        }

        @Override
        public void close() {
            release.countDown();
        }
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(30, TimeUnit.SECONDS)) throw new IllegalStateException("The latch was never released");
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(interrupted);
        }
    }

    private void awaitWaiting(String statement) {
        awaitWaiting(statement, 1);
    }

    /** Until {@code sessions} statements that contain {@code statement} wait for a lock. */
    private void awaitWaiting(String statement, int sessions) {
        Awaitility.await()
                .atMost(Duration.ofSeconds(20))
                .until(() -> Objects.requireNonNull(jdbc.queryForObject(
                                "SELECT count(*) FROM pg_stat_activity WHERE wait_event_type = 'Lock' AND query LIKE ?",
                                Long.class,
                                "%" + statement + "%"))
                        >= sessions);
    }

    /** A finished personal call of {@code payer} whose cost nobody knows: no price and no bound. */
    private void unknownCall(long payer, String occurredAt) {
        jdbc.update(
                "INSERT INTO llm_usage_event (id, workspace_id, job_type, source_type, source_id, source_attempt,"
                        + " model_kind, model, cost_usd, pricing_state, initial_pricing_state, funding_source,"
                        + " call_state, payer_account_id, started_at, occurred_at) VALUES (?, NULL,"
                        + " 'PERSONAL_CONVERSATION', 'PERSONAL_CONVERSATION', ?, 1, 'CHAT', 'unknown', NULL, 'UNPRICED',"
                        + " 'UNPRICED', 'INSTANCE', 'ENDED', ?, " + occurredAt + ", " + occurredAt + ")",
                UUID.randomUUID(),
                UUID.randomUUID(),
                payer);
    }

    private void caps(String shared, String share) {
        jdbc.update(
                "UPDATE llm_budget SET monthly_usd = CAST(? AS numeric),"
                        + " account_limit_usd = CAST(? AS numeric) WHERE purse = 'PERSONAL'",
                shared,
                share);
    }

    private long callsOf(PersonalAttemptCredential credential) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT count(*) FROM llm_usage_event WHERE source_id = ?", Long.class, credential.attemptId()));
    }

    private Map<String, @Nullable Object> row(UUID call) {
        return jdbc.queryForMap("SELECT * FROM llm_usage_event WHERE id = ?", call);
    }

    private static Instant instant(Map<String, @Nullable Object> row, String column) {
        return ((Timestamp) Objects.requireNonNull(row.get(column))).toInstant();
    }

    private double count(String result) {
        return meters.counter(AgentMetrics.LLM_PERSONAL_GRANTS, "result", result)
                .count();
    }

    private static UUID granted(PersonalGrant grant) {
        assertThat(grant).isInstanceOf(PersonalGrant.Granted.class);
        return ((PersonalGrant.Granted) grant).callId();
    }

    private static PersonalGrant refused(PersonalGrant.Reason reason) {
        return new PersonalGrant.Refused(reason);
    }

    private <T> T inTransaction(Supplier<T> work) {
        return Objects.requireNonNull(new TransactionTemplate(transactionManager).execute(status -> work.get()));
    }

    private LlmModel model(LlmDataOperator operator) {
        var connection = connections.save(LlmCatalogTestFixtures.connection("personal-" + System.nanoTime()));
        LlmModel model = LlmCatalogTestFixtures.model(connection, "personal-" + System.nanoTime(), "personal-test");
        model.setDataHandling(DataHandlingFacts.of(operator, null));
        model.setContextWindow(100_000);
        model.setMaxOutputTokens(4_000);
        model = models.save(model);
        price(model, BigDecimal.ONE, Instant.now());
        return model;
    }

    /** A price row with every rate at {@code rate} dollars for each million tokens. */
    private void price(LlmModel model, BigDecimal rate, Instant from) {
        LlmModelPrice price = new LlmModelPrice();
        price.setModel(model);
        price.setPricingMode(PricingMode.PRICED);
        price.setPer1mInputUsd(rate);
        price.setPer1mOutputUsd(rate);
        price.setPer1mCacheReadUsd(rate);
        price.setPer1mCacheWriteUsd(rate);
        price.setEffectiveFrom(from);
        prices.save(price);
    }
}
