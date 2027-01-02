package de.tum.cit.aet.hephaestus.ai.budgets;

import static de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspacePurgeFixture.purgeIdle;
import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.ai.models.LlmApiProtocol;
import de.tum.cit.aet.hephaestus.ai.models.UsageFundingSource;
import de.tum.cit.aet.hephaestus.ai.models.WorkspaceLlmConnection;
import de.tum.cit.aet.hephaestus.ai.models.WorkspaceLlmConnectionRepository;
import de.tum.cit.aet.hephaestus.ai.models.WorkspaceLlmModel;
import de.tum.cit.aet.hephaestus.ai.models.WorkspaceLlmModelRepository;
import de.tum.cit.aet.hephaestus.ai.models.spi.UsagePricingState;
import de.tum.cit.aet.hephaestus.ai.usage.BudgetFixtures;
import de.tum.cit.aet.hephaestus.ai.usage.LedgerCaller;
import de.tum.cit.aet.hephaestus.ai.usage.LlmUsageEvent;
import de.tum.cit.aet.hephaestus.ai.usage.LlmUsageEventRepository;
import de.tum.cit.aet.hephaestus.ai.usage.MeasurementVerification;
import de.tum.cit.aet.hephaestus.ai.usage.UsageSourceType;
import de.tum.cit.aet.hephaestus.ai.usage.fx.FxRate;
import de.tum.cit.aet.hephaestus.ai.usage.fx.FxRateRepository;
import de.tum.cit.aet.hephaestus.context.entities.actors.scm.ProviderUser;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceLifecycleService;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.platform.web.errors.ProblemType;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;

@Tag("integration")
class LlmUsageAdminControllerIntegrationTest extends AbstractWorkspaceIntegrationTest {
    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @BeforeEach
    void setUpAdminIdentity() {
        organizationAdmin = "mock-jwt-organization-admin-" + accountId(persistUser("admin"));
    }

    private String organizationAdmin;

    private static final String ADMIN_TOKEN = "mock-jwt-token-for-admin-user";
    private static final String MENTOR_TOKEN = "mock-jwt-token-for-mentor-user";

    @Autowired
    private WebTestClient webTestClient;

    @Autowired
    private LlmUsageEventRepository usageRepository;

    @Autowired
    private WorkspaceRepository workspaceRepository;

    @Autowired
    private WorkspaceLifecycleService workspaceLifecycle;

    @Autowired
    private FxRateRepository fxRateRepository;

    @Autowired
    private WorkspaceLlmConnectionRepository workspaceLlmConnectionRepository;

    @Autowired
    private WorkspaceLlmModelRepository workspaceLlmModelRepository;

    private Workspace setupWorkspace(String slug) {
        ProviderUser owner = persistUser(slug + "-owner");
        return createWorkspace(slug, "Admin usage " + slug, slug + "-org", AccountType.ORG, owner);
    }

    private void seedEvent(Workspace workspace, String cost) {
        seedEvent(workspace, cost, UsageFundingSource.INSTANCE, UsagePricingState.PRICED);
    }

    private void seedEvent(
            Workspace workspace, @Nullable String cost, UsageFundingSource funding, UsagePricingState pricing) {
        LlmUsageEvent event = new LlmUsageEvent();
        event.setId(UUID.randomUUID());
        event.setWorkspaceId(workspace.getId());
        event.setJobType("PRACTICE_REVIEW");
        event.setSourceType(UsageSourceType.REVIEW_JOB);
        event.setSourceId(UUID.randomUUID());
        event.setCostUsd(cost == null ? null : new BigDecimal(cost));
        // Budgeted spend only counts PRICED + INSTANCE-funded rows — both are the
        // entity defaults, but set them explicitly so this fixture keeps meaning that if the
        // defaults ever change.
        event.setPricingState(pricing);
        event.setFundingSource(funding);
        event.setOccurredAt(Instant.now());
        event.setStartedAt(event.getOccurredAt());
        LedgerCaller.save(usageRepository, event);
    }

    private AdminWorkspaceLlmUsageDTO rollupFor(Workspace workspace) {
        OrganizationLlmUsageReportDTO report = webTestClient
                .get()
                .uri("/admin/llm/organization-usage")
                .headers(h -> h.setBearerAuth(organizationAdmin))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(OrganizationLlmUsageReportDTO.class)
                .returnResult()
                .getResponseBody();

        assertThat(report).isNotNull();
        return report.workspaces().stream()
                .filter(r -> r.workspaceSlug().equals(workspace.getWorkspaceSlug()))
                .findFirst()
                .orElseThrow();
    }

    @Test
    void adminSeesPerWorkspaceSpendIncludingZeroSpendWorkspaces() {
        Workspace spender = setupWorkspace("adm-spender");
        BudgetFixtures.choose(jdbc, spender.getId(), "INSTANCE", new BigDecimal("2.00"));
        Workspace idle = setupWorkspace("adm-idle");
        seedEvent(spender, "3.00");

        var spenderRow = rollupFor(spender);
        assertThat(spenderRow.instanceTotalCostUsd()).isEqualByComparingTo("3.00");
        assertThat(spenderRow.ownProviderTotalCostUsd()).isEqualByComparingTo("0");
        assertThat(spenderRow.instanceMonthlyBudgetUsd()).isEqualByComparingTo("2.00");
        assertThat(spenderRow.instanceBudgetVerdict()).isEqualTo(LlmBudgetVerdict.EXHAUSTED);
        assertThat(spenderRow.instancePaused()).isTrue();
        var idleRow = rollupFor(idle);
        assertThat(idleRow.instanceTotalCostUsd()).isEqualByComparingTo("0");
        assertThat(idleRow.instanceBudgetVerdict()).isEqualTo(LlmBudgetVerdict.WITHIN);
        assertThat(idleRow.instancePaused()).isFalse();
        assertThat(idleRow.events()).isZero();
        assertThat(spenderRow.events()).isEqualTo(1L);
    }

    @Test
    void shouldKeepThisMonthsSpendOfAPurgedWorkspace() {
        Workspace workspace = setupWorkspace("adm-purged");
        BudgetFixtures.choose(jdbc, workspace.getId(), "INSTANCE", new BigDecimal("20.00"));
        BudgetFixtures.choose(jdbc, workspace.getId(), "WORKSPACE", new BigDecimal("20.00"));
        seedEvent(workspace, "3.00");
        seedEvent(workspace, null, UsageFundingSource.INSTANCE, UsagePricingState.UNPRICED);
        seedEvent(workspace, "4.00", UsageFundingSource.WORKSPACE, UsagePricingState.PRICED);

        purgeIdle(workspaceLifecycle, workspace.getWorkspaceSlug());

        var row = rollupFor(workspace);
        assertThat(row.instanceMonthlyBudgetUsd()).isNull();
        assertThat(row.instanceTotalCostUsd()).isEqualByComparingTo("3.00");
        assertThat(row.ownProviderTotalCostUsd()).isEqualByComparingTo("4.00");
        assertThat(row.instanceBudgetVerdict()).isEqualTo(LlmBudgetVerdict.UNVERIFIABLE);
        assertThat(row.events()).isEqualTo(3L);
    }

    @Test
    void adminSeesTheWorkspacesOwnCapAndVerdictWithoutItAffectingTheInstanceVerdict() {
        Workspace workspace = setupWorkspace("adm-byo");
        BudgetFixtures.choose(
                jdbc, workspace.getId(), "INSTANCE", new BigDecimal("100.00")); // host cap: nowhere near reached
        BudgetFixtures.choose(
                jdbc, workspace.getId(), "WORKSPACE", new BigDecimal("5.00")); // workspace's own cap: reached
        seedEvent(workspace, "1.00");
        seedEvent(workspace, "5.00", UsageFundingSource.WORKSPACE, UsagePricingState.PRICED);

        var row = rollupFor(workspace);

        assertThat(row.instanceMonthlyBudgetUsd()).isEqualByComparingTo("100.00");
        assertThat(row.ownProviderMonthlyBudgetUsd()).isEqualByComparingTo("5.00");
        assertThat(row.instanceTotalCostUsd()).isEqualByComparingTo("1.00");
        assertThat(row.ownProviderTotalCostUsd()).isEqualByComparingTo("5.00");
        assertThat(row.instanceBudgetVerdict()).isEqualTo(LlmBudgetVerdict.WITHIN);
        assertThat(row.ownProviderBudgetVerdict()).isEqualTo(LlmBudgetVerdict.EXHAUSTED);
        assertThat(row.instancePaused()).isFalse();
        assertThat(row.ownProviderPaused()).isTrue();
    }

    @Test
    void adminSeesTheChoiceOfEachBudgetApart() {
        Workspace workspace = setupWorkspace("adm-choice");
        BudgetFixtures.choose(jdbc, workspace.getId(), "INSTANCE", null);
        BudgetFixtures.choose(jdbc, workspace.getId(), "WORKSPACE", new BigDecimal("5.00"));

        var row = rollupFor(workspace);

        assertThat(row.instanceBudgetChoice()).isEqualTo(LlmBudgetChoice.NO_LIMIT);
        assertThat(row.ownProviderBudgetChoice()).isEqualTo(LlmBudgetChoice.LIMIT);
    }

    /** Each verdict is only ever UNVERIFIABLE from a blind spot its own owner can clear. */
    @Test
    void anUnpricedOwnProviderEventLeavesTheInstanceVerdictUntouched() {
        Workspace workspace = setupWorkspace("adm-byo-unpriced");
        BudgetFixtures.choose(jdbc, workspace.getId(), "INSTANCE", new BigDecimal("100.00"));
        BudgetFixtures.choose(jdbc, workspace.getId(), "WORKSPACE", new BigDecimal("100.00"));
        seedEvent(workspace, "1.00");
        seedEvent(workspace, null, UsageFundingSource.WORKSPACE, UsagePricingState.UNPRICED);

        var row = rollupFor(workspace);

        assertThat(row.instanceBudgetVerdict()).isEqualTo(LlmBudgetVerdict.WITHIN);
        assertThat(row.ownProviderBudgetVerdict()).isEqualTo(LlmBudgetVerdict.UNVERIFIABLE);
        assertThat(row.instancePaused()).isFalse();
        assertThat(row.ownProviderPaused()).isTrue();
    }

    @Test
    void theRollupShowsTheUpperBoundOfUnmeasuredCallsApartAndTheCapCountsIt() {
        Workspace workspace = setupWorkspace("adm-unmeasured");
        BudgetFixtures.choose(jdbc, workspace.getId(), "INSTANCE", new BigDecimal("1.50"));
        seedEvent(workspace, "1.00");
        LlmUsageEvent unmeasured = new LlmUsageEvent();
        unmeasured.setId(UUID.randomUUID());
        unmeasured.setWorkspaceId(workspace.getId());
        unmeasured.setJobType("PRACTICE_REVIEW");
        unmeasured.setSourceType(UsageSourceType.REVIEW_JOB);
        unmeasured.setSourceId(UUID.randomUUID());
        unmeasured.setPricingState(UsagePricingState.UNPRICED);
        unmeasured.setMeasurementVerification(MeasurementVerification.UNVERIFIABLE);
        unmeasured.setUnreportedCalls(1);
        unmeasured.setCostBoundUsd(new BigDecimal("0.50"));
        unmeasured.setOccurredAt(Instant.now());
        unmeasured.setStartedAt(unmeasured.getOccurredAt());
        LedgerCaller.save(usageRepository, unmeasured);

        var row = rollupFor(workspace);

        assertThat(row.instanceTotalCostUsd()).isEqualByComparingTo("1.00");
        assertThat(row.instanceUnmeasured().calls()).isEqualTo(1);
        assertThat(row.instanceUnmeasured().upperBoundUsd()).isEqualByComparingTo("0.50");
        assertThat(row.ownProviderUnmeasured().calls()).isZero();
        assertThat(row.instanceBudgetVerdict())
                .as("the confirmed spend and the bound reach the cap together")
                .isEqualTo(LlmBudgetVerdict.EXHAUSTED);
    }

    @Test
    void theRollupMarksAWorkspaceOwnProviderInUseFromAConnectedModelOrAnOwnProviderCall() {
        Workspace connected = setupWorkspace("adm-own-connected");
        WorkspaceLlmConnection connection = new WorkspaceLlmConnection();
        connection.setWorkspaceId(connected.getId());
        connection.setSlug("own-connection");
        connection.setDisplayName("Own connection");
        connection.setBaseUrl("https://api.openai.com");
        connection.setApiProtocol(LlmApiProtocol.OPENAI_COMPLETIONS);
        connection.setEnabled(true);
        connection = workspaceLlmConnectionRepository.save(connection);
        WorkspaceLlmModel model = new WorkspaceLlmModel();
        model.setWorkspaceId(connected.getId());
        model.setConnection(connection);
        model.setSlug("own-model");
        model.setDisplayName("Own model");
        model.setUpstreamModelId("gpt-5");
        model.setEnabled(true);
        workspaceLlmModelRepository.save(model);
        Workspace zeroCalls = setupWorkspace("adm-own-zero-calls");
        seedEvent(zeroCalls, "0.00", UsageFundingSource.WORKSPACE, UsagePricingState.NO_CHARGE);
        Workspace sharedOnly = setupWorkspace("adm-own-shared-only");
        seedEvent(sharedOnly, "1.00");

        assertThat(rollupFor(connected).ownProviderInUse()).isTrue();
        assertThat(rollupFor(zeroCalls).ownProviderInUse()).isTrue();
        assertThat(rollupFor(sharedOnly).ownProviderInUse()).isFalse();
    }

    @Test
    void adminSetsAndClearsTheBudgetCap() {
        Workspace workspace = setupWorkspace("adm-budget");

        webTestClient
                .put()
                .uri("/admin/workspaces/{slug}/llm/budget", workspace.getWorkspaceSlug())
                .headers(h -> h.setBearerAuth(organizationAdmin))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of("monthlyBudgetUsd", "25.00"))
                .exchange()
                .expectStatus()
                .isNoContent()
                .expectBody(Void.class);
        assertThat(BudgetFixtures.limit(jdbc, workspace.getId(), "INSTANCE")).isEqualByComparingTo("25.00");

        webTestClient
                .put()
                .uri("/admin/workspaces/{slug}/llm/budget", workspace.getWorkspaceSlug())
                .headers(h -> h.setBearerAuth(organizationAdmin))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of("unlimited", true))
                .exchange()
                .expectStatus()
                .isNoContent()
                .expectBody(Void.class);
        Workspace stored = workspaceRepository.findById(workspace.getId()).orElseThrow();
        assertThat(BudgetFixtures.limit(jdbc, stored.getId(), "INSTANCE")).isNull();
        assertThat(BudgetFixtures.origin(jdbc, stored.getId(), "INSTANCE")).isEqualTo(LlmBudgetOrigin.ADMIN);
    }

    /** An older client that sends a null amount to remove a budget changes nothing, and learns why. */
    @ParameterizedTest(name = "{0}")
    @ValueSource(
            strings = {
                "{}",
                "{\"monthlyBudgetUsd\": null}",
                "{\"unlimited\": false}",
                "{\"monthlyBudgetUsd\": \"5.00\", \"unlimited\": true}"
            })
    void aBodyWithoutOneChoiceIsRefusedWith422AndChangesNothing(String body) {
        Workspace workspace = setupWorkspace("adm-choice-" + body.length());
        BudgetFixtures.choose(jdbc, workspace.getId(), "INSTANCE", new BigDecimal("9.00"));

        webTestClient
                .put()
                .uri("/admin/workspaces/{slug}/llm/budget", workspace.getWorkspaceSlug())
                .headers(h -> h.setBearerAuth(organizationAdmin))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(body)
                .exchange()
                .expectStatus()
                .isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT)
                .expectBody()
                .jsonPath("$.type")
                .isEqualTo(ProblemType.BUDGET_CHOICE_REQUIRED.uri().toString());
        Workspace stored = workspaceRepository.findById(workspace.getId()).orElseThrow();
        assertThat(BudgetFixtures.limit(jdbc, stored.getId(), "INSTANCE")).isEqualByComparingTo("9.00");
        assertThat(BudgetFixtures.origin(jdbc, stored.getId(), "INSTANCE")).isNull();
    }

    /** A missing workspace takes precedence over a missing choice. */
    @ParameterizedTest
    @ValueSource(strings = {"{}", "{\"monthlyBudgetUsd\": \"25.00\"}"})
    void shouldReturn404BeforeCheckingTheChoiceWhenTheWorkspaceIsMissing(String body) {
        webTestClient
                .put()
                .uri("/admin/workspaces/{slug}/llm/budget", "adm-no-such-workspace")
                .headers(h -> h.setBearerAuth(organizationAdmin))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(body)
                .exchange()
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
    }

    @Test
    void negativeBudgetIsRejectedWith400() {
        Workspace workspace = setupWorkspace("adm-negative");

        webTestClient
                .put()
                .uri("/admin/workspaces/{slug}/llm/budget", workspace.getWorkspaceSlug())
                .headers(h -> h.setBearerAuth(organizationAdmin))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of("monthlyBudgetUsd", "-1.00"))
                .exchange()
                .expectStatus()
                .isBadRequest()
                .expectBody(Void.class);
    }

    /**
     * The fixture stores a perfectly fresh rate first, so the only thing that can be suppressing
     * {@code fx} is the unset property.
     */
    @Test
    void rollupOmitsFxEntirelyWhenNoDisplayCurrencyConfigured() {
        Workspace workspace = setupWorkspace("adm-no-fx");
        seedEvent(workspace, "3.00");
        FxRate rate = new FxRate();
        rate.setRateDate(LocalDate.now(ZoneOffset.UTC));
        rate.setUsdPerEur(new BigDecimal("1.1377"));
        rate.setFetchedAt(Instant.now());
        fxRateRepository.save(rate);

        byte[] body = webTestClient
                .get()
                .uri("/admin/llm/organization-usage")
                .headers(h -> h.setBearerAuth(organizationAdmin))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.fx")
                .doesNotExist()
                .jsonPath("$.workspaces[0].fx")
                .doesNotExist()
                .returnResult()
                .getResponseBody();

        assertThat(new String(body, StandardCharsets.UTF_8)).doesNotContain("\"fx\"");
    }

    @Test
    void nonAdminIsForbidden() {
        webTestClient
                .get()
                .uri("/admin/llm/usage")
                .headers(h -> h.setBearerAuth(MENTOR_TOKEN))
                .exchange()
                .expectStatus()
                .isForbidden()
                .expectBody(Void.class);
    }

    @Test
    void anonymousIsUnauthorized() {
        // 401, not 403: an unauthenticated caller must be told to authenticate. The two are answered
        // by different layers (the entry point vs. @PreAuthorize), so passing the 403 case above says
        // nothing about this one.
        webTestClient
                .get()
                .uri("/admin/llm/usage")
                .exchange()
                .expectStatus()
                .isUnauthorized()
                .expectBody(Void.class);
    }

    @Test
    void settingAWorkspacesBudgetIsRefusedForEachCallerWhoIsNotAnOrganizationAdmin() {
        for (var token : new String[] {MENTOR_TOKEN, ADMIN_TOKEN}) {
            webTestClient
                    .put()
                    .uri("/admin/workspaces/{slug}/llm/budget", "any-workspace")
                    .headers(h -> h.setBearerAuth(token))
                    .contentType(MediaType.APPLICATION_JSON)
                    .bodyValue(Map.of("monthlyBudgetUsd", 1))
                    .exchange()
                    .expectStatus()
                    .isForbidden()
                    .expectBody(Void.class);
        }

        // 403, not the 401 the anonymous *read* above returns: a state-changing request with no
        // `Authorization: Bearer` header is cookie-shaped, so SecurityConfig#requiresCsrf refuses it
        // at the CSRF filter before authentication ever runs. Asserting 401 here would invite someone
        // to "fix" the app by exempting this mutation from CSRF. Either way the handler is unreachable.
        webTestClient
                .put()
                .uri("/admin/workspaces/{slug}/llm/budget", "any-workspace")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of("monthlyBudgetUsd", 1))
                .exchange()
                .expectStatus()
                .isForbidden()
                .expectBody(Void.class);
    }
}
