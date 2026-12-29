package de.tum.cit.aet.hephaestus.aimodels.usage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditEntityType;
import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditEntry;
import de.tum.cit.aet.hephaestus.accounts.auditlog.AuditLog;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunHold;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.aimodels.catalog.InstanceLlmSettingsService;
import de.tum.cit.aet.hephaestus.aimodels.usage.fx.FxRateLookup;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.WorkspacePortFixtures;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.contract.Workspaces;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSummaryQuery;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSummaryQuery.WorkspaceState;
import java.math.BigDecimal;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;

/** The integration test exercises the lock order. These tests check the choice, audit and release of waiting runs. */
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
    private AgentRuns runs;

    @Mock
    private FxRateLookup fxRateLookup;

    private LlmUsageAdminService adminService;
    private LlmUsageService workspaceService;
    private final WorkspaceState workspace = new WorkspaceState(WORKSPACE_ID, SLUG, "ACTIVE", true);

    @Mock
    private WorkspaceSummaryQuery workspaces;

    @BeforeEach
    void setUp() {
        var choices = new WorkspaceBudgets(
                budgetRepository,
                mock(InstanceLlmSettingsService.class),
                workspaces,
                mock(Workspaces.class),
                mock(OwnerScope.class));
        adminService =
                new LlmUsageAdminService(usageRepository, budgetRepository, choices, configAudit, runs, fxRateLookup);
        workspaceService = new LlmUsageService(
                usageRepository,
                WorkspacePortFixtures.queries(workspaceRepository),
                choices,
                llmBudgetService,
                configAudit,
                runs,
                fxRateLookup);
    }

    @Test
    @DisplayName("the instance cap write sets the shared-model cap and frees the jobs held on it")
    void theInstanceCapWriteSetsTheSharedModelCapAndFreesTheJobsHeldOnIt() {
        when(workspaces.findTeamStateForUpdate(SLUG)).thenReturn(Optional.of(workspace));

        adminService.updateBudget(SLUG, new UpdateLlmBudgetRequestDTO(new BigDecimal("250.00"), null));

        verify(budgetRepository).choose(WORKSPACE_ID, "INSTANCE", new BigDecimal("250.00"), null);

        // The audit row must name WHICH purse moved and to what. Recording the own-provider entity
        // type here would attribute the host's spending decision to the workspace that pays its own
        // bills — the two writers are otherwise structurally identical.
        var entry = ArgumentCaptor.forClass(ConfigAuditEntry.class);
        verify(configAudit).record(entry.capture());
        assertThat(entry.getValue().entityType()).isEqualTo(ConfigAuditEntityType.WORKSPACE_INSTANCE_LLM_BUDGET);
        assertThat(entry.getValue().workspaceId()).isEqualTo(WORKSPACE_ID);
        assertThat(entry.getValue().after())
                .isEqualTo(new LlmUsageAdminService.LlmBudgetSnapshot(new BigDecimal("250.00"), LlmBudgetChoice.LIMIT));

        // Raising a cap must free the jobs held on it immediately, not up to an hour later — and only
        // for this workspace, or one admin's raise would un-hold every tenant's parked work.
        verify(runs).releaseHolds(WORKSPACE_ID, AgentRunHold.BUDGET);
    }

    @Test
    void shouldLeaveTheBudgetAndAuditUntouchedWhenTheRequestHasNoChoice() {
        when(workspaces.findTeamStateForUpdate(SLUG)).thenReturn(Optional.of(workspace));
        var request = new UpdateLlmBudgetRequestDTO(null, null);

        assertThatThrownBy(() -> adminService.updateBudget(SLUG, request))
                .isInstanceOf(BudgetChoiceRequiredException.class);

        verifyNoInteractions(budgetRepository);
        verifyNoInteractions(configAudit, runs);
    }

    @Test
    @DisplayName("the own-provider cap write sets the own-provider cap and frees the jobs held on it")
    void theOwnProviderCapWriteSetsTheOwnProviderCapAndFreesTheJobsHeldOnIt() {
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

        verify(runs).releaseHolds(WORKSPACE_ID, AgentRunHold.BUDGET);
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
