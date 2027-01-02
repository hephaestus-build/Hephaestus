package de.tum.cit.aet.hephaestus.ai.usage;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.ai.budgets.AdminWorkspaceLlmUsageDTO;
import de.tum.cit.aet.hephaestus.ai.budgets.LlmBudgetRepository;
import de.tum.cit.aet.hephaestus.ai.budgets.LlmBudgetService;
import de.tum.cit.aet.hephaestus.ai.budgets.LlmBudgetVerdict;
import de.tum.cit.aet.hephaestus.ai.budgets.LlmUsageAdminService;
import de.tum.cit.aet.hephaestus.ai.budgets.LlmUsageService;
import de.tum.cit.aet.hephaestus.ai.budgets.OrganizationLlmUsageReportDTO;
import de.tum.cit.aet.hephaestus.ai.budgets.WorkspaceBudgets;
import de.tum.cit.aet.hephaestus.ai.budgets.WorkspaceLlmUsageReportDTO;
import de.tum.cit.aet.hephaestus.ai.models.UsageFundingSource;
import de.tum.cit.aet.hephaestus.ai.models.spi.UsagePricingState;
import de.tum.cit.aet.hephaestus.ai.providers.LlmProperties;
import de.tum.cit.aet.hephaestus.ai.usage.fx.FxRate;
import de.tum.cit.aet.hephaestus.ai.usage.fx.FxRateLookup;
import de.tum.cit.aet.hephaestus.ai.usage.fx.FxRateRepository;
import de.tum.cit.aet.hephaestus.context.entities.actors.scm.ProviderUser;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.platform.audit.spi.AuditLog;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ActorPlaces;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.WorkspacePortFixtures;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.ObjectMapper;

class LlmUsageFxDisplayIntegrationTest extends AbstractWorkspaceIntegrationTest {
    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    private static final YearMonth CURRENT = YearMonth.now(ZoneOffset.UTC);

    @Autowired
    private LlmUsageEventRepository usageRepository;

    @Autowired
    private LlmBudgetRepository budgetRepository;

    @Autowired
    private FxRateRepository fxRateRepository;

    @Autowired
    private WorkspaceRepository workspaceRepository;

    @Autowired
    private LlmBudgetService budgetService;

    @Autowired
    private AuditLog configAudit;

    @Autowired
    private Clock clock;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private WorkspaceBudgets budgets;

    @Autowired
    private ActorPlaces places;

    @Autowired
    private ApplicationEventPublisher events;

    private LlmUsageService usageService;
    private LlmUsageAdminService adminService;

    @BeforeEach
    void setUpServices() {
        LlmProperties properties = new LlmProperties(
                "EUR",
                new LlmProperties.Egress(false, List.of(), false),
                new LlmProperties.Fx(LlmProperties.ECB_DAILY_URL));
        FxRateLookup rates = new FxRateLookup(fxRateRepository, clock, properties);
        usageService = new LlmUsageService(
                usageRepository,
                WorkspacePortFixtures.queries(workspaceRepository),
                budgets,
                budgetService,
                configAudit,
                rates);
        adminService = new LlmUsageAdminService(
                usageRepository, budgetRepository, budgets, places, configAudit, rates, events);
    }

    @Test
    void shouldIncludeEurRateWithoutConvertingWorkspaceCosts() {
        Workspace workspace = workspace("fx-workspace");
        seedEvent(workspace, "10.00");
        LocalDate today = seedTodaysRate();

        WorkspaceLlmUsageReportDTO report = usageService.getWorkspaceReport(workspace.getId(), CURRENT);

        assertThat(report.fx()).isNotNull();
        assertThat(report.fx().currencyCode()).isEqualTo("EUR");
        assertThat(report.fx().ratePerUsd()).isEqualByComparingTo("0.878966");
        assertThat(report.fx().rateDate()).isEqualTo(today);
        assertThat(report.instanceTotalCostUsd()).isEqualByComparingTo("10.00");
    }

    @Test
    void shouldSerializeRateOnceOnAdminEnvelope() throws Exception {
        Workspace first = workspace("fx-admin-a");
        Workspace second = workspace("fx-admin-b");
        seedEvent(first, "1.00");
        seedEvent(second, "2.00");
        LocalDate today = seedTodaysRate();

        OrganizationLlmUsageReportDTO report = adminService.getOrganizationReport(CURRENT);
        String json = objectMapper.writeValueAsString(report);

        assertThat(report.month()).isEqualTo(CURRENT.toString());
        assertThat(report.workspaces())
                .extracting(AdminWorkspaceLlmUsageDTO::workspaceSlug)
                .containsExactlyInAnyOrder(first.getWorkspaceSlug(), second.getWorkspaceSlug());
        assertThat(report.fx()).isNotNull();
        assertThat(report.fx().rateDate()).isEqualTo(today);
        assertThat(report.fx().source()).isEqualTo("ECB");
        assertThat(json.split("\\\"fx\\\"", -1)).hasSize(2);
    }

    @Test
    void shouldJudgeBudgetInUsdWhenDisplayRateWouldUndercutIt() {
        Workspace workspace = workspace("fx-verdict-usd");
        BudgetFixtures.choose(jdbc, workspace.getId(), "INSTANCE", new BigDecimal("8.00"));
        seedEvent(workspace, "9.00");
        seedTodaysRate();

        WorkspaceLlmUsageReportDTO report = usageService.getWorkspaceReport(workspace.getId(), CURRENT);

        assertThat(report.fx()).isNotNull();
        assertThat(report.instanceTotalCostUsd()).isEqualByComparingTo("9.00");
        assertThat(report.instanceBudgetVerdict()).isEqualTo(LlmBudgetVerdict.EXHAUSTED);
        assertThat(report.instancePaused()).isTrue();
    }

    @Test
    void shouldOmitRateWhenStoredRateIsStale() {
        Workspace workspace = workspace("fx-stale");
        seedEvent(workspace, "10.00");
        FxRate stale = new FxRate();
        stale.setRateDate(LocalDate.now(ZoneOffset.UTC).minusDays(8));
        stale.setUsdPerEur(new BigDecimal("1.1377"));
        stale.setFetchedAt(Instant.now());
        fxRateRepository.save(stale);

        assertThat(usageService.getWorkspaceReport(workspace.getId(), CURRENT).fx())
                .isNull();
    }

    private Workspace workspace(String slug) {
        ProviderUser owner = persistUser(slug + "-owner");
        Workspace workspace = createWorkspace(slug, "Fx " + slug, slug + "-org", AccountType.ORG, owner);
        ensureAdminMembership(workspace);
        return workspace;
    }

    private void seedEvent(Workspace workspace, String cost) {
        LlmUsageEvent event = new LlmUsageEvent();
        event.setId(UUID.randomUUID());
        event.setWorkspaceId(workspace.getId());
        event.setJobType("PRACTICE_REVIEW");
        event.setSourceType(UsageSourceType.REVIEW_JOB);
        event.setSourceId(UUID.randomUUID());
        event.setModel("claude-sonnet-5");
        event.setCostUsd(new BigDecimal(cost));
        event.setPricingState(UsagePricingState.PRICED);
        event.setFundingSource(UsageFundingSource.INSTANCE);
        event.setOccurredAt(
                CURRENT.atDay(1).atStartOfDay(ZoneOffset.UTC).toInstant().plusSeconds(3600));
        event.setStartedAt(event.getOccurredAt());
        LedgerCaller.save(usageRepository, event);
    }

    private LocalDate seedTodaysRate() {
        LocalDate today = LocalDate.now(ZoneOffset.UTC);
        FxRate rate = new FxRate();
        rate.setRateDate(today);
        rate.setUsdPerEur(new BigDecimal("1.1377"));
        rate.setFetchedAt(Instant.now());
        fxRateRepository.save(rate);
        return today;
    }
}
