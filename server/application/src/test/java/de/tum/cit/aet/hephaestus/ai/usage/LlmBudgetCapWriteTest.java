package de.tum.cit.aet.hephaestus.ai.usage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.ai.budgets.BudgetChoiceRequiredException;
import de.tum.cit.aet.hephaestus.ai.budgets.LlmBudgetChoice;
import de.tum.cit.aet.hephaestus.ai.budgets.LlmBudgetRepository;
import de.tum.cit.aet.hephaestus.ai.budgets.LlmBudgetService;
import de.tum.cit.aet.hephaestus.ai.budgets.LlmUsageAdminService;
import de.tum.cit.aet.hephaestus.ai.budgets.LlmUsageService;
import de.tum.cit.aet.hephaestus.ai.budgets.UpdateLlmBudgetRequestDTO;
import de.tum.cit.aet.hephaestus.ai.budgets.WorkspaceBudgets;
import de.tum.cit.aet.hephaestus.ai.models.InstanceLlmSettingsService;
import de.tum.cit.aet.hephaestus.ai.providers.runtime.SessionWaits;
import de.tum.cit.aet.hephaestus.ai.usage.fx.FxRateLookup;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.Workspaces;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceSummaryQuery;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceSummaryQuery.WorkspaceState;
import de.tum.cit.aet.hephaestus.platform.audit.spi.AdminAction;
import de.tum.cit.aet.hephaestus.platform.audit.spi.AuditLog;
import de.tum.cit.aet.hephaestus.platform.audit.spi.ConfigAuditEntityType;
import de.tum.cit.aet.hephaestus.platform.audit.spi.ConfigAuditEntry;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ActorPlaces;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.WorkspacePortFixtures;
import java.math.BigDecimal;
import java.time.YearMonth;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.springframework.context.ApplicationEventPublisher;

/** The integration test exercises the lock order. These tests check the choice and the audit. */
class LlmBudgetCapWriteTest extends BaseUnitTest {

    private static final Long WORKSPACE_ID = 7L;
    private static final String SLUG = "acme";

    @Mock
    private LlmUsageEventRepository usageRepository;

    @Mock
    private LlmBudgetRepository budgetRepository;

    @Mock
    private WorkspaceRepository workspaceRepository;

    @Mock
    private LlmBudgetService llmBudgetService;

    @Mock
    private AuditLog configAudit;

    @Mock
    private FxRateLookup fxRateLookup;

    private LlmUsageAdminService adminService;
    private LlmUsageService workspaceService;

    @Mock
    private ApplicationEventPublisher events;

    private final WorkspaceState workspace = new WorkspaceState(WORKSPACE_ID, SLUG, "ACTIVE", true);

    @Mock
    private WorkspaceSummaryQuery workspaces;

    @BeforeEach
    void setUp() {
        var choices = new WorkspaceBudgets(
                events,
                budgetRepository,
                mock(InstanceLlmSettingsService.class),
                workspaces,
                mock(Workspaces.class),
                mock(OwnerScope.class));
        adminService = new LlmUsageAdminService(
                usageRepository, budgetRepository, choices, mock(ActorPlaces.class), configAudit, fxRateLookup, events);
        workspaceService = new LlmUsageService(
                usageRepository,
                WorkspacePortFixtures.queries(workspaceRepository),
                choices,
                llmBudgetService,
                configAudit,
                fxRateLookup);
    }

    @Test
    void shouldRequireAnAuditRecordForAnInstallationChoiceAndItsReversal() {
        var limit = new AdminAction.InstallationBudgetChanged(BigDecimal.TEN, false);
        when(configAudit.adminAction(limit)).thenReturn(true);
        adminService.chooseInstallation(new UpdateLlmBudgetRequestDTO(BigDecimal.TEN, null));
        verify(events).publishEvent(new SessionWaits.BudgetChanged());
        verify(budgetRepository).chooseInstallation(BigDecimal.TEN, "ADMIN");
        assertThatThrownBy(() -> adminService.chooseInstallation(new UpdateLlmBudgetRequestDTO(null, true)))
                .isInstanceOf(IllegalStateException.class);
        verify(configAudit).adminAction(new AdminAction.InstallationBudgetChanged(null, true));
        assertThatThrownBy(adminService::clearInstallation).isInstanceOf(IllegalStateException.class);
        verify(configAudit).adminAction(new AdminAction.InstallationBudgetChanged(null, false));
    }

    @Test
    void shouldIncludeInstallationOnlyCostsInHistoryWithoutAttributingThemToAnOrganization() {
        var month = YearMonth.of(2021, 2);
        when(usageRepository.organizationTotals(month.atDay(1)))
                .thenReturn(List.of(
                        new LlmUsageEventRepository.OrganizationTotal(42L, BigDecimal.TEN, BigDecimal.ONE, 1, false),
                        new LlmUsageEventRepository.OrganizationTotal(null, BigDecimal.ONE, BigDecimal.ZERO, 0, true)));
        var report = adminService.getReport(month);
        assertThat(report.organizations()).singleElement().satisfies(row -> {
            assertThat(row.organizationId()).isEqualTo(42L);
            assertThat(row.confirmedCostUsd()).isEqualByComparingTo("10");
        });
        assertThat(report.installation().confirmedCostUsd()).isEqualByComparingTo("11");
        assertThat(report.installation().unmeasured().calls()).isOne();
        assertThat(report.installation().unknown()).isTrue();
    }

    @Test
    @DisplayName("the instance cap write sets the shared-model cap")
    void theInstanceCapWriteSetsTheSharedModelCap() {
        when(workspaces.findTeamStateForUpdate(SLUG)).thenReturn(Optional.of(workspace));

        adminService.updateBudget(SLUG, new UpdateLlmBudgetRequestDTO(new BigDecimal("250.00"), null));

        verify(budgetRepository).choose(WORKSPACE_ID, "INSTANCE", new BigDecimal("250.00"), null);
        verify(events).publishEvent(new SessionWaits.Changed(WORKSPACE_ID));

        // The audit row must name WHICH purse moved and to what. Recording the own-provider entity
        // type here would attribute the host's spending decision to the workspace that pays its own
        // bills — the two writers are otherwise structurally identical.
        var entry = ArgumentCaptor.forClass(ConfigAuditEntry.class);
        verify(configAudit).record(entry.capture());
        assertThat(entry.getValue().entityType()).isEqualTo(ConfigAuditEntityType.WORKSPACE_INSTANCE_LLM_BUDGET);
        assertThat(entry.getValue().workspaceId()).isEqualTo(WORKSPACE_ID);
        assertThat(entry.getValue().after())
                .isEqualTo(new LlmUsageAdminService.LlmBudgetSnapshot(new BigDecimal("250.00"), LlmBudgetChoice.LIMIT));
    }

    @Test
    void shouldLeaveTheBudgetAndAuditUntouchedWhenTheRequestHasNoChoice() {
        when(workspaces.findTeamStateForUpdate(SLUG)).thenReturn(Optional.of(workspace));
        var request = new UpdateLlmBudgetRequestDTO(null, null);

        assertThatThrownBy(() -> adminService.updateBudget(SLUG, request))
                .isInstanceOf(BudgetChoiceRequiredException.class);

        verifyNoInteractions(budgetRepository);
        verifyNoInteractions(configAudit);
    }

    @Test
    @DisplayName("the own-provider cap write sets the own-provider cap")
    void theOwnProviderCapWriteSetsTheOwnProviderCap() {
        when(workspaces.findStateForUpdate(WORKSPACE_ID)).thenReturn(Optional.of(workspace));

        workspaceService.updateOwnProviderBudget(WORKSPACE_ID, new BigDecimal("40.00"));

        verify(budgetRepository).choose(WORKSPACE_ID, "WORKSPACE", new BigDecimal("40.00"), null);

        var entry = ArgumentCaptor.forClass(ConfigAuditEntry.class);
        verify(configAudit).record(entry.capture());
        assertThat(entry.getValue().entityType()).isEqualTo(ConfigAuditEntityType.WORKSPACE_OWN_PROVIDER_LLM_BUDGET);
        assertThat(entry.getValue().workspaceId()).isEqualTo(WORKSPACE_ID);
        assertThat(entry.getValue().after())
                .isEqualTo(new LlmUsageService.OwnProviderLlmBudgetSnapshot(
                        new BigDecimal("40.00"), LlmBudgetChoice.LIMIT));
    }

    @Test
    @DisplayName("choosing no limit records a person's choice, and the audit names the choice it replaced")
    void choosingNoLimitRecordsAPersonsChoiceAndTheAuditNamesTheChoiceItReplaced() {
        when(workspaces.findTeamStateForUpdate(SLUG)).thenReturn(Optional.of(workspace));

        adminService.updateBudget(SLUG, new UpdateLlmBudgetRequestDTO(null, true));

        verify(budgetRepository).choose(WORKSPACE_ID, "INSTANCE", null, "ADMIN");
        var entry = ArgumentCaptor.forClass(ConfigAuditEntry.class);
        verify(configAudit).record(entry.capture());
        assertThat(entry.getValue().before())
                .isEqualTo(new LlmUsageAdminService.LlmBudgetSnapshot(null, LlmBudgetChoice.NOT_CHOSEN));
        assertThat(entry.getValue().after())
                .isEqualTo(new LlmUsageAdminService.LlmBudgetSnapshot(null, LlmBudgetChoice.NO_LIMIT));
    }
}
