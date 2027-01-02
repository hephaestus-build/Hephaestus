package de.tum.cit.aet.hephaestus.ai.usage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.ai.budgets.LlmBudget;
import de.tum.cit.aet.hephaestus.ai.budgets.LlmBudgetDecision;
import de.tum.cit.aet.hephaestus.ai.budgets.LlmBudgetService;
import de.tum.cit.aet.hephaestus.ai.budgets.LlmBudgetVerdict;
import de.tum.cit.aet.hephaestus.ai.budgets.LlmUsageService;
import de.tum.cit.aet.hephaestus.ai.budgets.WorkspaceBudgets;
import de.tum.cit.aet.hephaestus.ai.usage.fx.FxRateLookup;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.platform.audit.spi.AuditLog;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.WorkspacePortFixtures;
import java.math.BigDecimal;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;

class LlmUsageServiceTest extends BaseUnitTest {
    private static final long WORKSPACE_ID = 42L;

    @Mock
    private LlmUsageEventRepository usageRepository;

    @Mock
    private WorkspaceRepository workspaceRepository;

    @Mock
    private LlmBudgetService budgetService;

    @Mock
    private FxRateLookup fxRateLookup;

    /**
     * A call that holds a bound of $0.50 ends at $0.20 while the report reads. The cap sum that a later read gives
     * already holds the measured $0.20; less the bound that an earlier read gave, it would show $0.70 as confirmed.
     */
    @Test
    void shouldReportConfirmedSpendFromTheReadThatGaveTheBoundsWhenACallEndsBetweenReads() {
        Workspace workspace = new Workspace();
        workspace.setId(WORKSPACE_ID);
        when(workspaceRepository.findById(WORKSPACE_ID)).thenReturn(Optional.of(workspace));
        var balances = mock(WorkspaceBudgets.class);
        when(balances.read(WORKSPACE_ID))
                .thenReturn(new WorkspaceBudgets.Pair(
                        new LlmBudget.Balance(
                                "INSTANCE",
                                new BigDecimal("1.40"),
                                null,
                                BigDecimal.ONE,
                                new BigDecimal("0.50"),
                                new BigDecimal("0.50"),
                                1,
                                false),
                        LlmBudget.Balance.empty("WORKSPACE")));
        when(budgetService.decide(WORKSPACE_ID)).thenReturn(LlmBudgetDecision.ALLOWED);
        var service = new LlmUsageService(
                usageRepository,
                WorkspacePortFixtures.queries(workspaceRepository),
                balances,
                budgetService,
                mock(AuditLog.class),
                fxRateLookup);

        var report = service.getWorkspaceReport(WORKSPACE_ID, YearMonth.now(ZoneOffset.UTC));

        assertThat(report.instanceTotalCostUsd()).isEqualByComparingTo("1.00");
        assertThat(report.instanceUnmeasured().upperBoundUsd()).isEqualByComparingTo("0.50");
        assertThat(report.instanceBudgetVerdict())
                .as("the cap compares the confirmed spend and the bounds of the same read: $1.50")
                .isEqualTo(LlmBudgetVerdict.EXHAUSTED);
    }
}
