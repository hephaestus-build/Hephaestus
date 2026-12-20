package de.tum.cit.aet.hephaestus.aimodels.agent.usage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelBudgets;
import de.tum.cit.aet.hephaestus.agentruns.usage.LlmBudgetBlockReason;
import de.tum.cit.aet.hephaestus.agentruns.usage.UsageFundingSource;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.WorkspacePortFixtures;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;

/** A run reads the same cap verdict through {@link RunModelBudgets} that AI Models decides for each purse. */
class RunModelBudgetsTest extends BaseUnitTest {

    private static final long WORKSPACE_ID = 42L;

    @Mock
    private LlmUsageEventRepository usageRepository;

    @Mock
    private WorkspaceRepository workspaceRepository;

    private RunModelBudgets budgets;

    @BeforeEach
    void setUp() {
        budgets = new LlmBudgetService(usageRepository, WorkspacePortFixtures.queries(workspaceRepository));
    }

    /** The host's purse is spent; the workspace's own provider has an unpriced call under its cap. */
    private void spentInstanceAndUnpricedOwnProvider() {
        Workspace workspace = new Workspace();
        workspace.setId(WORKSPACE_ID);
        workspace.setMonthlyLlmBudgetUsd(new BigDecimal("10.00"));
        workspace.setMonthlyByoLlmBudgetUsd(new BigDecimal("25.00"));
        when(workspaceRepository.findById(WORKSPACE_ID)).thenReturn(Optional.of(workspace));
        lenient()
                .when(usageRepository.sumCost(eq(WORKSPACE_ID), any(Instant.class), any(Instant.class)))
                .thenReturn(new BigDecimal("10.00"));
        lenient()
                .when(usageRepository.existsUnpricedInstanceFunded(
                        eq(WORKSPACE_ID), any(Instant.class), any(Instant.class)))
                .thenReturn(false);
        lenient()
                .when(usageRepository.sumByoCost(eq(WORKSPACE_ID), any(Instant.class), any(Instant.class)))
                .thenReturn(new BigDecimal("1.00"));
        lenient()
                .when(usageRepository.existsUnpricedWorkspaceFunded(
                        eq(WORKSPACE_ID), any(Instant.class), any(Instant.class)))
                .thenReturn(true);
    }

    @Test
    void shouldJudgeOnlyThePurseThatPaysWhenTheFundingIsKnown() {
        spentInstanceAndUnpricedOwnProvider();

        assertThat(budgets.verdict(WORKSPACE_ID, UsageFundingSource.INSTANCE))
                .isEqualTo(LlmBudgetBlockReason.EXHAUSTED);
        assertThat(budgets.verdict(WORKSPACE_ID, UsageFundingSource.WORKSPACE))
                .isEqualTo(LlmBudgetBlockReason.UNPRICED_USAGE_BLOCKED);
    }

    @Test
    void shouldJudgeBothPursesWhenTheFundingIsNotKnownYet() {
        spentInstanceAndUnpricedOwnProvider();

        assertThat(budgets.verdict(WORKSPACE_ID, null)).isEqualTo(LlmBudgetBlockReason.EXHAUSTED);
    }

    @Test
    void shouldAllowAWorkspaceWithoutCaps() {
        Workspace workspace = new Workspace();
        workspace.setId(WORKSPACE_ID);
        when(workspaceRepository.findById(WORKSPACE_ID)).thenReturn(Optional.of(workspace));

        assertThat(budgets.verdict(WORKSPACE_ID, null)).isEqualTo(LlmBudgetBlockReason.NONE);
    }
}
