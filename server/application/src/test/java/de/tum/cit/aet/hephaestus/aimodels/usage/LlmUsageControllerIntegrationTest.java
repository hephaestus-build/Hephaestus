package de.tum.cit.aet.hephaestus.aimodels.usage;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditEntityType;
import de.tum.cit.aet.hephaestus.accounts.auditlog.internal.ConfigAuditEvent;
import de.tum.cit.aet.hephaestus.accounts.auditlog.internal.ConfigAuditEventRepository;
import de.tum.cit.aet.hephaestus.agentruns.catalog.LlmApiProtocol;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunBand;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunKind;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.agentruns.spi.UsagePricingState;
import de.tum.cit.aet.hephaestus.agentruns.usage.UsageFundingSource;
import de.tum.cit.aet.hephaestus.aimodels.catalog.WorkspaceLlmConnection;
import de.tum.cit.aet.hephaestus.aimodels.catalog.WorkspaceLlmConnectionRepository;
import de.tum.cit.aet.hephaestus.aimodels.catalog.WorkspaceLlmModel;
import de.tum.cit.aet.hephaestus.aimodels.catalog.WorkspaceLlmModelRepository;
import de.tum.cit.aet.hephaestus.aimodels.usage.fx.FxRate;
import de.tum.cit.aet.hephaestus.aimodels.usage.fx.FxRateRepository;
import de.tum.cit.aet.hephaestus.platform.errors.ProblemType;
import de.tum.cit.aet.hephaestus.testconfig.QueryPlans;
import de.tum.cit.aet.hephaestus.testconfig.SqlRequestTrace;
import de.tum.cit.aet.hephaestus.testconfig.TestAuthUtils;
import de.tum.cit.aet.hephaestus.testconfig.WithAdminUser;
import de.tum.cit.aet.hephaestus.testconfig.WithMentorUser;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Membership;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionTemplate;

@Tag("integration")
class LlmUsageControllerIntegrationTest extends AbstractWorkspaceIntegrationTest {

    @BeforeEach
    void setUpAdminIdentity() {
        persistUser("admin");
    }

    @Autowired
    private WebTestClient webTestClient;

    @Autowired
    private LlmUsageEventRepository usageRepository;

    @Autowired
    private WorkspaceRepository workspaceRepository;

    @Autowired
    private ConfigAuditEventRepository configAuditEventRepository;

    @Autowired
    private FxRateRepository fxRateRepository;

    @Autowired
    private WorkspaceLlmConnectionRepository workspaceLlmConnectionRepository;

    @Autowired
    private WorkspaceLlmModelRepository workspaceLlmModelRepository;

    @Autowired
    private JdbcTemplate jdbc;

    private static final YearMonth CURRENT = YearMonth.now(ZoneOffset.UTC);
    private static final YearMonth PREVIOUS = CURRENT.minusMonths(1);

    @Test
    @WithAdminUser
    void shouldCountOnlyTheWorkspaceAndSelectedUtcDaysWhenReadingModelUsage() {
        var workspace = setupWorkspaceWithAdmin("period-usage");
        var measured = seedEvent(workspace, "PRACTICE_REVIEW", "1.25", PREVIOUS, 3);
        measured.setOccurredAt(Instant.parse(PREVIOUS.atDay(3) + "T13:42:00Z"));
        measured.setCacheReadTokens(25);
        measured.setCacheWriteTokens(15);
        measured.setReasoningTokens(7);
        usageRepository.save(measured);
        seedEvent(workspace, "PRACTICE_REVIEW", "2.00", PREVIOUS, 4);
        seedEvent(setupWorkspaceWithAdmin("period-other"), "PRACTICE_REVIEW", "8.00", PREVIOUS, 3);
        webTestClient
                .get()
                .uri(
                        "/workspaces/{slug}/llm/usage/period?from={from}&to={to}",
                        workspace.getWorkspaceSlug(),
                        PREVIOUS.atDay(3) + "T00:00:00Z",
                        PREVIOUS.atDay(4) + "T00:00:00Z")
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.totals.length()")
                .isEqualTo(1)
                .jsonPath("$.totals[0].confirmedUsd")
                .isEqualTo(1.25)
                .jsonPath("$.models.length()")
                .isEqualTo(1)
                .jsonPath("$.models[0].confirmedUsd")
                .isEqualTo(1.25)
                .jsonPath("$.models[0].inputTokens")
                .isEqualTo(100)
                .jsonPath("$.models[0].outputTokens")
                .isEqualTo(20)
                .jsonPath("$.models[0].cacheReadTokens")
                .isEqualTo(25)
                .jsonPath("$.models[0].cacheWriteTokens")
                .isEqualTo(15)
                .jsonPath("$.models[0].reasoningTokens")
                .isEqualTo(7)
                .jsonPath("$.models[0].day")
                .isEqualTo(PREVIOUS.atDay(3) + "T00:00:00Z")
                .jsonPath("$.models[0].operation")
                .exists()
                .jsonPath("$.models[0].funding")
                .isEqualTo("INSTANCE");
        webTestClient
                .get()
                .uri(
                        "/workspaces/{slug}/llm/usage/period?hourly=true&from={from}&to={to}",
                        workspace.getWorkspaceSlug(),
                        PREVIOUS.atDay(3) + "T00:00:00Z",
                        PREVIOUS.atDay(4) + "T00:00:00Z")
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.models[0].day")
                .isEqualTo(PREVIOUS.atDay(3) + "T13:00:00Z");
        webTestClient
                .get()
                .uri(
                        "/workspaces/{slug}/llm/usage/period?from=2022-01-01T00:00:00Z&to=2025-01-01T00:00:00Z",
                        workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isBadRequest()
                .expectBody(Void.class);
    }

    @Autowired
    private AgentRuns runs;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private SqlRequestTrace requests;

    @Autowired
    private QueryPlans plans;

    @Test
    @WithAdminUser
    void shouldGroupMentoringCallsByAccountWithoutReadingConversationContent() {
        var workspace = setupWorkspaceWithAdmin("usage-people");
        var turn = usageTurn(workspace, "Zoe");
        var event = seedEvent(workspace, "CONVERSATION_TURN", "1.25", PREVIOUS, 3, turn);
        event.setCacheReadTokens(25);
        event.setCacheWriteTokens(15);
        event.setReasoningTokens(7);
        usageRepository.save(event);
        String period = "?from=" + PREVIOUS.atDay(3) + "T00:00:00Z&to=" + PREVIOUS.atDay(4) + "T00:00:00Z";
        String base = "/workspaces/" + workspace.getWorkspaceSlug() + "/llm/usage/";
        String url = base + "mentoring" + period;
        var small = requests.measure(
                webTestClient,
                client -> client.get()
                        .uri(url)
                        .headers(TestAuthUtils.withCurrentUser())
                        .exchange()
                        .expectStatus()
                        .isOk()
                        .expectBody()
                        .jsonPath("$.rows.length()")
                        .isEqualTo(1));
        seedEvent(workspace, "CONVERSATION_TURN", "0.75", PREVIOUS, 3, turn);
        seedEvent(workspace, "CONVERSATION_TURN", "0.50", PREVIOUS, 3, usageTurn(workspace, "Ada"));
        seedEvent(workspace, "MENTOR_ATTEMPT", "1.00", PREVIOUS, 3);
        seedUnpricedEvent(workspace, "CONVERSATION_TURN", PREVIOUS, 3);
        seedEvent(workspace, "CONVERSATION_TURN", "8.00", PREVIOUS, 4);
        seedEvent(workspace, "PRACTICE_REVIEW", "9.00", PREVIOUS, 3);

        var larger = requests.measure(
                webTestClient,
                client -> client.get()
                        .uri(url)
                        .headers(TestAuthUtils.withCurrentUser())
                        .exchange()
                        .expectStatus()
                        .isOk()
                        .expectBody()
                        .jsonPath("$.total.confirmedUsd")
                        .isEqualTo(3.5)
                        .jsonPath("$.total.runs")
                        .isEqualTo(4)
                        .jsonPath("$.total.unmeasured")
                        .isEqualTo(1)
                        .jsonPath("$.rows.length()")
                        .isEqualTo(4)
                        .jsonPath("$.rows[0].person")
                        .isEqualTo("Ada")
                        .jsonPath("$.rows[1].person")
                        .isEqualTo("Zoe")
                        .jsonPath("$.rows[1].runs")
                        .isEqualTo(1)
                        .jsonPath("$.rows[1].tokens")
                        .isEqualTo(280)
                        .jsonPath("$.rows[1].confirmedUsd")
                        .isEqualTo(2)
                        .jsonPath("$.rows[1].lastRun")
                        .isEqualTo(PREVIOUS.atDay(3) + "T01:00:00Z")
                        .jsonPath("$.rows[2].person")
                        .doesNotExist()
                        .jsonPath("$.rows[2].unmeasured")
                        .isEqualTo(1)
                        .jsonPath("$.rows[3].afterReview")
                        .isEqualTo(true)
                        .jsonPath("$.rows[3].person")
                        .doesNotExist()
                        .jsonPath("$.rows[3].confirmedUsd")
                        .isEqualTo(1)
                        .returnResult());
        assertThat(new String(Objects.requireNonNull(larger.value().getResponseBody()), StandardCharsets.UTF_8))
                .doesNotContain("private-question", turn.toString(), "accountId", "conversationId");
        assertThat(larger.statements()).isEqualTo(small.statements()).isLessThanOrEqualTo(9);
        assertThat(larger.sql())
                .filteredOn(sql -> sql.contains("llm_usage_event"))
                .hasSize(1);
        assertThat(larger.sql()).noneMatch(sql -> sql.contains("conversation_entry"));
        assertThat(plans.fullScans(larger.sql())).isEmpty();
        webTestClient
                .get()
                .uri(base + "period" + period)
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(PeriodUsageDTO.class)
                .value(usage -> assertThat(usage.models().stream()
                                .filter(row -> row.operation().equals("MENTORING"))
                                .map(PeriodUsageDTO.Model::confirmedUsd)
                                .reduce(BigDecimal.ZERO, BigDecimal::add))
                        .isEqualByComparingTo("3.50"));

        jdbc.update(
                "UPDATE account SET status = 'DELETED', deleted_at = now() WHERE id = (SELECT account_id FROM conversation_turn WHERE workspace_id = ? AND id = ?)",
                workspace.getId(),
                turn);
        webTestClient
                .get()
                .uri(url)
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.rows.length()")
                .isEqualTo(3)
                .jsonPath("$.rows[0].person")
                .isEqualTo("Ada")
                .jsonPath("$.rows[1].person")
                .doesNotExist()
                .jsonPath("$.rows[1].runs")
                .isEqualTo(2)
                .jsonPath("$.total.confirmedUsd")
                .isEqualTo(3.5);
    }

    private UUID usageTurn(Workspace workspace, String name) {
        var member = persistUser("usage-" + name);
        ensureMembership(workspace, member, Membership.WorkspaceRole.MEMBER);
        long account = accountId(member);
        var conversation = UUID.randomUUID();
        var turn = UUID.randomUUID();
        transactions.executeWithoutResult(status -> {
            var run = runs.enqueue(
                    workspace.getId(),
                    AgentRunKind.TURN,
                    AgentRunBand.INTERACTIVE,
                    "conversation:" + conversation,
                    Duration.ofMinutes(3));
            jdbc.update("UPDATE account SET display_name = ? WHERE id = ?", name, account);
            jdbc.update(
                    "INSERT INTO conversation(id,workspace_id,account_id,created_at,last_activity_at) VALUES (?,?,?,now(),now())",
                    conversation,
                    workspace.getId(),
                    account);
            jdbc.update("""
                INSERT INTO conversation_turn(id,workspace_id,conversation_id,account_id,request_id,status,surface,run_id,created_at)
                VALUES (?,?,?,?,?,'QUEUED','APP',?,now())
                """, turn, workspace.getId(), conversation, account, "private-question-" + turn, run.id());
        });
        return turn;
    }

    @ParameterizedTest
    @ValueSource(strings = {"period", "mentoring"})
    @WithMentorUser
    void shouldRefuseModelUsageToMembers(String report) {
        var member = persistUser("mentor");
        var workspace = setupWorkspaceWithAdmin("period-member");
        ensureMembership(workspace, member, Membership.WorkspaceRole.MEMBER);
        webTestClient
                .get()
                .uri("/workspaces/{slug}/llm/usage/{report}", workspace.getWorkspaceSlug(), report)
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isForbidden()
                .expectBody(Void.class);
    }

    private Workspace setupWorkspaceWithAdmin(String slug) {
        User owner = persistUser(slug + "-owner");
        Workspace workspace = createWorkspace(slug, "Usage " + slug, slug + "-org", AccountType.ORG, owner);
        ensureAdminMembership(workspace);
        return workspace;
    }

    private LlmUsageEvent seedEvent(Workspace workspace, String type, String cost, YearMonth month, int day) {
        return seedEvent(workspace, type, cost, month, day, UUID.randomUUID());
    }

    private LlmUsageEvent seedEvent(
            Workspace workspace, String type, String cost, YearMonth month, int day, UUID source) {
        LlmUsageEvent event = new LlmUsageEvent();
        event.setId(UUID.randomUUID());
        event.setWorkspaceId(workspace.getId());
        event.setJobType(type);
        event.setSourceType(sourceType(type));
        event.setSourceId(source);
        event.setModel("claude-sonnet-5");
        event.setInputTokens(100);
        event.setOutputTokens(20);
        event.setTotalCalls(2);
        event.setCostUsd(new BigDecimal(cost));
        // Budgeted spend only counts PRICED + INSTANCE-funded rows — both are the
        // entity defaults, but set them explicitly so this fixture keeps meaning that if the
        // defaults ever change.
        event.setPricingState(UsagePricingState.PRICED);
        event.setFundingSource(UsageFundingSource.INSTANCE);
        event.setOccurredAt(
                month.atDay(day).atStartOfDay(ZoneOffset.UTC).toInstant().plusSeconds(3600));
        event.setStartedAt(event.getOccurredAt());
        return usageRepository.save(event);
    }

    private void seedByoEvent(Workspace workspace, String type, String cost, YearMonth month, int day) {
        LlmUsageEvent event = new LlmUsageEvent();
        event.setId(UUID.randomUUID());
        event.setWorkspaceId(workspace.getId());
        event.setJobType(type);
        event.setSourceType(sourceType(type));
        event.setSourceId(UUID.randomUUID());
        event.setModel("byo-model");
        event.setCostUsd(new BigDecimal(cost));
        event.setPricingState(UsagePricingState.PRICED);
        event.setFundingSource(UsageFundingSource.WORKSPACE);
        event.setOccurredAt(
                month.atDay(day).atStartOfDay(ZoneOffset.UTC).toInstant().plusSeconds(3600));
        event.setStartedAt(event.getOccurredAt());
        usageRepository.save(event);
    }

    private void seedUnpricedEvent(Workspace workspace, String type, YearMonth month, int day) {
        LlmUsageEvent event = new LlmUsageEvent();
        event.setId(UUID.randomUUID());
        event.setWorkspaceId(workspace.getId());
        event.setJobType(type);
        event.setSourceType(sourceType(type));
        event.setSourceId(UUID.randomUUID());
        event.setModel("no-price-model");
        event.setCostUsd(null);
        event.setPricingState(UsagePricingState.UNPRICED);
        event.setFundingSource(UsageFundingSource.INSTANCE);
        event.setOccurredAt(
                month.atDay(day).atStartOfDay(ZoneOffset.UTC).toInstant().plusSeconds(3600));
        event.setStartedAt(event.getOccurredAt());
        usageRepository.save(event);
    }

    private void seedUnpricedByoEvent(Workspace workspace, String type, YearMonth month, int day) {
        LlmUsageEvent event = new LlmUsageEvent();
        event.setId(UUID.randomUUID());
        event.setWorkspaceId(workspace.getId());
        event.setJobType(type);
        event.setSourceType(sourceType(type));
        event.setSourceId(UUID.randomUUID());
        event.setModel("byo-no-price-model");
        event.setCostUsd(null);
        event.setPricingState(UsagePricingState.UNPRICED);
        event.setFundingSource(UsageFundingSource.WORKSPACE);
        event.setOccurredAt(
                month.atDay(day).atStartOfDay(ZoneOffset.UTC).toInstant().plusSeconds(3600));
        event.setStartedAt(event.getOccurredAt());
        usageRepository.save(event);
    }

    /** A call whose provider reported no usage: unpriced, at its upper bound. */
    private void seedUnmeasuredEvent(Workspace workspace, UsageFundingSource purse, String bound, YearMonth month) {
        LlmUsageEvent event = new LlmUsageEvent();
        event.setId(UUID.randomUUID());
        event.setWorkspaceId(workspace.getId());
        event.setJobType("CONVERSATION_TURN");
        event.setSourceType(UsageSourceType.CONVERSATION_TURN);
        event.setSourceId(UUID.randomUUID());
        event.setModel("unmeasured-model");
        event.setCostUsd(null);
        event.setCostBoundUsd(new BigDecimal(bound));
        event.setPricingState(UsagePricingState.UNPRICED);
        event.setMeasurementVerification(MeasurementVerification.UNVERIFIABLE);
        event.setUnreportedCalls(1);
        event.setFundingSource(purse);
        event.setOccurredAt(
                month.atDay(1).atStartOfDay(ZoneOffset.UTC).toInstant().plusSeconds(3600));
        event.setStartedAt(event.getOccurredAt());
        usageRepository.save(event);
    }

    private UsageSourceType sourceType(String type) {
        return switch (type) {
            case "CONVERSATION_TURN" -> UsageSourceType.CONVERSATION_TURN;
            case "MENTOR_ATTEMPT" -> UsageSourceType.MENTOR_ATTEMPT;
            default -> UsageSourceType.REVIEW_JOB;
        };
    }

    private void connectOwnProvider(Workspace workspace, boolean modelEnabled) {
        connectOwnProvider(workspace, true, modelEnabled);
    }

    private void connectOwnProvider(Workspace workspace, boolean connectionEnabled, boolean modelEnabled) {
        WorkspaceLlmConnection connection = new WorkspaceLlmConnection();
        connection.setWorkspaceId(workspace.getId());
        connection.setSlug("own-connection");
        connection.setDisplayName("Own connection");
        connection.setBaseUrl("https://api.openai.com");
        connection.setApiProtocol(LlmApiProtocol.OPENAI_COMPLETIONS);
        connection.setEnabled(connectionEnabled);
        connection = workspaceLlmConnectionRepository.save(connection);

        WorkspaceLlmModel model = new WorkspaceLlmModel();
        model.setWorkspaceId(workspace.getId());
        model.setConnection(connection);
        model.setSlug("own-model");
        model.setDisplayName("Own model");
        model.setUpstreamModelId("gpt-5");
        model.setEnabled(modelEnabled);
        workspaceLlmModelRepository.save(model);
    }

    private WorkspaceLlmUsageReportDTO reportFor(Workspace workspace, YearMonth month) {
        WorkspaceLlmUsageReportDTO report = webTestClient
                .get()
                .uri("/workspaces/{slug}/llm/usage?month={month}", workspace.getWorkspaceSlug(), month.toString())
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(WorkspaceLlmUsageReportDTO.class)
                .returnResult()
                .getResponseBody();
        assertThat(report).isNotNull();
        return report;
    }

    @Test
    @WithAdminUser
    void ownProviderIsInUseWhenAModelIsConnectedBeforeAnySpend() {
        Workspace workspace = setupWorkspaceWithAdmin("own-provider-connected");
        connectOwnProvider(workspace, true);

        WorkspaceLlmUsageReportDTO current = reportFor(workspace, CURRENT);
        assertThat(current.ownProviderTotalCostUsd()).isEqualByComparingTo("0");
        assertThat(current.ownProviderMonthlyBudgetUsd()).isNull();
        assertThat(current.ownProviderInUse()).isTrue();
        // A connection has no history, so it says nothing about a month that is already closed.
        assertThat(reportFor(workspace, PREVIOUS).ownProviderInUse()).isFalse();
    }

    @Test
    @WithAdminUser
    void ownProviderIsNotInUseWithoutAnEnabledModelOnAnEnabledConnectionOrAnyOwnProviderCall() {
        Workspace idle = setupWorkspaceWithAdmin("own-provider-idle");
        seedEvent(idle, "CONVERSATION_TURN", "1.00", CURRENT, 1);
        Workspace disabled = setupWorkspaceWithAdmin("own-provider-disabled");
        connectOwnProvider(disabled, false);
        Workspace connectionOff = setupWorkspaceWithAdmin("own-provider-connection-off");
        connectOwnProvider(connectionOff, false, true);

        assertThat(reportFor(idle, CURRENT).ownProviderInUse()).isFalse();
        assertThat(reportFor(disabled, CURRENT).ownProviderInUse()).isFalse();
        assertThat(reportFor(connectionOff, CURRENT).ownProviderInUse()).isFalse();
    }

    @Test
    @WithAdminUser
    void aMonthOfConfirmedZeroCostOwnProviderCallsIsInUse() {
        Workspace workspace = setupWorkspaceWithAdmin("own-provider-zero-calls");
        seedByoEvent(workspace, "PRACTICE_REVIEW", "0.00", PREVIOUS, 2);

        WorkspaceLlmUsageReportDTO report = reportFor(workspace, PREVIOUS);

        assertThat(report.ownProviderTotalCostUsd()).isEqualByComparingTo("0");
        assertThat(report.ownProviderBudgetVerdict()).isEqualTo(LlmBudgetVerdict.WITHIN);
        assertThat(report.ownProviderInUse()).isTrue();
        assertThat(reportFor(workspace, CURRENT).ownProviderInUse()).isFalse();
    }

    @Test
    @WithAdminUser
    void byJobTypeAndByDaySplitPricedByoAndUnpricedSeparately() {
        // One job type, one day, mixing all three so a blind SUM(cost_usd) would either merge BYO
        // into the budgeted figure or silently drop the unpriced event's visibility.
        Workspace workspace = setupWorkspaceWithAdmin("usage-breakdown");
        seedEvent(workspace, "PRACTICE_REVIEW", "2.00", CURRENT, 5);
        seedByoEvent(workspace, "PRACTICE_REVIEW", "50.00", CURRENT, 5);
        seedUnpricedEvent(workspace, "PRACTICE_REVIEW", CURRENT, 5);

        WorkspaceLlmUsageReportDTO report = webTestClient
                .get()
                .uri("/workspaces/{slug}/llm/usage", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(WorkspaceLlmUsageReportDTO.class)
                .returnResult()
                .getResponseBody();

        assertThat(report).isNotNull();
        var prReviews = report.byJobType().stream()
                .filter(t -> t.jobType().equals("PRACTICE_REVIEW"))
                .findFirst()
                .orElseThrow();
        assertThat(prReviews.instanceTotalCostUsd()).isEqualByComparingTo("2.00");
        assertThat(prReviews.ownProviderTotalCostUsd()).isEqualByComparingTo("50.00");
        assertThat(prReviews.unpricedEventCount()).isEqualTo(1);
        assertThat(prReviews.events()).isEqualTo(3);

        assertThat(report.byDay()).hasSize(1);
        var day = report.byDay().getFirst();
        assertThat(day.instanceTotalCostUsd()).isEqualByComparingTo("2.00");
        assertThat(day.ownProviderTotalCostUsd()).isEqualByComparingTo("50.00");
        assertThat(day.unpricedEventCount()).isEqualTo(1);
        assertThat(day.events()).isEqualTo(3);
    }

    @Test
    @WithAdminUser
    void reportRollsUpTheRequestedMonthByJobTypeAndDay() {
        Workspace workspace = setupWorkspaceWithAdmin("usage-report");
        BudgetFixtures.choose(jdbc, workspace.getId(), "INSTANCE", new BigDecimal("5.00"));
        seedEvent(workspace, "PRACTICE_REVIEW", "1.25", PREVIOUS, 3);
        seedEvent(workspace, "PRACTICE_REVIEW", "0.75", PREVIOUS, 3);
        seedEvent(workspace, "CONVERSATION_TURN", "0.50", PREVIOUS, 12);
        seedEvent(workspace, "PRACTICE_REVIEW", "9.99", CURRENT, 1);

        WorkspaceLlmUsageReportDTO report = webTestClient
                .get()
                .uri("/workspaces/{slug}/llm/usage?month={month}", workspace.getWorkspaceSlug(), PREVIOUS.toString())
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(WorkspaceLlmUsageReportDTO.class)
                .returnResult()
                .getResponseBody();

        assertThat(report).isNotNull();
        assertThat(report.month()).isEqualTo(PREVIOUS.toString());
        assertThat(report.instanceMonthlyBudgetUsd()).isEqualByComparingTo("5.00");
        assertThat(report.instanceTotalCostUsd()).isEqualByComparingTo("2.50");
        assertThat(report.ownProviderTotalCostUsd()).isEqualByComparingTo("0");
        assertThat(report.instanceBudgetVerdict()).isEqualTo(LlmBudgetVerdict.WITHIN);
        assertThat(report.byJobType()).hasSize(2);
        var prReviews = report.byJobType().stream()
                .filter(t -> t.jobType().equals("PRACTICE_REVIEW"))
                .findFirst()
                .orElseThrow();
        assertThat(prReviews.instanceTotalCostUsd()).isEqualByComparingTo("2.00");
        assertThat(prReviews.ownProviderTotalCostUsd()).isEqualByComparingTo("0");
        assertThat(prReviews.unpricedEventCount()).isEqualTo(0);
        assertThat(prReviews.inputTokens()).isEqualTo(200);
        assertThat(prReviews.totalCalls()).isEqualTo(4);
        assertThat(prReviews.events()).isEqualTo(2);
        assertThat(report.byDay()).hasSize(2);
        assertThat(report.byDay().getFirst().day()).isEqualTo(PREVIOUS.atDay(3));
        assertThat(report.byDay().getFirst().instanceTotalCostUsd()).isEqualByComparingTo("2.00");
    }

    @Test
    @WithAdminUser
    void verdictFlipsToExhaustedWhenSpendReachesTheCap() {
        Workspace workspace = setupWorkspaceWithAdmin("usage-over");
        BudgetFixtures.choose(jdbc, workspace.getId(), "INSTANCE", new BigDecimal("1.00"));
        seedEvent(workspace, "CONVERSATION_TURN", "1.00", CURRENT, 1);

        webTestClient
                .get()
                .uri("/workspaces/{slug}/llm/usage", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.instanceBudgetVerdict")
                .isEqualTo("EXHAUSTED")
                .jsonPath("$.instancePaused")
                .isEqualTo(true)
                // The other purse is uncapped and untouched: shared-model exhaustion never pauses work
                // the workspace pays for itself.
                .jsonPath("$.ownProviderPaused")
                .isEqualTo(false);
    }

    /**
     * {@code instancePaused} is the webapp's only reliable signal that new shared-model
     * work is currently paused. An unverifiable month on a capped workspace pauses — a cap whose true
     * spend can't be confirmed is treated as reached.
     */
    @Test
    @WithAdminUser
    void usagePausedIsTrueOnAnUnverifiableMonthForACappedWorkspace() {
        Workspace workspace = setupWorkspaceWithAdmin("usage-unverifiable-capped");
        BudgetFixtures.choose(jdbc, workspace.getId(), "INSTANCE", new BigDecimal("100.00"));
        seedUnpricedEvent(workspace, "CONVERSATION_TURN", CURRENT, 1);

        webTestClient
                .get()
                .uri("/workspaces/{slug}/llm/usage", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.instanceBudgetVerdict")
                .isEqualTo("UNVERIFIABLE")
                .jsonPath("$.instancePaused")
                .isEqualTo(true);
    }

    @Test
    @WithAdminUser
    void theReportShowsTheUpperBoundOfUnmeasuredCallsApartFromTheConfirmedSpend() {
        Workspace workspace = setupWorkspaceWithAdmin("usage-unmeasured");
        BudgetFixtures.choose(jdbc, workspace.getId(), "INSTANCE", new BigDecimal("2.00"));
        BudgetFixtures.choose(jdbc, workspace.getId(), "WORKSPACE", new BigDecimal("1.00"));
        seedEvent(workspace, "CONVERSATION_TURN", "1.00", CURRENT, 1);
        seedUnmeasuredEvent(workspace, UsageFundingSource.INSTANCE, "0.40", CURRENT);
        seedUnmeasuredEvent(workspace, UsageFundingSource.INSTANCE, "0.10", CURRENT);
        seedUnmeasuredEvent(workspace, UsageFundingSource.WORKSPACE, "1.00", CURRENT);

        WorkspaceLlmUsageReportDTO report = reportFor(workspace, CURRENT);

        assertThat(report.instanceTotalCostUsd()).as("never an exact cost").isEqualByComparingTo("1.00");
        assertThat(report.instanceUnmeasured().calls()).isEqualTo(2);
        assertThat(report.instanceUnmeasured().upperBoundUsd()).isEqualByComparingTo("0.50");
        assertThat(report.ownProviderTotalCostUsd()).isEqualByComparingTo("0");
        assertThat(report.ownProviderUnmeasured().calls()).isEqualTo(1);
        assertThat(report.ownProviderUnmeasured().upperBoundUsd()).isEqualByComparingTo("1.00");
        assertThat(report.unpricedEventCount())
                .as("a bounded call is not an unknown cost")
                .isZero();
        assertThat(report.instanceBudgetVerdict())
                .as("the cap counts the bound, and the bound keeps it verifiable")
                .isEqualTo(LlmBudgetVerdict.WITHIN);
        assertThat(report.ownProviderBudgetVerdict()).isEqualTo(LlmBudgetVerdict.EXHAUSTED);
        assertThat(report.ownProviderPaused()).isTrue();
        assertThat(report.instancePaused()).isFalse();
    }

    @Test
    @WithAdminUser
    void theTwoPursesAreReportedAndPausedIndependently() {
        Workspace workspace = setupWorkspaceWithAdmin("usage-two-purses");
        BudgetFixtures.choose(jdbc, workspace.getId(), "INSTANCE", new BigDecimal("100.00"));
        BudgetFixtures.choose(jdbc, workspace.getId(), "WORKSPACE", new BigDecimal("10.00"));
        seedEvent(workspace, "CONVERSATION_TURN", "1.00", CURRENT, 1);
        seedByoEvent(workspace, "CONVERSATION_TURN", "10.00", CURRENT, 1);

        webTestClient
                .get()
                .uri("/workspaces/{slug}/llm/usage", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.instanceMonthlyBudgetUsd")
                .isEqualTo(100.0)
                .jsonPath("$.ownProviderMonthlyBudgetUsd")
                .isEqualTo(10.0)
                .jsonPath("$.instanceBudgetVerdict")
                .isEqualTo("WITHIN")
                .jsonPath("$.ownProviderBudgetVerdict")
                .isEqualTo("EXHAUSTED")
                .jsonPath("$.instancePaused")
                .isEqualTo(false)
                .jsonPath("$.ownProviderPaused")
                .isEqualTo(true);
    }

    @Test
    @WithAdminUser
    void anUnpricedOwnProviderEventPausesOnlyTheOwnProviderPurse() {
        Workspace workspace = setupWorkspaceWithAdmin("usage-byo-unpriced");
        BudgetFixtures.choose(jdbc, workspace.getId(), "INSTANCE", new BigDecimal("100.00"));
        BudgetFixtures.choose(jdbc, workspace.getId(), "WORKSPACE", new BigDecimal("100.00"));
        seedUnpricedByoEvent(workspace, "CONVERSATION_TURN", CURRENT, 1);

        webTestClient
                .get()
                .uri("/workspaces/{slug}/llm/usage", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.instanceBudgetVerdict")
                .isEqualTo("WITHIN")
                .jsonPath("$.instancePaused")
                .isEqualTo(false)
                .jsonPath("$.ownProviderBudgetVerdict")
                .isEqualTo("UNVERIFIABLE")
                .jsonPath("$.ownProviderPaused")
                .isEqualTo(true);
    }

    @Test
    @WithAdminUser
    void usagePausedIsFalseForAPastMonthEvenIfTheCurrentMonthIsExhausted() {
        // The paused flags are a LIVE gate (always evaluated against "now"), never scoped to the
        // requested report month — a closed past month can't still be "pausing" new work.
        Workspace workspace = setupWorkspaceWithAdmin("usage-paused-past-month");
        BudgetFixtures.choose(jdbc, workspace.getId(), "INSTANCE", new BigDecimal("1.00"));
        seedEvent(workspace, "CONVERSATION_TURN", "1.00", CURRENT, 1);
        seedEvent(workspace, "CONVERSATION_TURN", "0.10", PREVIOUS, 1);

        webTestClient
                .get()
                .uri("/workspaces/{slug}/llm/usage?month={month}", workspace.getWorkspaceSlug(), PREVIOUS.toString())
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.instancePaused")
                .isEqualTo(false);
    }

    @Test
    @WithAdminUser
    void invalidMonthParamIsRejectedWith400() {
        Workspace workspace = setupWorkspaceWithAdmin("usage-badmonth");

        webTestClient
                .get()
                .uri("/workspaces/{slug}/llm/usage?month=07-2026", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isBadRequest()
                .expectBody(Void.class);
    }

    @Test
    @WithAdminUser
    void instanceAdminCanReadAWorkspaceReportWithoutMembership() {
        Workspace workspace = createWorkspace(
                "usage-instance-admin",
                "Usage instance admin",
                "usage-instance-admin-org",
                AccountType.ORG,
                persistUser("usage-instance-admin-owner"));
        seedEvent(workspace, "CONVERSATION_TURN", "1.25", CURRENT, 1);

        webTestClient
                .get()
                .uri("/workspaces/{slug}/llm/usage", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.instanceTotalCostUsd")
                .isEqualTo(1.25);
    }

    @Test
    @WithMentorUser
    void shouldAnswerNotFoundWhenWorkspaceAdminReadsAnotherWorkspacesReport() {
        User admin = persistUser("mentor");
        Workspace ownWorkspace =
                createWorkspace("usage-own-admin", "Usage own admin", "usage-own-admin-org", AccountType.ORG, admin);
        ensureMembership(ownWorkspace, admin, Membership.WorkspaceRole.ADMIN);
        Workspace otherWorkspace = createWorkspace(
                "usage-other-admin",
                "Usage other admin",
                "usage-other-admin-org",
                AccountType.ORG,
                persistUser("usage-other-admin-owner"));

        webTestClient
                .get()
                .uri("/workspaces/{slug}/llm/usage/period", otherWorkspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
        webTestClient
                .get()
                .uri("/workspaces/{slug}/llm/usage/period", ownWorkspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(Void.class);
        webTestClient
                .get()
                .uri("/workspaces/{slug}/llm/usage", otherWorkspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);

        webTestClient
                .get()
                .uri("/workspaces/{slug}/llm/usage", ownWorkspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(Void.class);
    }

    @Test
    @WithAdminUser
    void workspaceAdminSetsAndClearsTheirOwnProviderCap() {
        Workspace workspace = setupWorkspaceWithAdmin("own-provider-budget-set");

        webTestClient
                .put()
                .uri("/workspaces/{slug}/llm/budget", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of("monthlyBudgetUsd", "25.00"))
                .exchange()
                .expectStatus()
                .isNoContent()
                .expectBody(Void.class);
        assertThat(BudgetFixtures.limit(jdbc, workspace.getId(), "WORKSPACE")).isEqualByComparingTo("25.00");

        // No limit is a choice of its own, recorded as a person's — same shape as the instance-admin endpoint.
        webTestClient
                .put()
                .uri("/workspaces/{slug}/llm/budget", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of("unlimited", true))
                .exchange()
                .expectStatus()
                .isNoContent()
                .expectBody(Void.class);
        Workspace stored = workspaceRepository.findById(workspace.getId()).orElseThrow();
        assertThat(BudgetFixtures.limit(jdbc, stored.getId(), "WORKSPACE")).isNull();
        assertThat(BudgetFixtures.origin(jdbc, stored.getId(), "WORKSPACE")).isEqualTo(LlmBudgetOrigin.ADMIN);
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(
            strings = {
                "{}",
                "{\"monthlyBudgetUsd\": null}",
                "{\"unlimited\": false}",
                "{\"monthlyBudgetUsd\": \"5.00\", \"unlimited\": true}"
            })
    @WithAdminUser
    void aBodyWithoutOneChoiceIsRefusedWith422AndChangesNothing(String body) {
        Workspace workspace = setupWorkspaceWithAdmin("op-choice-" + body.length());
        BudgetFixtures.choose(jdbc, workspace.getId(), "WORKSPACE", new BigDecimal("9.00"));

        webTestClient
                .put()
                .uri("/workspaces/{slug}/llm/budget", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(body)
                .exchange()
                .expectStatus()
                .isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT)
                .expectBody()
                .jsonPath("$.type")
                .isEqualTo(ProblemType.BUDGET_CHOICE_REQUIRED.uri().toString());
        Workspace stored = workspaceRepository.findById(workspace.getId()).orElseThrow();
        assertThat(BudgetFixtures.limit(jdbc, stored.getId(), "WORKSPACE")).isEqualByComparingTo("9.00");
        assertThat(BudgetFixtures.origin(jdbc, stored.getId(), "WORKSPACE")).isNull();
    }

    @Test
    @WithAdminUser
    void anAmountWithUnlimitedFalseIsAnAmountAndReplacesAPersonsNoLimit() {
        Workspace workspace = setupWorkspaceWithAdmin("op-amount-unlimited-false");
        BudgetFixtures.choose(jdbc, workspace.getId(), "WORKSPACE", null);

        webTestClient
                .put()
                .uri("/workspaces/{slug}/llm/budget", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"monthlyBudgetUsd\": \"7.50\", \"unlimited\": false}")
                .exchange()
                .expectStatus()
                .isNoContent()
                .expectBody(Void.class);
        Workspace stored = workspaceRepository.findById(workspace.getId()).orElseThrow();
        assertThat(BudgetFixtures.limit(jdbc, stored.getId(), "WORKSPACE")).isEqualByComparingTo("7.50");
        assertThat(BudgetFixtures.origin(jdbc, stored.getId(), "WORKSPACE")).isNull();
    }

    /**
     * The previous release writes only the amount, so during the upgrade and after a rollback a budget can hold an
     * amount beside the origin of an earlier no limit. The amount wins.
     */
    @Test
    @WithAdminUser
    void anAmountBesideALeftoverOriginReadsAsALimit() {
        Workspace workspace = setupWorkspaceWithAdmin("budget-leftover-origin");
        WorkspaceTestFixtures.inWorkspace(
                jdbc,
                workspace.getId(),
                boundJdbc -> boundJdbc.update(
                        "UPDATE llm_budget SET monthly_usd = 12.00, origin = 'UPGRADE' WHERE workspace_id = ? AND purse = 'INSTANCE'",
                        workspace.getId()));
        WorkspaceTestFixtures.inWorkspace(
                jdbc,
                workspace.getId(),
                boundJdbc -> boundJdbc.update(
                        "UPDATE llm_budget SET monthly_usd = 3.00, origin = 'ADMIN' WHERE workspace_id = ? AND purse = 'WORKSPACE'",
                        workspace.getId()));

        WorkspaceLlmUsageReportDTO report = reportFor(workspace, CURRENT);
        assertThat(report.instanceMonthlyBudgetUsd()).isEqualByComparingTo("12.00");
        assertThat(report.instanceBudgetChoice()).isEqualTo(LlmBudgetChoice.LIMIT);
        assertThat(report.ownProviderMonthlyBudgetUsd()).isEqualByComparingTo("3.00");
        assertThat(report.ownProviderBudgetChoice()).isEqualTo(LlmBudgetChoice.LIMIT);
    }

    @Test
    @WithAdminUser
    void settingTheOwnProviderCapNeverTouchesTheSharedModelBudget() {
        Workspace workspace = setupWorkspaceWithAdmin("own-provider-budget-isolated");
        BudgetFixtures.choose(jdbc, workspace.getId(), "INSTANCE", new BigDecimal("7.00"));

        webTestClient
                .put()
                .uri("/workspaces/{slug}/llm/budget", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of("monthlyBudgetUsd", "0.00"))
                .exchange()
                .expectStatus()
                .isNoContent()
                .expectBody(Void.class);

        Workspace reloaded = workspaceRepository.findById(workspace.getId()).orElseThrow();
        assertThat(BudgetFixtures.limit(jdbc, reloaded.getId(), "WORKSPACE")).isEqualByComparingTo("0.00");
        assertThat(BudgetFixtures.limit(jdbc, reloaded.getId(), "INSTANCE")).isEqualByComparingTo("7.00");
    }

    @Test
    @WithAdminUser
    void settingTheOwnProviderCapWritesAnAuditRow() {
        Workspace workspace = setupWorkspaceWithAdmin("own-provider-budget-audit");

        webTestClient
                .put()
                .uri("/workspaces/{slug}/llm/budget", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of("monthlyBudgetUsd", "12.50"))
                .exchange()
                .expectStatus()
                .isNoContent()
                .expectBody(Void.class);

        ConfigAuditEvent row = configAuditEventRepository.findAll().stream()
                .filter(e -> e.getEntityType() == ConfigAuditEntityType.WORKSPACE_OWN_PROVIDER_LLM_BUDGET)
                .filter(e -> workspace.getId().equals(e.getWorkspaceId()))
                .findFirst()
                .orElseThrow();
        assertThat(row.changedKeyList()).contains("monthlyBudgetUsd");
        assertThat(row.getNewValue()).contains("12.5");
    }

    @ParameterizedTest(name = "monthlyBudgetUsd={0} ({1})")
    @CsvSource({"1.234, more than two decimals", "-1.00, negative"})
    @WithAdminUser
    void anUnusableOwnProviderCapIsRejectedWith400(String cap, String why) {
        Workspace workspace = setupWorkspaceWithAdmin("own-provider-budget-" + why.replace(' ', '-'));

        webTestClient
                .put()
                .uri("/workspaces/{slug}/llm/budget", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of("monthlyBudgetUsd", cap))
                .exchange()
                .expectStatus()
                .isBadRequest()
                .expectBody(Void.class);
        assertThat(BudgetFixtures.limit(jdbc, workspace.getId(), "WORKSPACE"))
                .as(why)
                .isNull();
    }

    @Test
    void anAnonymousCallerCannotSetTheOwnProviderCap() {
        Workspace workspace = setupWorkspaceWithAdmin("own-provider-budget-anon");
        // A valid CSRF token so the refusal is provably about authentication, not the CSRF filter
        // (which would answer 403 first and hide whether the endpoint is guarded at all).
        String csrf = TestAuthUtils.fetchCsrfToken(webTestClient);

        webTestClient
                .put()
                .uri("/workspaces/{slug}/llm/budget", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCsrf(csrf))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of("monthlyBudgetUsd", "25.00"))
                .exchange()
                .expectStatus()
                .isUnauthorized()
                .expectBody(Void.class);
        assertThat(BudgetFixtures.limit(jdbc, workspace.getId(), "WORKSPACE")).isNull();
    }

    @Test
    @WithMentorUser
    void aWorkspaceAdminCannotTouchTheInstanceCap() {
        User admin = persistUser("mentor");
        Workspace workspace = createWorkspace(
                "own-provider-budget-boundary",
                "Byo budget boundary",
                "own-provider-budget-boundary-org",
                AccountType.ORG,
                admin);
        ensureMembership(workspace, admin, Membership.WorkspaceRole.ADMIN);

        webTestClient
                .put()
                .uri("/workspaces/{slug}/llm/budget", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of("monthlyBudgetUsd", "25.00"))
                .exchange()
                .expectStatus()
                .isNoContent()
                .expectBody(Void.class);

        webTestClient
                .put()
                .uri("/admin/workspaces/{slug}/llm/budget", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of("monthlyBudgetUsd", "999.00"))
                .exchange()
                .expectStatus()
                .isForbidden()
                .expectBody(Void.class);
        assertThat(BudgetFixtures.limit(jdbc, workspace.getId(), "INSTANCE")).isNull();
    }

    /**
     * The fixture stores a perfectly fresh rate first, so the only thing that can be suppressing
     * {@code fx} is the unset property.
     */
    @Test
    @WithAdminUser
    void reportOmitsFxEntirelyWhenNoDisplayCurrencyConfigured() {
        Workspace workspace = setupWorkspaceWithAdmin("usage-no-fx");
        seedEvent(workspace, "PRACTICE_REVIEW", "1.00", CURRENT, 5);
        FxRate rate = new FxRate();
        rate.setRateDate(LocalDate.now(ZoneOffset.UTC));
        rate.setUsdPerEur(new BigDecimal("1.1377"));
        rate.setFetchedAt(Instant.now());
        fxRateRepository.save(rate);

        byte[] body = webTestClient
                .get()
                .uri("/workspaces/{slug}/llm/usage", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.fx")
                .doesNotExist()
                .jsonPath("$.instanceTotalCostUsd")
                .isEqualTo(1.00)
                .returnResult()
                .getResponseBody();

        // Not even as an explicit null: the key is absent from the wire bytes.
        assertThat(new String(body, StandardCharsets.UTF_8)).doesNotContain("\"fx\"");
    }

    /**
     * The cap is asserted untouched afterwards because a 403 with the row already written would be the
     * worst of both.
     */
    @Test
    @WithMentorUser
    void shouldAnswerNotFoundWhenWorkspaceAdminSetsAnotherWorkspacesCap() {
        User admin = persistUser("mentor");
        Workspace ownWorkspace =
                createWorkspace("budget-own-admin", "Budget own admin", "budget-own-admin-org", AccountType.ORG, admin);
        ensureMembership(ownWorkspace, admin, Membership.WorkspaceRole.ADMIN);
        Workspace otherWorkspace = createWorkspace(
                "budget-other-admin",
                "Budget other admin",
                "budget-other-admin-org",
                AccountType.ORG,
                persistUser("budget-other-admin-owner"));
        BudgetFixtures.choose(jdbc, otherWorkspace.getId(), "WORKSPACE", new BigDecimal("5.00"));

        webTestClient
                .put()
                .uri("/workspaces/{slug}/llm/budget", otherWorkspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of("monthlyBudgetUsd", "999.00"))
                .exchange()
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);

        assertThat(BudgetFixtures.limit(jdbc, otherWorkspace.getId(), "WORKSPACE"))
                .isEqualByComparingTo("5.00");
    }

    @Test
    @WithMentorUser
    void plainMemberCannotSetTheOwnProviderCap() {
        User owner = persistUser("budget-member-owner");
        Workspace workspace =
                createWorkspace("budget-member", "Budget member", "budget-member-org", AccountType.ORG, owner);
        User member = persistUser("mentor");
        ensureMembership(workspace, member, Membership.WorkspaceRole.MEMBER);

        webTestClient
                .put()
                .uri("/workspaces/{slug}/llm/budget", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of("monthlyBudgetUsd", "1.00"))
                .exchange()
                .expectStatus()
                .isForbidden()
                .expectBody(Void.class);

        assertThat(BudgetFixtures.limit(jdbc, workspace.getId(), "WORKSPACE")).isNull();
    }

    @Test
    @WithMentorUser
    void plainMemberIsForbidden() {
        User owner = persistUser("usage-member-owner");
        Workspace workspace =
                createWorkspace("usage-member", "Usage member", "usage-member-org", AccountType.ORG, owner);
        User member = persistUser("mentor");
        ensureMembership(workspace, member, Membership.WorkspaceRole.MEMBER);

        webTestClient
                .get()
                .uri("/workspaces/{slug}/llm/usage", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isForbidden()
                .expectBody(Void.class);
    }
}
