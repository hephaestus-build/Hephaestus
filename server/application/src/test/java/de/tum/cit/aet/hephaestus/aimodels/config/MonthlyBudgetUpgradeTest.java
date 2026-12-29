package de.tum.cit.aet.hephaestus.aimodels.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auditlog.AuditLog;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AiChoice;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.CommittedConsentQuery;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.CommittedConsentQuery.Consent;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.agentruns.run.model.ModelRoute;
import de.tum.cit.aet.hephaestus.agentruns.run.model.ModelTarget;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelCalls;
import de.tum.cit.aet.hephaestus.agentruns.run.personal.PersonalAttemptCredential;
import de.tum.cit.aet.hephaestus.agentruns.run.personal.PersonalAttemptLeases;
import de.tum.cit.aet.hephaestus.agentruns.run.personal.PersonalGrant;
import de.tum.cit.aet.hephaestus.agentruns.run.personal.PersonalRoute;
import de.tum.cit.aet.hephaestus.agentruns.spi.UsagePricingState;
import de.tum.cit.aet.hephaestus.agentruns.usage.UsageFundingSource;
import de.tum.cit.aet.hephaestus.aimodels.catalog.DataHandlingFacts;
import de.tum.cit.aet.hephaestus.aimodels.catalog.InstanceLlmSettings;
import de.tum.cit.aet.hephaestus.aimodels.catalog.InstanceLlmSettingsRepository;
import de.tum.cit.aet.hephaestus.aimodels.catalog.InstanceLlmSettingsRepository.PersonalCaps;
import de.tum.cit.aet.hephaestus.aimodels.catalog.InstanceLlmSettingsService;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmDataOperator;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmModelPrice;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmModelPriceRepository;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmModelRepository;
import de.tum.cit.aet.hephaestus.aimodels.catalog.PricingMode;
import de.tum.cit.aet.hephaestus.aimodels.usage.LlmBudget;
import de.tum.cit.aet.hephaestus.aimodels.usage.LlmBudgetRepository;
import de.tum.cit.aet.hephaestus.aimodels.usage.LlmBudgetService;
import de.tum.cit.aet.hephaestus.aimodels.usage.LlmUsageEventRepository;
import de.tum.cit.aet.hephaestus.aimodels.usage.LlmUsageRecorder;
import de.tum.cit.aet.hephaestus.aimodels.usage.ModelCharges;
import de.tum.cit.aet.hephaestus.aimodels.usage.UsageSourceType;
import de.tum.cit.aet.hephaestus.aimodels.usage.WorkspaceBudgets;
import de.tum.cit.aet.hephaestus.platform.persistence.PracticeMigrationFixture;
import de.tum.cit.aet.hephaestus.testconfig.LlmCatalogTestFixtures;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import de.tum.cit.aet.hephaestus.testconfig.TestDatabaseCleanup;
import de.tum.cit.aet.hephaestus.workspaces.contract.DataHandlingTier;
import de.tum.cit.aet.hephaestus.workspaces.contract.Workspaces;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSummaryQuery;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.data.jpa.repository.Query;
import org.springframework.jdbc.core.DataClassRowMapper;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/**
 * Each budget choice of the release before the monthly totals keeps its value, and the next call gets the same answer.
 * The expected answers are those of that release. The decisions run on the upgraded database with the statements of the
 * repositories.
 */
@Tag("database")
class MonthlyBudgetUpgradeTest {
    private static final String CHANGELOG = "-feat-monthly-model-budgets.xml";
    private static final long FIRST = 986100;
    private static final long MODEL = 986201;
    private static final long CONNECTION = 986202;
    private static final long PRICE = 986203;
    private static final long ACCOUNT = 986204;

    /** Every way to store the choice of one budget, what the calls of this month cost, and what the next call gets. */
    private record Choice(@Nullable String amount, @Nullable String origin, String spent, Answers answers) {}

    /**
     * @param paid a call of at most $0.10
     * @param large a call of at most $12.51
     * @param unbounded a paid call that nothing bounds
     * @param free a call of a free model
     * @param modelTest an admin's test of a model, of at most $0.10
     * @param review whether a review with a paid model can start
     */
    private record Answers(String paid, String large, String unbounded, String free, String modelTest, String review) {}

    private static final Answers NO_LIMIT = new Answers("FITS", "FITS", "FITS", "FITS", "FITS", "NONE");
    private static final Answers WITHIN = new Answers("FITS", "EXHAUSTED", "UNBOUNDED", "FITS", "FITS", "NONE");
    private static final Answers PAUSED =
            new Answers("EXHAUSTED", "EXHAUSTED", "UNBOUNDED", "EXHAUSTED", "EXHAUSTED", "EXHAUSTED");

    private static final List<Choice> CHOICES = List.of(
            new Choice("12.50", null, "0", WITHIN),
            new Choice(
                    "12.50",
                    null,
                    "12.45",
                    new Answers("EXHAUSTED", "EXHAUSTED", "UNBOUNDED", "FITS", "EXHAUSTED", "NONE")),
            new Choice("12.50", null, "12.50", PAUSED),
            // An amount wins over the origin beside it.
            new Choice("12.50", "UPGRADE", "0", WITHIN),
            new Choice("0.00", null, "0", PAUSED),
            new Choice(null, "ADMIN", "12.45", NO_LIMIT),
            new Choice(null, "UPGRADE", "12.45", NO_LIMIT),
            new Choice(
                    null,
                    null,
                    "0",
                    new Answers("NOT_CHOSEN", "NOT_CHOSEN", "NOT_CHOSEN", "FITS", "FITS", "NOT_CHOSEN")));

    @Test
    void shouldKeepEachWorkspaceChoiceAndItsEffectOnTheNextCall() throws Exception {
        var database = TestDatabaseCleanup.createDatabase("budget_choice_effect");
        PracticeMigrationFixture.upgradeBefore(database, "prod", CHANGELOG);
        var jdbc = jdbc(database);
        // An instance whose last upgrade left the installation without a limit.
        jdbc.getJdbcOperations().update("DELETE FROM llm_budget");
        jdbc.getJdbcOperations()
                .update("INSERT INTO llm_budget(purse, origin, version) VALUES ('INSTALLATION', 'UPGRADE', 7)");
        for (int i = 0; i < CHOICES.size(); i++)
            seed(jdbc, FIRST + i, choice(UsageFundingSource.INSTANCE, i), choice(UsageFundingSource.WORKSPACE, i));

        PostgreSQLTestContainer.migrateDatabase(database, "prod");

        assertThat(jdbc.getJdbcOperations().queryForMap("""
                        SELECT workspace_id, monthly_usd, origin, account_limit_usd, version FROM llm_budget
                        WHERE purse = 'INSTALLATION'
                        """))
                .containsEntry("workspace_id", null)
                .containsEntry("monthly_usd", null)
                .containsEntry("origin", "UPGRADE")
                .containsEntry("account_limit_usd", null)
                .containsEntry("version", 7L);
        var service = budgetService(jdbc);
        for (var purse : UsageFundingSource.values()) {
            for (int i = 0; i < CHOICES.size(); i++)
                assertThat(read(jdbc, service, FIRST + i, purse))
                        .as("%s budget %s", purse, i)
                        .isEqualTo(choice(purse, i));
        }
    }

    /** The two budgets of a workspace differ, so an exchange of them cannot pass. */
    private static Choice choice(UsageFundingSource purse, int workspace) {
        int shift = purse == UsageFundingSource.INSTANCE ? 0 : 3;
        return CHOICES.get((workspace + shift) % CHOICES.size());
    }

    private static void seed(NamedParameterJdbcTemplate jdbc, long workspace, Choice instance, Choice own) {
        jdbc.getJdbcOperations()
                .update(
                        """
                INSERT INTO workspace(id, account_login, account_type, display_name, slug, status,
                    monthly_llm_budget_usd, monthly_llm_budget_unlimited_origin,
                    monthly_byo_llm_budget_usd, monthly_byo_llm_budget_unlimited_origin)
                VALUES (?, 'effect', 'ORG', 'Effect', ?, 'ACTIVE', ?::numeric, ?, ?::numeric, ?)
                """,
                        workspace,
                        "effect-" + workspace,
                        instance.amount(),
                        instance.origin(),
                        own.amount(),
                        own.origin());
        jdbc.getJdbcOperations().update("""
                INSERT INTO llm_usage_event(id, workspace_id, job_type, source_type, source_id, model_kind, pricing_state,
                    initial_pricing_state, funding_source, call_state, cost_usd, started_at, occurred_at)
                SELECT gen_random_uuid(), ?, 'MENTOR_ATTEMPT', 'MENTOR_ATTEMPT', gen_random_uuid(), 'CHAT', 'PRICED',
                    'PRICED', funding, 'ENDED', cost, now(), now()
                FROM (VALUES ('INSTANCE', ?::numeric), ('WORKSPACE', ?::numeric)) spent(funding, cost)
                """, workspace, instance.spent(), own.spent());
    }

    private static Choice read(
            NamedParameterJdbcTemplate jdbc, LlmBudgetService service, long workspace, UsageFundingSource purse) {
        var row = jdbc.queryForMap(
                "SELECT monthly_usd::text, origin, trim_scale(confirmed_usd)::text AS spent FROM llm_budget"
                        + " WHERE workspace_id = :workspace AND purse = :purse",
                Map.of("workspace", workspace, "purse", purse.name()));
        var spent = new BigDecimal((String) Objects.requireNonNull(row.get("spent")));
        var answers = new Answers(
                hold(service, workspace, purse, UsageSourceType.MENTOR_ATTEMPT, UsagePricingState.PRICED, "0.10"),
                hold(service, workspace, purse, UsageSourceType.MENTOR_ATTEMPT, UsagePricingState.PRICED, "12.51"),
                hold(service, workspace, purse, UsageSourceType.MENTOR_ATTEMPT, UsagePricingState.PRICED, null),
                hold(service, workspace, purse, UsageSourceType.MENTOR_ATTEMPT, UsagePricingState.NO_CHARGE, "0"),
                hold(service, workspace, purse, UsageSourceType.PROBE, UsagePricingState.PRICED, "0.10"),
                service.verdict(
                                workspace,
                                new ModelRoute(workspace, 1, purse, DataHandlingTier.CLOUD, ModelTarget.NONE))
                        .name());
        return new Choice(
                (String) row.get("monthly_usd"),
                (String) row.get("origin"),
                spent.signum() == 0 ? "0" : spent.setScale(2).toPlainString(),
                answers);
    }

    private static String hold(
            LlmBudgetService service,
            long workspace,
            UsageFundingSource purse,
            UsageSourceType source,
            UsagePricingState pricing,
            @Nullable String bound) {
        return service.hold(workspace, source, purse, pricing, bound == null ? null : new BigDecimal(bound))
                .name();
    }

    /** The real decision. Only the transport of the repository statements is a stand-in. */
    private static LlmBudgetService budgetService(NamedParameterJdbcTemplate jdbc) {
        var budgets = mock(LlmBudgetRepository.class);
        var balance = new DataClassRowMapper<>(LlmBudget.Balance.class);
        when(budgets.balances(anyLong()))
                .thenAnswer(call -> jdbc.query(
                        statement(LlmBudgetRepository.class, "balances"),
                        Map.of("workspaceId", call.getArgument(0)),
                        balance));
        when(budgets.lockBudget(anyLong(), anyString()))
                .thenAnswer(call -> jdbc
                        .queryForList(
                                statement(LlmBudgetRepository.class, "lockBudget"),
                                Map.of("workspaceId", call.getArgument(0), "purse", call.getArgument(1)),
                                String.class)
                        .stream()
                        .findFirst());
        when(budgets.balance(anyLong(), anyString()))
                .thenAnswer(call -> jdbc
                        .query(
                                statement(LlmBudgetRepository.class, "balance"),
                                Map.of("workspaceId", call.getArgument(0), "purse", call.getArgument(1)),
                                balance)
                        .stream()
                        .findFirst());
        return new LlmBudgetService(
                budgets,
                new WorkspaceBudgets(
                        budgets,
                        mock(InstanceLlmSettingsService.class),
                        mock(WorkspaceSummaryQuery.class),
                        mock(Workspaces.class),
                        mock(OwnerScope.class)),
                mock(ModelCharges.class));
    }

    /** Both limits of personal conversations, and what a person sees and gets for a call of $1.00 and of $5.01. */
    private record Limits(@Nullable String all, @Nullable String person, String offered, String call, String large) {}

    private static final List<Limits> LIMITS = List.of(
            new Limits("100.00", "5.00", "READY", "GRANTED", "CAPACITY"),
            new Limits(null, null, "NOT_SET_UP", "OPERATOR_STOPPED", "OPERATOR_STOPPED"),
            new Limits("100.00", null, "NOT_SET_UP", "OPERATOR_STOPPED", "OPERATOR_STOPPED"),
            // A zero pauses the calls. The person can still ask.
            new Limits("0.00", "5.00", "READY", "OPERATOR_STOPPED", "OPERATOR_STOPPED"),
            new Limits("100.00", "0.00", "READY", "OPERATOR_STOPPED", "OPERATOR_STOPPED"));

    @Test
    void shouldKeepBothPersonalLimitsAndTheirEffectOnTheNextCall() throws Exception {
        var before = TestDatabaseCleanup.createDatabase("personal_limit_before");
        PracticeMigrationFixture.upgradeBefore(before, "prod", CHANGELOG);
        List<Limits> after = new ArrayList<>();
        for (int i = 0; i < LIMITS.size(); i++) {
            var limits = LIMITS.get(i);
            var database = TestDatabaseCleanup.copyDatabase("personal_limit_" + i, before);
            var jdbc = jdbc(database);
            jdbc.getJdbcOperations().update("""
                    INSERT INTO instance_llm_settings(id, allow_workspace_connections, personal_monthly_budget_usd,
                        personal_account_monthly_budget_usd) VALUES (1, true, ?::numeric, ?::numeric)
                    ON CONFLICT (id) DO UPDATE SET personal_monthly_budget_usd = excluded.personal_monthly_budget_usd,
                        personal_account_monthly_budget_usd = excluded.personal_account_monthly_budget_usd
                    """, limits.all(), limits.person());
            PostgreSQLTestContainer.migrateDatabase(database, "prod");
            after.add(personal(jdbc));
        }
        assertThat(after).containsExactlyElementsOf(LIMITS);

        // The settings row is absent until the first change on an instance that was never set up.
        var database = TestDatabaseCleanup.copyDatabase("personal_limit_no_settings", before);
        jdbc(database).getJdbcOperations().update("DELETE FROM instance_llm_settings");
        PostgreSQLTestContainer.migrateDatabase(database, "prod");
        assertThat(personal(jdbc(database)))
                .isEqualTo(new Limits(null, null, "NOT_SET_UP", "OPERATOR_STOPPED", "OPERATOR_STOPPED"));
    }

    private static Limits personal(NamedParameterJdbcTemplate jdbc) {
        var row = jdbc.getJdbcOperations()
                .queryForMap(
                        "SELECT monthly_usd::text, account_limit_usd::text FROM llm_budget WHERE purse = 'PERSONAL'");
        var admission = personalAdmission(jdbc);
        return new Limits(
                (String) row.get("monthly_usd"),
                (String) row.get("account_limit_usd"),
                admission.status(ACCOUNT).name(),
                grant(admission, "1.00"),
                grant(admission, "5.01"));
    }

    private static String grant(PersonalModelAdmissionAdapter admission, String bound) {
        var route = new PersonalRoute(ACCOUNT, MODEL, CONNECTION, DataHandlingTier.CLOUD, PRICE, 100_000, 4_000);
        var credential = new PersonalAttemptCredential(ACCOUNT, UUID.randomUUID(), 1, UUID.randomUUID(), route);
        return switch (admission.grant(credential, new BigDecimal(bound), null)) {
            case PersonalGrant.Granted _ -> "GRANTED";
            case PersonalGrant.Refused refused -> refused.reason().name();
        };
    }

    /** One active person who chose cloud AI, one priced cloud model, and no call this month. */
    private static PersonalModelAdmissionAdapter personalAdmission(NamedParameterJdbcTemplate jdbc) {
        var settings = mock(InstanceLlmSettingsRepository.class);
        when(settings.findByIdForUpdate(InstanceLlmSettingsService.SINGLETON_ID))
                .thenAnswer(_ -> jdbc
                        .getJdbcOperations()
                        .query("SELECT id FROM instance_llm_settings WHERE id = 1", (_, _) -> new InstanceLlmSettings())
                        .stream()
                        .findFirst());
        when(settings.personalCaps())
                .thenAnswer(_ -> jdbc
                        .query(
                                statement(InstanceLlmSettingsRepository.class, "personalCaps"),
                                (row, _) -> new PersonalCaps(row.getBigDecimal(1), row.getBigDecimal(2)))
                        .stream()
                        .findFirst());
        when(settings.lockPersonalBudget())
                .thenAnswer(_ -> jdbc
                        .queryForList(
                                statement(InstanceLlmSettingsRepository.class, "lockPersonalBudget"),
                                Map.of(),
                                String.class)
                        .stream()
                        .findFirst());

        var connection = LlmCatalogTestFixtures.connection("upgrade");
        connection.setId(CONNECTION);
        var model = LlmCatalogTestFixtures.model(connection, "upgrade", "upgrade-model");
        model.setId(MODEL);
        model.setDataHandling(DataHandlingFacts.of(LlmDataOperator.PROVIDER, null));
        model.setContextWindow(100_000);
        model.setMaxOutputTokens(4_000);
        var price = new LlmModelPrice();
        price.setId(PRICE);
        price.setModel(model);
        price.setPricingMode(PricingMode.PRICED);
        price.setPer1mInputUsd(BigDecimal.ONE);
        price.setPer1mOutputUsd(BigDecimal.ONE);
        price.setPer1mCacheReadUsd(BigDecimal.ONE);
        price.setPer1mCacheWriteUsd(BigDecimal.ONE);
        var models = mock(LlmModelRepository.class);
        when(models.findById(MODEL)).thenReturn(Optional.of(model));
        var prices = mock(LlmModelPriceRepository.class);
        when(prices.findById(PRICE)).thenReturn(Optional.of(price));
        when(prices.findByModelIdAndEffectiveToIsNull(MODEL)).thenReturn(Optional.of(price));
        when(prices.findByModelIdInAndEffectiveToIsNull(List.of(MODEL))).thenReturn(List.of(price));
        var assignments = mock(PersonalModelAssignmentRepository.class);
        when(assignments.findAllWithModel())
                .thenReturn(List.of(new PersonalModelAssignment(DataHandlingTier.CLOUD, model, Instant.now())));
        when(assignments.slotModel(DataHandlingTier.CLOUD.name())).thenReturn(Optional.of(MODEL));
        when(assignments.shareModelAndConnection(MODEL, CONNECTION)).thenReturn(Optional.of(MODEL));

        var spend = mock(LlmUsageEventRepository.PersonalSpend.class);
        when(spend.getShared()).thenReturn(BigDecimal.ZERO);
        when(spend.getAccount()).thenReturn(BigDecimal.ZERO);
        var usage = mock(LlmUsageEventRepository.class);
        when(usage.databaseClock()).thenReturn(Instant.now());
        when(usage.personalSpend(anyLong(), any(), any())).thenReturn(spend);

        var removals = mock(Removals.class);
        when(removals.holdForAccount(anyLong(), any())).thenReturn(true);
        var consents = mock(CommittedConsentQuery.class);
        when(consents.committedConsent(ACCOUNT))
                .thenReturn(Optional.of(new Consent(Account.Status.ACTIVE, AiChoice.CLOUD, Instant.now())));
        var beans = new StaticListableBeanFactory();
        beans.addBean("leases", (PersonalAttemptLeases) _ -> true);
        beans.addBean("calls", mock(RunModelCalls.class));
        var grants = new PersonalDispatchGrant(
                removals,
                consents,
                beans.getBeanProvider(PersonalAttemptLeases.class),
                settings,
                assignments,
                models,
                prices,
                usage,
                mock(LlmUsageRecorder.class));
        return new PersonalModelAdmissionAdapter(
                removals,
                consents,
                new InstanceLlmSettingsService(settings, mock(AuditLog.class)),
                assignments,
                prices,
                grants,
                beans.getBeanProvider(RunModelCalls.class),
                new SimpleMeterRegistry());
    }

    private static String statement(Class<?> repository, String name) {
        var method = Arrays.stream(repository.getMethods())
                .filter(candidate -> candidate.getName().equals(name))
                .findFirst()
                .orElseThrow();
        return Objects.requireNonNull(AnnotatedElementUtils.findMergedAnnotation(method, Query.class))
                .value();
    }

    private static NamedParameterJdbcTemplate jdbc(TestDatabase database) {
        return new NamedParameterJdbcTemplate(
                new DriverManagerDataSource(database.jdbcUrl(), database.username(), database.password()));
    }
}
