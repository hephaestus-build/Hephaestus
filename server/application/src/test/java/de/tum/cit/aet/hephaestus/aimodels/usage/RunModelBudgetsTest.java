package de.tum.cit.aet.hephaestus.aimodels.usage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.agentruns.run.model.ModelRoute;
import de.tum.cit.aet.hephaestus.agentruns.run.model.ModelTarget;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelBudgets;
import de.tum.cit.aet.hephaestus.agentruns.usage.LlmBudgetBlockReason;
import de.tum.cit.aet.hephaestus.agentruns.usage.UsageFundingSource;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.WorkspacePortFixtures;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.spi.DataHandlingTier;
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

    @Mock
    private ModelCharges modelCharges;

    private RunModelBudgets budgets;

    @BeforeEach
    void setUp() {
        budgets =
                new LlmBudgetService(usageRepository, WorkspacePortFixtures.queries(workspaceRepository), modelCharges);
    }

    private static ModelRoute route(UsageFundingSource funding) {
        return new ModelRoute(
                WORKSPACE_ID, 5L, funding, DataHandlingTier.CLOUD, new ModelTarget(funding, 8L, 9L, WORKSPACE_ID));
    }

    /** The host's purse is spent; the workspace's own provider has an unpriced call under its cap. */
    private void spentInstanceAndUnpricedOwnProvider() {
        Workspace workspace = new Workspace();
        workspace.setId(WORKSPACE_ID);
        workspace.chooseInstanceLlmBudget(new BigDecimal("10.00"));
        workspace.chooseOwnProviderLlmBudget(new BigDecimal("25.00"));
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

        assertThat(budgets.verdict(WORKSPACE_ID, route(UsageFundingSource.INSTANCE)))
                .isEqualTo(LlmBudgetBlockReason.EXHAUSTED);
        assertThat(budgets.verdict(WORKSPACE_ID, route(UsageFundingSource.WORKSPACE)))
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
        workspace.chooseInstanceLlmBudget(null);
        workspace.chooseOwnProviderLlmBudget(null);
        when(workspaceRepository.findById(WORKSPACE_ID)).thenReturn(Optional.of(workspace));

        assertThat(budgets.verdict(WORKSPACE_ID, null)).isEqualTo(LlmBudgetBlockReason.NONE);
        assertThat(budgets.verdict(WORKSPACE_ID, route(UsageFundingSource.INSTANCE)))
                .isEqualTo(LlmBudgetBlockReason.NONE);
    }

    /**
     * Nobody chose the own provider's cap. A paid model of that purse waits for the choice. A free model, the shared
     * models' purse and a run whose route is not known yet do not.
     */
    @Test
    void shouldRefuseOnlyAPaidModelOfThePurseThatNobodyChose() {
        Workspace workspace = new Workspace();
        workspace.setId(WORKSPACE_ID);
        workspace.chooseInstanceLlmBudget(null);
        when(workspaceRepository.findById(WORKSPACE_ID)).thenReturn(Optional.of(workspace));
        ModelRoute ownProvider = route(UsageFundingSource.WORKSPACE);

        assertThat(budgets.verdict(WORKSPACE_ID, ownProvider)).isEqualTo(LlmBudgetBlockReason.NOT_CHOSEN);
        assertThat(budgets.verdict(WORKSPACE_ID, route(UsageFundingSource.INSTANCE)))
                .isEqualTo(LlmBudgetBlockReason.NONE);
        assertThat(budgets.verdict(WORKSPACE_ID, null)).isEqualTo(LlmBudgetBlockReason.NONE);
        when(modelCharges.free(ownProvider)).thenReturn(true);
        assertThat(budgets.verdict(WORKSPACE_ID, ownProvider)).isEqualTo(LlmBudgetBlockReason.NONE);
    }
}
