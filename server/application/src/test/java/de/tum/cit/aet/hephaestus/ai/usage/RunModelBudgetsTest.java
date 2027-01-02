package de.tum.cit.aet.hephaestus.ai.usage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.ai.budgets.LlmBudget;
import de.tum.cit.aet.hephaestus.ai.budgets.LlmBudgetBlockReason;
import de.tum.cit.aet.hephaestus.ai.budgets.LlmBudgetRepository;
import de.tum.cit.aet.hephaestus.ai.budgets.LlmBudgetService;
import de.tum.cit.aet.hephaestus.ai.budgets.WorkspaceBudgets;
import de.tum.cit.aet.hephaestus.ai.budgets.run.model.RunModelBudgets;
import de.tum.cit.aet.hephaestus.ai.models.UsageFundingSource;
import de.tum.cit.aet.hephaestus.ai.models.run.model.ModelRoute;
import de.tum.cit.aet.hephaestus.ai.models.run.model.ModelTarget;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.DataHandlingTier;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.math.BigDecimal;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;

/** A run reads the same cap verdict through {@link RunModelBudgets} that AI Models decides for each purse. */
class RunModelBudgetsTest extends BaseUnitTest {

    private static final long WORKSPACE_ID = 42L;

    @Mock
    private LlmBudgetRepository totals;

    @Mock
    private WorkspaceBudgets balances;

    @Mock
    private ModelCharges modelCharges;

    private RunModelBudgets budgets;

    @BeforeEach
    void setUp() {
        budgets = new LlmBudgetService(totals, balances, modelCharges);
    }

    private static ModelRoute route(UsageFundingSource funding) {
        return new ModelRoute(
                WORKSPACE_ID, 5L, funding, DataHandlingTier.CLOUD, new ModelTarget(funding, 8L, 9L, WORKSPACE_ID));
    }

    /** The host's purse is spent; the workspace's own provider has an unpriced call under its cap. */
    private void spentInstanceAndUnpricedOwnProvider() {
        when(balances.read(WORKSPACE_ID))
                .thenReturn(new WorkspaceBudgets.Pair(
                        new LlmBudget.Balance(
                                "INSTANCE",
                                BigDecimal.TEN,
                                null,
                                BigDecimal.TEN,
                                BigDecimal.ZERO,
                                BigDecimal.ZERO,
                                0,
                                false),
                        new LlmBudget.Balance(
                                "WORKSPACE",
                                new BigDecimal("25"),
                                null,
                                BigDecimal.ONE,
                                BigDecimal.ZERO,
                                BigDecimal.ZERO,
                                0,
                                true)));
    }

    private static LlmBudget.Balance unlimited(String purse) {
        return new LlmBudget.Balance(purse, null, "ADMIN", BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, 0, false);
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
    void shouldStopPaidWorkOfEveryPurseAtTheLimitOfTheOrganization() {
        when(balances.read(WORKSPACE_ID))
                .thenReturn(new WorkspaceBudgets.Pair(unlimited("INSTANCE"), unlimited("WORKSPACE")));
        when(totals.organizationBalance(null))
                .thenReturn(Optional.of(new LlmBudget.Balance(
                        "ORGANIZATION",
                        BigDecimal.TEN,
                        null,
                        BigDecimal.TEN,
                        BigDecimal.ZERO,
                        BigDecimal.ZERO,
                        0,
                        false)));
        ModelRoute free = route(UsageFundingSource.INSTANCE);
        ModelRoute paid = route(UsageFundingSource.WORKSPACE);
        when(modelCharges.free(free)).thenReturn(true);
        when(modelCharges.free(paid)).thenReturn(false);

        assertThat(budgets.verdict(WORKSPACE_ID, null)).isEqualTo(LlmBudgetBlockReason.ORGANIZATION_LIMIT);
        assertThat(budgets.verdict(WORKSPACE_ID, paid)).isEqualTo(LlmBudgetBlockReason.ORGANIZATION_LIMIT);
        assertThat(budgets.verdict(WORKSPACE_ID, free)).isEqualTo(LlmBudgetBlockReason.NONE);
    }

    @Test
    void shouldAllowAWorkspaceWithoutCaps() {
        when(balances.read(WORKSPACE_ID))
                .thenReturn(new WorkspaceBudgets.Pair(unlimited("INSTANCE"), unlimited("WORKSPACE")));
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
        when(balances.read(WORKSPACE_ID))
                .thenReturn(new WorkspaceBudgets.Pair(unlimited("INSTANCE"), LlmBudget.Balance.empty("WORKSPACE")));
        ModelRoute ownProvider = route(UsageFundingSource.WORKSPACE);

        assertThat(budgets.verdict(WORKSPACE_ID, ownProvider)).isEqualTo(LlmBudgetBlockReason.NOT_CHOSEN);
        assertThat(budgets.verdict(WORKSPACE_ID, route(UsageFundingSource.INSTANCE)))
                .isEqualTo(LlmBudgetBlockReason.NONE);
        assertThat(budgets.verdict(WORKSPACE_ID, null)).isEqualTo(LlmBudgetBlockReason.NONE);
        when(modelCharges.free(ownProvider)).thenReturn(true);
        assertThat(budgets.verdict(WORKSPACE_ID, ownProvider)).isEqualTo(LlmBudgetBlockReason.NONE);
    }
}
