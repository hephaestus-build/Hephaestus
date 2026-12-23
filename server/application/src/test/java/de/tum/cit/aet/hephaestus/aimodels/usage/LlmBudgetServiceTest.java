package de.tum.cit.aet.hephaestus.aimodels.usage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.agentruns.spi.UsagePricingState;
import de.tum.cit.aet.hephaestus.agentruns.usage.LlmBudgetBlockReason;
import de.tum.cit.aet.hephaestus.agentruns.usage.UsageFundingSource;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.WorkspacePortFixtures;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import java.math.BigDecimal;
import java.sql.Connection;
import java.time.Instant;
import java.time.YearMonth;
import java.util.Optional;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.springframework.transaction.support.TransactionSynchronizationManager;

class LlmBudgetServiceTest extends BaseUnitTest {

    private static final long WORKSPACE_ID = 42L;

    @Mock
    private LlmUsageEventRepository usageRepository;

    @Mock
    private WorkspaceRepository workspaceRepository;

    @Mock
    private ModelCharges modelCharges;

    private LlmBudgetService budgetService;

    @BeforeEach
    void setUp() {
        budgetService =
                new LlmBudgetService(usageRepository, WorkspacePortFixtures.queries(workspaceRepository), modelCharges);
    }

    private Workspace workspaceWithBudgets(@Nullable BigDecimal instanceBudget, @Nullable BigDecimal byoBudget) {
        Workspace workspace = new Workspace();
        workspace.setId(WORKSPACE_ID);
        workspace.chooseInstanceLlmBudget(instanceBudget);
        workspace.chooseOwnProviderLlmBudget(byoBudget);
        return workspace;
    }

    private LlmBudgetDecision decideWithBudgets(@Nullable BigDecimal instanceBudget, @Nullable BigDecimal byoBudget) {
        when(workspaceRepository.findById(WORKSPACE_ID))
                .thenReturn(Optional.of(workspaceWithBudgets(instanceBudget, byoBudget)));
        return budgetService.decide(WORKSPACE_ID);
    }

    /** Every ledger read stubbed leniently, so a single test can vary one purse at a time. */
    private void stubLedger(String instanceSpend, boolean instanceUnpriced, String byoSpend, boolean byoUnpriced) {
        lenient()
                .when(usageRepository.sumCost(eq(WORKSPACE_ID), any(Instant.class), any(Instant.class)))
                .thenReturn(new BigDecimal(instanceSpend));
        lenient()
                .when(usageRepository.existsUnpricedInstanceFunded(
                        eq(WORKSPACE_ID), any(Instant.class), any(Instant.class)))
                .thenReturn(instanceUnpriced);
        lenient()
                .when(usageRepository.sumByoCost(eq(WORKSPACE_ID), any(Instant.class), any(Instant.class)))
                .thenReturn(new BigDecimal(byoSpend));
        lenient()
                .when(usageRepository.existsUnpricedWorkspaceFunded(
                        eq(WORKSPACE_ID), any(Instant.class), any(Instant.class)))
                .thenReturn(byoUnpriced);
    }

    private static @Nullable BigDecimal cap(@Nullable String value) {
        return value == null || value.isEmpty() ? null : new BigDecimal(value);
    }

    @Nested
    @DisplayName("decide() — one purse's verdict")
    class PurseVerdict {

        @ParameterizedTest(name = "instance cap={0} spend={1} unpriced={2} -> {3}")
        @CsvSource({
            ", 999999.00, true, NONE",
            "10.00, 10.00, false, EXHAUSTED",
            "10.00, 1.00, false, NONE",
            "10.00, 1.00, true, UNPRICED_USAGE_BLOCKED",
            "0, 0, false, EXHAUSTED",
        })
        void theInstancePurseIsBlockedOnlyWhenExhaustedOrUnverifiable(
                String capUsd, String spend, boolean unpriced, LlmBudgetBlockReason expected) {
            stubLedger(spend, unpriced, "0.00", false);

            assertThat(decideWithBudgets(cap(capUsd), null).instanceFunded()).isEqualTo(expected);
        }

        @ParameterizedTest(name = "byo cap={0} spend={1} unpriced={2} -> {3}")
        @CsvSource({
            ", 999999.00, true, NONE",
            "25.00, 25.00, false, EXHAUSTED",
            "25.00, 24.99, false, NONE",
            "25.00, 1.00, true, UNPRICED_USAGE_BLOCKED",
            "0, 0, false, EXHAUSTED",
        })
        void theWorkspaceFundedPurseIsBlockedOnlyWhenExhaustedOrUnverifiable(
                String capUsd, String spend, boolean unpriced, LlmBudgetBlockReason expected) {
            stubLedger("0.00", false, spend, unpriced);

            assertThat(decideWithBudgets(null, cap(capUsd)).workspaceFunded()).isEqualTo(expected);
        }

        @Test
        @DisplayName("an uncapped purse asks the ledger nothing, and EXHAUSTED never probes for unpriced usage")
        void theLedgerReadsAreLazy() {
            stubLedger("999999.00", true, "999999.00", true);

            assertThat(decideWithBudgets(null, null)).isEqualTo(LlmBudgetDecision.ALLOWED);
            verify(usageRepository, never()).sumCost(any(), any(), any());
            verify(usageRepository, never()).sumByoCost(any(), any(), any());

            decideWithBudgets(new BigDecimal("10.00"), new BigDecimal("10.00"));
            // Both purses are provably exhausted from the priced sums alone.
            verify(usageRepository, never()).existsUnpricedInstanceFunded(any(), any(), any());
            verify(usageRepository, never()).existsUnpricedWorkspaceFunded(any(), any(), any());
        }

        @Test
        @DisplayName("an unknown workspace id is allowed on both purses")
        void unknownWorkspaceIdIsNeverBlocked() {
            when(workspaceRepository.findById(99L)).thenReturn(Optional.empty());

            assertThat(budgetService.decide(99L)).isEqualTo(LlmBudgetDecision.ALLOWED);
        }
    }

    /**
     * The rule the whole two-purse design exists for: instance-funded and own-provider spend are
     * different people's money, so neither purse may ever be blocked by the other's state. Each cap is
     * only blocked by a blind spot its OWN owner can clear — an unpriced shared model is the host's to
     * price, an unpriced BYO model the workspace's.
     */
    @Nested
    @DisplayName("decide() — the two purses never contaminate each other")
    class PurseIsolation {

        record Month(
                String instanceCap,
                String instanceSpend,
                boolean instanceUnpriced,
                String byoCap,
                String byoSpend,
                boolean byoUnpriced) {}

        /**
         * The last two rows are the invariant at its extremes — nothing a workspace admin can write (a
         * zero cap, a million dollars of own-provider spend, an unpriceable own-provider model) is an
         * input to the host's verdict, and vice versa.
         *
         * <p>The ledger here is mocked, so what these rows pin is the DECISION logic. The
         * {@code funding_source} SQL predicate that feeds it is proved against a real database by
         * {@code LlmUsageLedgerIntegrationTest#theWorkspacesOwnCapReadsOnlyOwnProviderLedgerRows}.
         */
        static Stream<Arguments> crossPurse() {
            return Stream.of(
                    Arguments.of(
                            new Month("10.00", "0.00", true, "10.00", "0.00", false),
                            LlmBudgetBlockReason.UNPRICED_USAGE_BLOCKED,
                            LlmBudgetBlockReason.NONE,
                            "an unpriced INSTANCE event never blocks the BYO purse"),
                    Arguments.of(
                            new Month("10.00", "0.00", false, "10.00", "0.00", true),
                            LlmBudgetBlockReason.NONE,
                            LlmBudgetBlockReason.UNPRICED_USAGE_BLOCKED,
                            "an unpriced WORKSPACE event never blocks the instance purse"),
                    Arguments.of(
                            new Month("10.00", "10.00", false, "10.00", "0.00", false),
                            LlmBudgetBlockReason.EXHAUSTED,
                            LlmBudgetBlockReason.NONE,
                            "an exhausted instance purse leaves the BYO purse spendable"),
                    Arguments.of(
                            new Month("10.00", "0.00", false, "10.00", "10.00", false),
                            LlmBudgetBlockReason.NONE,
                            LlmBudgetBlockReason.EXHAUSTED,
                            "an exhausted BYO purse leaves the instance purse spendable"),
                    Arguments.of(
                            new Month("10.00", "1.00", true, "0", "999999.00", true),
                            LlmBudgetBlockReason.UNPRICED_USAGE_BLOCKED,
                            LlmBudgetBlockReason.EXHAUSTED,
                            "a maxed-out, unpriceable BYO purse still leaves the instance verdict on its own inputs"),
                    Arguments.of(
                            new Month("10.00", "999999.00", true, "0", "0.00", false),
                            LlmBudgetBlockReason.EXHAUSTED,
                            LlmBudgetBlockReason.EXHAUSTED,
                            "a maxed-out, unpriceable instance purse does not change why the BYO purse is blocked"));
        }

        @ParameterizedTest(name = "{3}")
        @MethodSource("crossPurse")
        void oneBlockedPurseLeavesTheOtherAlone(
                Month month, LlmBudgetBlockReason expectedInstance, LlmBudgetBlockReason expectedByo, String why) {
            stubLedger(month.instanceSpend(), month.instanceUnpriced(), month.byoSpend(), month.byoUnpriced());

            LlmBudgetDecision decision = decideWithBudgets(cap(month.instanceCap()), cap(month.byoCap()));

            assertThat(decision.instanceFunded()).as(why).isEqualTo(expectedInstance);
            assertThat(decision.workspaceFunded()).as(why).isEqualTo(expectedByo);
        }
    }

    /**
     * An unattributable call (null funding source) is judged against BOTH purses — fail-safe, never a
     * way around a cap.
     */
    @Nested
    @DisplayName("LlmBudgetDecision.forFunding with no funding source")
    class UnattributableCalls {

        @Test
        @DisplayName("blocked when EITHER purse is blocked, allowed only when neither is")
        void unknownFundingSourceIsFailSafe() {
            LlmBudgetDecision instanceBlocked =
                    new LlmBudgetDecision(LlmBudgetBlockReason.EXHAUSTED, LlmBudgetBlockReason.NONE);
            LlmBudgetDecision byoBlocked =
                    new LlmBudgetDecision(LlmBudgetBlockReason.NONE, LlmBudgetBlockReason.UNPRICED_USAGE_BLOCKED);

            assertThat(instanceBlocked.forFunding(null)).isEqualTo(LlmBudgetBlockReason.EXHAUSTED);
            assertThat(byoBlocked.forFunding(null)).isEqualTo(LlmBudgetBlockReason.UNPRICED_USAGE_BLOCKED);
            assertThat(LlmBudgetDecision.ALLOWED.forFunding(null)).isEqualTo(LlmBudgetBlockReason.NONE);
            assertThat(LlmBudgetDecision.ALLOWED.blocks(null)).isFalse();
        }
    }

    @Nested
    class Verdict {

        @ParameterizedTest(name = "spend={0} unpriced={1} cap={2} -> {3}")
        @CsvSource({
            "5.00, false, 10.00, WITHIN",
            "10.00, false, 10.00, EXHAUSTED",
            "5.00, true, 10.00, UNVERIFIABLE",
            // Both conditions at once: already-reached-the-cap is the more actionable signal.
            "10.00, true, 10.00, EXHAUSTED",
            // Uncapped can never be EXHAUSTED, but can still be UNVERIFIABLE.
            "999999.00, false, , WITHIN",
            "999999.00, true, , UNVERIFIABLE",
        })
        void theVerdictCombinesSpendUnpricedUsageAndCap(
                String pricedCost, boolean hasUnpriced, String capUsd, LlmBudgetVerdict expected) {
            assertThat(LlmBudgetService.verdictFor(new BigDecimal(pricedCost), hasUnpriced, cap(capUsd)))
                    .isEqualTo(expected);
        }
    }

    @Nested
    @DisplayName("the hold: a call opens only while its purse holds its bound, read under the workspace's lock")
    class Hold {
        private static final Instant DECEMBER = Instant.parse("2026-12-20T12:00:00Z");

        private LlmBudgetHold hold(UsageFundingSource purse, @Nullable String boundUsd) {
            return hold(UsageSourceType.REVIEW_JOB, purse, UsagePricingState.PRICED, boundUsd);
        }

        private LlmBudgetHold hold(
                UsageSourceType source,
                UsageFundingSource purse,
                UsagePricingState pricing,
                @Nullable String boundUsd) {
            return budgetService.hold(
                    WORKSPACE_ID, source, purse, pricing, boundUsd == null ? null : new BigDecimal(boundUsd));
        }

        private void caps(@Nullable String instanceCap, @Nullable String ownProviderCap) {
            when(workspaceRepository.findById(WORKSPACE_ID))
                    .thenReturn(Optional.of(workspaceWithBudgets(cap(instanceCap), cap(ownProviderCap))));
        }

        private void spend(
                String instanceUsd,
                String instanceOpenUsd,
                boolean instanceUnknown,
                String ownProviderUsd,
                String ownProviderOpenUsd,
                boolean ownProviderUnknown) {
            lenient().when(usageRepository.databaseClock()).thenReturn(DECEMBER);
            var window = LlmBudgetService.MonthWindow.of(YearMonth.of(2026, 12));
            lenient()
                    .when(usageRepository.purseSpend(WORKSPACE_ID, window.from(), window.to()))
                    .thenReturn(new LlmUsageEventRepository.PurseSpend() {
                        @Override
                        public BigDecimal getInstanceUsd() {
                            return new BigDecimal(instanceUsd);
                        }

                        @Override
                        public BigDecimal getInstanceOpenUsd() {
                            return new BigDecimal(instanceOpenUsd);
                        }

                        @Override
                        public boolean getInstanceUnknown() {
                            return instanceUnknown;
                        }

                        @Override
                        public BigDecimal getOwnProviderUsd() {
                            return new BigDecimal(ownProviderUsd);
                        }

                        @Override
                        public BigDecimal getOwnProviderOpenUsd() {
                            return new BigDecimal(ownProviderOpenUsd);
                        }

                        @Override
                        public boolean getOwnProviderUnknown() {
                            return ownProviderUnknown;
                        }
                    });
        }

        @ParameterizedTest(name = "spent {0} with {1} open, unknown {2}, bound {3} under $1.00: {4}")
        @CsvSource({
            "0.90, 0.00, false, 0.10, FITS",
            "0.90, 0.00, false, 0.100001, EXHAUSTED",
            "1.00, 0.00, false, 0.00, EXHAUSTED",
            "0.90, 0.80, false, 0.30, HELD_BY_OPEN_CALLS",
            "0.90, 0.80, false, 0.95, EXHAUSTED",
            "0.10, 0.00, true, 0.10, UNVERIFIABLE",
            "0.90, 0.80, true, 0.30, UNVERIFIABLE",
            "1.00, 0.00, true, 0.10, EXHAUSTED"
        })
        void shouldJudgeTheBoundAgainstTheSpendUnderTheLock(
                String spentUsd, String openUsd, boolean unknown, String boundUsd, LlmBudgetHold expected) {
            caps("1.00", null);
            spend(spentUsd, openUsd, unknown, "0", "0", false);

            assertThat(hold(UsageFundingSource.INSTANCE, boundUsd)).isEqualTo(expected);
        }

        /** The lock first, then the clock, then a new statement that reads the spend the previous holder committed. */
        @Test
        void shouldReadTheMonthAndTheSpendOnlyAfterTheLock() {
            caps("1.00", null);
            spend("0", "0", false, "0", "0", false);

            assertThat(hold(UsageFundingSource.INSTANCE, "0.10")).isEqualTo(LlmBudgetHold.FITS);

            var order = inOrder(usageRepository);
            order.verify(usageRepository).lockPurse(WORKSPACE_ID);
            order.verify(usageRepository).databaseClock();
            order.verify(usageRepository).purseSpend(eq(WORKSPACE_ID), any(Instant.class), any(Instant.class));
        }

        @Test
        void shouldTakeTheMonthFromTheDatabaseClock() {
            caps("1.00", null);
            when(usageRepository.databaseClock()).thenReturn(Instant.parse("2027-01-01T00:00:01Z"));
            var january = LlmBudgetService.MonthWindow.of(YearMonth.of(2027, 1));
            when(usageRepository.purseSpend(WORKSPACE_ID, january.from(), january.to()))
                    .thenThrow(new IllegalStateException("read"));

            assertThatThrownBy(() -> hold(UsageFundingSource.INSTANCE, "0.10")).hasMessage("read");
        }

        @Test
        void shouldTakeNoLockForAPurseWithoutACap() {
            caps(null, "1.00");

            assertThat(hold(UsageFundingSource.INSTANCE, null)).isEqualTo(LlmBudgetHold.FITS);
            assertThat(hold(UsageFundingSource.INSTANCE, "100.00")).isEqualTo(LlmBudgetHold.FITS);
            verify(usageRepository, never()).lockPurse(anyLong());
            verify(usageRepository, never()).purseSpend(anyLong(), any(), any());
        }

        /**
         * Nobody chose the shared models' budget. A paid call waits for the choice whether its price is known or not. A
         * free call and an admin's capability probe open. None of them waits for the lock.
         */
        @Test
        void shouldRefuseAPaidCallOnAPurseThatNobodyChoseWithoutTheLock() {
            Workspace workspace = new Workspace();
            workspace.setId(WORKSPACE_ID);
            workspace.chooseOwnProviderLlmBudget(null);
            when(workspaceRepository.findById(WORKSPACE_ID)).thenReturn(Optional.of(workspace));
            var shared = UsageFundingSource.INSTANCE;

            assertThat(hold(UsageSourceType.REVIEW_JOB, shared, UsagePricingState.PRICED, "0.10"))
                    .isEqualTo(LlmBudgetHold.NOT_CHOSEN);
            assertThat(hold(UsageSourceType.MENTOR_ATTEMPT, shared, UsagePricingState.UNPRICED, null))
                    .isEqualTo(LlmBudgetHold.NOT_CHOSEN);
            assertThat(hold(UsageSourceType.REVIEW_JOB, shared, UsagePricingState.NO_CHARGE, "0.10"))
                    .isEqualTo(LlmBudgetHold.FITS);
            assertThat(hold(UsageSourceType.PROBE, shared, UsagePricingState.PRICED, "0.10"))
                    .isEqualTo(LlmBudgetHold.FITS);
            assertThat(hold(UsageSourceType.REVIEW_JOB, UsageFundingSource.WORKSPACE, UsagePricingState.PRICED, "0.10"))
                    .isEqualTo(LlmBudgetHold.FITS);
            verify(usageRepository, never()).lockPurse(anyLong());
            verify(usageRepository, never()).purseSpend(anyLong(), any(), any());
        }

        @Test
        void shouldTakeNoLockForAWorkspaceThatIsGone() {
            when(workspaceRepository.findById(WORKSPACE_ID)).thenReturn(Optional.empty());

            assertThat(hold(UsageFundingSource.INSTANCE, "0.10")).isEqualTo(LlmBudgetHold.FITS);
            verify(usageRepository, never()).lockPurse(anyLong());
        }

        /** Nobody can say what an unbounded call adds, so a capped purse refuses it before it waits for the lock. */
        @Test
        void shouldRefuseACallWithoutABoundOnACappedPurse() {
            caps(null, "1.00");

            assertThat(hold(UsageFundingSource.WORKSPACE, null)).isEqualTo(LlmBudgetHold.UNBOUNDED);
            verify(usageRepository, never()).lockPurse(anyLong());
        }

        @Test
        void shouldJudgeEachPurseOnlyAgainstItsOwnCap() {
            caps("1.00", "1.00");
            spend("1.00", "0", false, "0.10", "0", false);

            assertThat(hold(UsageFundingSource.WORKSPACE, "0.50")).isEqualTo(LlmBudgetHold.FITS);
            assertThat(hold(UsageFundingSource.INSTANCE, "0.50")).isEqualTo(LlmBudgetHold.EXHAUSTED);
        }

        /** A purse's own unknown spend makes it unverifiable; the other purse's never does. */
        @Test
        void shouldJudgeOnlyTheUnknownSpendOfThePurseThatPays() {
            caps("1.00", "1.00");
            spend("0.10", "0", false, "0.10", "0", true);

            assertThat(hold(UsageFundingSource.INSTANCE, "0.30")).isEqualTo(LlmBudgetHold.FITS);
            assertThat(hold(UsageFundingSource.WORKSPACE, "0.30")).isEqualTo(LlmBudgetHold.UNVERIFIABLE);
        }

        /**
         * Under REPEATABLE READ or SERIALIZABLE the spend read after the lock sees the snapshot of the transaction's first
         * statement, before the lock, so two holds could share one headroom. The hold refuses such a transaction before
         * it reads anything.
         */
        @ParameterizedTest
        @ValueSource(ints = {Connection.TRANSACTION_REPEATABLE_READ, Connection.TRANSACTION_SERIALIZABLE})
        void shouldRefuseATransactionWhoseSnapshotPredatesTheLock(int isolation) {
            TransactionSynchronizationManager.setCurrentTransactionIsolationLevel(isolation);
            try {
                assertThatThrownBy(() -> hold(UsageFundingSource.INSTANCE, "0.10"))
                        .isInstanceOf(IllegalStateException.class)
                        .hasMessageContaining("READ COMMITTED");
            } finally {
                TransactionSynchronizationManager.setCurrentTransactionIsolationLevel(null);
            }
            verifyNoInteractions(usageRepository, workspaceRepository);
        }

        /** A transaction that declares READ COMMITTED, or no isolation and so the connection's default, is held. */
        @ParameterizedTest
        @NullSource
        @ValueSource(ints = Connection.TRANSACTION_READ_COMMITTED)
        void shouldHoldUnderReadCommittedOrTheDefault(@Nullable Integer isolation) {
            caps("1.00", null);
            spend("0", "0", false, "0", "0", false);
            TransactionSynchronizationManager.setCurrentTransactionIsolationLevel(isolation);
            try {
                assertThat(hold(UsageFundingSource.INSTANCE, "0.10")).isEqualTo(LlmBudgetHold.FITS);
            } finally {
                TransactionSynchronizationManager.setCurrentTransactionIsolationLevel(null);
            }
            verify(usageRepository).lockPurse(WORKSPACE_ID);
        }

        @Test
        void shouldNeverHoldAPersonalCall() {
            assertThatThrownBy(() -> budgetService.hold(
                            WORKSPACE_ID,
                            UsageSourceType.PERSONAL_CONVERSATION,
                            UsageFundingSource.INSTANCE,
                            UsagePricingState.PRICED,
                            BigDecimal.ONE))
                    .isInstanceOf(IllegalArgumentException.class);
            verifyNoInteractions(usageRepository, workspaceRepository);
        }
    }

    @Nested
    class MonthWindow {

        @ParameterizedTest(name = "{0}-{1} = [{2}, {3})")
        @CsvSource({
            "2026, 7, 2026-07-01T00:00:00Z, 2026-08-01T00:00:00Z",
            "2026, 12, 2026-12-01T00:00:00Z, 2027-01-01T00:00:00Z",
        })
        void windowIsAHalfOpenUtcCalendarMonth(int year, int month, String from, String to) {
            LlmBudgetService.MonthWindow window = LlmBudgetService.MonthWindow.of(YearMonth.of(year, month));

            assertThat(window.from()).isEqualTo(Instant.parse(from));
            assertThat(window.to()).isEqualTo(Instant.parse(to));
        }
    }
}
