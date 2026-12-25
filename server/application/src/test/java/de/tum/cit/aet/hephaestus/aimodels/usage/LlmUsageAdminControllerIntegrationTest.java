package de.tum.cit.aet.hephaestus.aimodels.usage;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.agentruns.catalog.LlmApiProtocol;
import de.tum.cit.aet.hephaestus.agentruns.spi.UsagePricingState;
import de.tum.cit.aet.hephaestus.agentruns.usage.UsageFundingSource;
import de.tum.cit.aet.hephaestus.aimodels.catalog.WorkspaceLlmConnection;
import de.tum.cit.aet.hephaestus.aimodels.catalog.WorkspaceLlmConnectionRepository;
import de.tum.cit.aet.hephaestus.aimodels.catalog.WorkspaceLlmModel;
import de.tum.cit.aet.hephaestus.aimodels.catalog.WorkspaceLlmModelRepository;
import de.tum.cit.aet.hephaestus.platform.errors.ProblemType;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.spi.LlmBudgetOrigin;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;

@Tag("integration")
class LlmUsageAdminControllerIntegrationTest extends AbstractWorkspaceIntegrationTest {

    @BeforeEach
    void setUpAdminIdentity() {
        persistUser("admin");
    }

    private static final String ADMIN_TOKEN = "mock-jwt-token-for-admin-user";
    private static final String MENTOR_TOKEN = "mock-jwt-token-for-mentor-user";

    @Autowired
    private WebTestClient webTestClient;

    @Autowired
    private LlmUsageEventRepository usageRepository;

    @Autowired
    private WorkspaceRepository workspaceRepository;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private WorkspaceLlmConnectionRepository workspaceLlmConnectionRepository;

    @Autowired
    private WorkspaceLlmModelRepository workspaceLlmModelRepository;

    private Workspace setupWorkspace(String slug) {
        User owner = persistUser(slug + "-owner");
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
        usageRepository.save(event);
    }

    private AdminWorkspaceLlmUsageDTO rollupFor(Workspace workspace) {
        AdminLlmUsageReportDTO report = webTestClient
                .get()
                .uri("/admin/llm/usage")
                .headers(h -> h.setBearerAuth(ADMIN_TOKEN))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(AdminLlmUsageReportDTO.class)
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
        spender.chooseInstanceLlmBudget(new BigDecimal("2.00"));
        workspaceRepository.save(spender);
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
    void adminSeesTheWorkspacesOwnCapAndVerdictWithoutItAffectingTheInstanceVerdict() {
        Workspace workspace = setupWorkspace("adm-byo");
        workspace.chooseInstanceLlmBudget(new BigDecimal("100.00")); // host cap: nowhere near reached
        workspace.chooseOwnProviderLlmBudget(new BigDecimal("5.00")); // workspace's own cap: reached
        workspaceRepository.save(workspace);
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
        workspace.chooseInstanceLlmBudget(null);
        workspace.chooseOwnProviderLlmBudget(new BigDecimal("5.00"));
        workspaceRepository.save(workspace);

        var row = rollupFor(workspace);

        assertThat(row.instanceBudgetChoice()).isEqualTo(LlmBudgetChoice.NO_LIMIT);
        assertThat(row.ownProviderBudgetChoice()).isEqualTo(LlmBudgetChoice.LIMIT);
    }

    /** Each verdict is only ever UNVERIFIABLE from a blind spot its own owner can clear. */
    @Test
    void anUnpricedOwnProviderEventLeavesTheInstanceVerdictUntouched() {
        Workspace workspace = setupWorkspace("adm-byo-unpriced");
        workspace.chooseInstanceLlmBudget(new BigDecimal("100.00"));
        workspace.chooseOwnProviderLlmBudget(new BigDecimal("100.00"));
        workspaceRepository.save(workspace);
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
        workspace.chooseInstanceLlmBudget(new BigDecimal("1.50"));
        workspaceRepository.save(workspace);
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
        usageRepository.save(unmeasured);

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
                .headers(h -> h.setBearerAuth(ADMIN_TOKEN))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of("monthlyBudgetUsd", "25.00"))
                .exchange()
                .expectStatus()
                .isNoContent()
                .expectBody(Void.class);
        assertThat(workspaceRepository.findById(workspace.getId()).orElseThrow().getMonthlyLlmBudgetUsd())
                .isEqualByComparingTo("25.00");

        webTestClient
                .put()
                .uri("/admin/workspaces/{slug}/llm/budget", workspace.getWorkspaceSlug())
                .headers(h -> h.setBearerAuth(ADMIN_TOKEN))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of("unlimited", true))
                .exchange()
                .expectStatus()
                .isNoContent()
                .expectBody(Void.class);
        Workspace stored = workspaceRepository.findById(workspace.getId()).orElseThrow();
        assertThat(stored.getMonthlyLlmBudgetUsd()).isNull();
        assertThat(stored.getMonthlyLlmBudgetUnlimitedOrigin()).isEqualTo(LlmBudgetOrigin.ADMIN);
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
        workspace.chooseInstanceLlmBudget(new BigDecimal("9.00"));
        workspaceRepository.save(workspace);

        webTestClient
                .put()
                .uri("/admin/workspaces/{slug}/llm/budget", workspace.getWorkspaceSlug())
                .headers(h -> h.setBearerAuth(ADMIN_TOKEN))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(body)
                .exchange()
                .expectStatus()
                .isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT)
                .expectBody()
                .jsonPath("$.type")
                .isEqualTo(ProblemType.BUDGET_CHOICE_REQUIRED.uri().toString());
        Workspace stored = workspaceRepository.findById(workspace.getId()).orElseThrow();
        assertThat(stored.getMonthlyLlmBudgetUsd()).isEqualByComparingTo("9.00");
        assertThat(stored.getMonthlyLlmBudgetUnlimitedOrigin()).isNull();
    }

    /** A missing workspace takes precedence over a missing choice. */
    @ParameterizedTest
    @ValueSource(strings = {"{}", "{\"monthlyBudgetUsd\": \"25.00\"}"})
    void shouldReturn404BeforeCheckingTheChoiceWhenTheWorkspaceIsMissing(String body) {
        webTestClient
                .put()
                .uri("/admin/workspaces/{slug}/llm/budget", "adm-no-such-workspace")
                .headers(h -> h.setBearerAuth(ADMIN_TOKEN))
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
                .headers(h -> h.setBearerAuth(ADMIN_TOKEN))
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
    @ResourceLock("the exchange rates of the instance")
    void rollupOmitsFxEntirelyWhenNoDisplayCurrencyConfigured() {
        Workspace workspace = setupWorkspace("adm-no-fx");
        seedEvent(workspace, "3.00");
        // Another test may store the rate of today at the same moment.
        jdbc.update("INSERT INTO fx_rate (rate_date, usd_per_eur, fetched_at)"
                + " VALUES ((now() AT TIME ZONE 'UTC')::date, 1.1377, now())"
                + " ON CONFLICT (rate_date) DO UPDATE SET fetched_at = excluded.fetched_at");

        byte[] body = webTestClient
                .get()
                .uri("/admin/llm/usage")
                .headers(h -> h.setBearerAuth(ADMIN_TOKEN))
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
    void settingAWorkspacesBudgetIsRefusedForBothANonAdminAndAnAnonymousCaller() {
        webTestClient
                .put()
                .uri("/admin/workspaces/{slug}/llm/budget", "any-workspace")
                .headers(h -> h.setBearerAuth(MENTOR_TOKEN))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of("monthlyBudgetUsd", 1))
                .exchange()
                .expectStatus()
                .isForbidden()
                .expectBody(Void.class);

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
