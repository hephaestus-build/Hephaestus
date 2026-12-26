package de.tum.cit.aet.hephaestus.workflows.proxy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.PinnedParks;
import de.tum.cit.aet.hephaestus.workflows.spi.UsagePricingState;
import de.tum.cit.aet.hephaestus.workflows.usage.LlmBudgetHeadroom;
import de.tum.cit.aet.hephaestus.workflows.usage.LlmBudgetHold;
import de.tum.cit.aet.hephaestus.workflows.usage.LlmBudgetService;
import de.tum.cit.aet.hephaestus.workflows.usage.UsageFundingSource;
import de.tum.cit.aet.hephaestus.workflows.usage.UsageSourceType;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.Mock;

/**
 * The ledger records each model call and its final cost. The gate refuses calls once settled spend reaches
 * the monthly cap. Each new call must also fit its upper bound within the remaining budget.
 */
class ProxyBudgetGateTest extends BaseUnitTest {
    private static final UUID LEASE = UUID.fromString("508d958c-100e-594f-8b4e-6d5c60e59470");

    private static final long WORKSPACE_ID = 42L;
    private static final BigDecimal ONE_DOLLAR = new BigDecimal("1.00");

    @Mock
    private LlmBudgetService budgetService;

    private ProxyBudgetGate gate;

    @BeforeEach
    void setUp() {
        gate = new ProxyBudgetGate(budgetService);
    }

    private static LlmBudgetHeadroom instanceCapOfOneDollar(String spentUsd) {
        return new LlmBudgetHeadroom(new BigDecimal(spentUsd), ONE_DOLLAR, false, null, null, false);
    }

    private static LlmBudgetHeadroom workspaceCapOfOneDollar(String spentUsd) {
        return new LlmBudgetHeadroom(null, null, false, new BigDecimal(spentUsd), ONE_DOLLAR, false);
    }

    private static ProxyRouting.BilledAttempt attempt() {
        return new ProxyRouting.BilledAttempt(UsageSourceType.REVIEW_JOB, UUID.randomUUID(), 0, LEASE);
    }

    private static ProxyRouting routing(@Nullable UsageFundingSource scope) {
        return new ProxyRouting(
                "job:test",
                "openai-completions",
                "https://frozen.example.com/v1",
                scope,
                7L,
                8L,
                WORKSPACE_ID,
                attempt(),
                Instant.now().plusSeconds(60),
                null);
    }

    @Nested
    @DisplayName("the bound: the month's ended calls cannot outspend the cap by more than the calls in flight")
    class TheBound {

        @ParameterizedTest(name = "ended calls that spent ${0} of a $1.00 cap block={1}")
        @CsvSource({"0.99, false", "1.00, true"})
        void aCallIsJudgedOnTheEndedCallsOfTheMonth(String spentUsd, boolean blocked) {
            when(budgetService.headroom(WORKSPACE_ID)).thenReturn(instanceCapOfOneDollar(spentUsd));

            assertThat(gate.isBlocked(routing(UsageFundingSource.INSTANCE))).isEqualTo(blocked);
        }

        @Test
        @DisplayName("a call that ended on this replica counts against the cap at once, though the verdict is cached")
        void aCompletedCallCountsAtOnce() {
            when(budgetService.headroom(WORKSPACE_ID))
                    .thenReturn(instanceCapOfOneDollar("0.60"), instanceCapOfOneDollar("1.20"));

            assertThat(gate.isBlocked(routing(UsageFundingSource.INSTANCE))).isFalse();
            assertThat(gate.isBlocked(routing(UsageFundingSource.INSTANCE)))
                    .as("the cached verdict")
                    .isFalse();
            gate.spent(WORKSPACE_ID);
            assertThat(gate.isBlocked(routing(UsageFundingSource.INSTANCE))).isTrue();

            verify(budgetService, times(2)).headroom(WORKSPACE_ID);
        }
    }

    @Nested
    @DisplayName("the two purses stay separate, and an unattributable attempt is judged against both")
    class WhichPursePays {

        @Test
        @DisplayName("an exhausted host budget does not stop a call the workspace pays for itself")
        void anExhaustedInstancePurseDoesNotBlockAWorkspaceFundedAttempt() {
            when(budgetService.headroom(WORKSPACE_ID))
                    .thenReturn(new LlmBudgetHeadroom(
                            new BigDecimal("500.00"),
                            ONE_DOLLAR,
                            false,
                            new BigDecimal("9.99"),
                            BigDecimal.TEN,
                            false));

            assertThat(gate.isBlocked(routing(UsageFundingSource.WORKSPACE))).isFalse();
        }

        @Test
        @DisplayName("spend on the workspace's own provider counts against the workspace's own cap")
        void workspaceFundedSpendIsJudgedAgainstItsOwnCap() {
            when(budgetService.headroom(WORKSPACE_ID)).thenReturn(workspaceCapOfOneDollar("1.00"));

            assertThat(gate.isBlocked(routing(UsageFundingSource.WORKSPACE))).isTrue();
        }

        @Test
        @DisplayName("a call that a purse without a cap pays is never blocked")
        void aCallOfAnUncappedPurseIsNotBlocked() {
            when(budgetService.headroom(WORKSPACE_ID)).thenReturn(workspaceCapOfOneDollar("1.00"));

            assertThat(gate.isBlocked(routing(UsageFundingSource.INSTANCE))).isFalse();
        }

        @Test
        @DisplayName("an attempt with no known funding source is judged against both purses")
        void anUnattributableAttemptIsJudgedAgainstBothPurses() {
            when(budgetService.headroom(WORKSPACE_ID)).thenReturn(instanceCapOfOneDollar("1.00"));

            assertThat(gate.isBlocked(routing(null))).isTrue();
        }
    }

    @Nested
    @DisplayName("routes with no workspace")
    class NoWorkspace {

        @Test
        @DisplayName("an unattributable route with no workspace never blocks, and never queries the ledger")
        void aRouteWithNoWorkspaceFailsOpen() {
            ProxyRouting noWorkspace = new ProxyRouting(
                    "job:legacy",
                    "openai-completions",
                    "https://frozen.example.com/v1",
                    null,
                    null,
                    null,
                    null,
                    attempt(),
                    Instant.now().plusSeconds(60),
                    null);

            assertThat(gate.isBlocked(noWorkspace)).isFalse();
        }
    }

    @Nested
    @DisplayName("the hold: a call opens only while its purse holds its upper bound")
    class TheHold {

        /** The cached verdict can be five seconds old; the hold reads the ledger again, under the workspace's lock. */
        @Test
        void shouldAskTheLedgersHoldForTheCallsPurseAndBoundNotTheCachedVerdict() {
            when(budgetService.headroom(WORKSPACE_ID)).thenReturn(instanceCapOfOneDollar("0.10"));
            assertThat(gate.isBlocked(routing(UsageFundingSource.INSTANCE))).isFalse();
            var bound = new BigDecimal("0.10");
            when(budgetService.hold(
                            WORKSPACE_ID,
                            UsageSourceType.REVIEW_JOB,
                            UsageFundingSource.INSTANCE,
                            UsagePricingState.PRICED,
                            bound))
                    .thenReturn(LlmBudgetHold.EXHAUSTED);

            assertThat(gate.holdRefusal(
                            routing(UsageFundingSource.INSTANCE),
                            UsageFundingSource.INSTANCE,
                            UsagePricingState.PRICED,
                            bound))
                    .isEqualTo(new ProxyBudgetGate.HoldRefusal(ProxyRefusal.BUDGET, LlmBudgetHold.EXHAUSTED));
        }

        /**
         * A turn whose rates cannot be read opens an instance-funded row on an own-provider route. The hold judges the
         * purse that the row counts under, so the instance cap refuses the row it would otherwise take in.
         */
        @ParameterizedTest
        @EnumSource(
                value = LlmBudgetHold.class,
                names = {"EXHAUSTED", "NOT_CHOSEN"})
        void shouldHoldTheRowsPurseNotTheRoutes(LlmBudgetHold reason) {
            var bound = new BigDecimal("0.10");
            when(budgetService.hold(
                            WORKSPACE_ID,
                            UsageSourceType.REVIEW_JOB,
                            UsageFundingSource.INSTANCE,
                            UsagePricingState.PRICED,
                            bound))
                    .thenReturn(reason);

            assertThat(gate.holdRefusal(
                            routing(UsageFundingSource.WORKSPACE),
                            UsageFundingSource.INSTANCE,
                            UsagePricingState.PRICED,
                            bound))
                    .isEqualTo(new ProxyBudgetGate.HoldRefusal(ProxyRefusal.BUDGET, reason));
            verify(budgetService, never())
                    .hold(
                            WORKSPACE_ID,
                            UsageSourceType.REVIEW_JOB,
                            UsageFundingSource.WORKSPACE,
                            UsagePricingState.PRICED,
                            bound);
        }

        @Test
        void shouldOpenACallThatItsPurseHolds() {
            when(budgetService.hold(
                            WORKSPACE_ID,
                            UsageSourceType.REVIEW_JOB,
                            UsageFundingSource.WORKSPACE,
                            UsagePricingState.PRICED,
                            null))
                    .thenReturn(LlmBudgetHold.FITS);

            assertThat(gate.holdRefusal(
                            routing(UsageFundingSource.WORKSPACE),
                            UsageFundingSource.WORKSPACE,
                            UsagePricingState.PRICED,
                            null))
                    .isNull();
        }

        @Test
        void shouldNeverHoldARouteWithoutAWorkspace() {
            ProxyRouting noWorkspace = new ProxyRouting(
                    "job:legacy",
                    "openai-completions",
                    "https://frozen.example.com/v1",
                    null,
                    null,
                    null,
                    null,
                    attempt(),
                    Instant.now().plusSeconds(60),
                    null);

            assertThat(gate.holdRefusal(
                            noWorkspace, UsageFundingSource.INSTANCE, UsagePricingState.PRICED, BigDecimal.ONE))
                    .isNull();
            verifyNoInteractions(budgetService);
        }

        /**
         * The mentor stops on BUDGET and retries on the next claim for BUDGET_HELD.
         * A sandbox ends its run on either refusal, so its calls keep BUDGET.
         * An unverifiable month, an unbounded call and an unchosen budget are final for everyone.
         */
        @ParameterizedTest(name = "{0} of a {1} call: {2}")
        @CsvSource(
                nullValues = "OPENS",
                value = {
                    "FITS, MENTOR_ATTEMPT, OPENS",
                    "FITS, REVIEW_JOB, OPENS",
                    "HELD_BY_OPEN_CALLS, MENTOR_ATTEMPT, BUDGET_HELD",
                    "HELD_BY_OPEN_CALLS, REVIEW_JOB, BUDGET",
                    "HELD_BY_OPEN_CALLS, CONVERSATION_TURN, BUDGET",
                    "HELD_BY_OPEN_CALLS, PROBE, BUDGET",
                    "UNVERIFIABLE, MENTOR_ATTEMPT, BUDGET",
                    "UNVERIFIABLE, REVIEW_JOB, BUDGET",
                    "EXHAUSTED, MENTOR_ATTEMPT, BUDGET",
                    "EXHAUSTED, REVIEW_JOB, BUDGET",
                    "UNBOUNDED, MENTOR_ATTEMPT, BUDGET",
                    "UNBOUNDED, PROBE, BUDGET",
                    "NOT_CHOSEN, MENTOR_ATTEMPT, BUDGET",
                    "NOT_CHOSEN, REVIEW_JOB, BUDGET"
                })
        void shouldAnswerEachVerdictWithItsRefusal(
                LlmBudgetHold hold, UsageSourceType source, @Nullable ProxyRefusal refusal) {
            assertThat(ProxyBudgetGate.refusal(hold, source)).isEqualTo(refusal);
        }
    }

    @Nested
    class DirectModelCap {}

    /** The proxy serves model calls on virtual threads, and a ledger read must not pin one to its carrier. */
    @Nested
    class VirtualThreads {

        @Test
        void shouldReadTheLedgerWithoutPinningTheVirtualThreadThatAsks() throws Exception {
            when(budgetService.headroom(WORKSPACE_ID)).thenAnswer(read -> {
                Thread.sleep(50); // NOPMD - slow ledger read on purpose
                return instanceCapOfOneDollar("0.10");
            });
            assertThat(PinnedParks.during(() -> gate.isBlocked(routing(UsageFundingSource.INSTANCE))))
                    .as("pinned parks while the ledger was read")
                    .isEmpty();
        }

        @Test
        void shouldReadTheLedgerAgainWhenACallSpentWhileTheVerdictWasRead() throws Exception {
            var reading = new CountDownLatch(1);
            var release = new CountDownLatch(1);
            when(budgetService.headroom(WORKSPACE_ID))
                    .thenAnswer(read -> {
                        reading.countDown();
                        release.await();
                        return instanceCapOfOneDollar("0.60");
                    })
                    .thenReturn(instanceCapOfOneDollar("1.20"));
            Thread first = Thread.ofVirtual().start(() -> gate.isBlocked(routing(UsageFundingSource.INSTANCE)));
            assertThat(reading.await(10, TimeUnit.SECONDS)).isTrue();

            gate.spent(WORKSPACE_ID);
            release.countDown();
            first.join();

            assertThat(gate.isBlocked(routing(UsageFundingSource.INSTANCE)))
                    .as("the verdict read before the spend is not kept")
                    .isTrue();
            verify(budgetService, times(2)).headroom(WORKSPACE_ID);
        }
    }
}
