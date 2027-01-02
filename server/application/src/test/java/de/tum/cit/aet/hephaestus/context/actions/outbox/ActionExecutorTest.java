package de.tum.cit.aet.hephaestus.context.actions.outbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderReply.ThrottleException;
import de.tum.cit.aet.hephaestus.notifications.delivery.email.EmailAdapter;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceSummaryFixtures;
import de.tum.cit.aet.hephaestus.platform.telemetry.logging.LogCapture;
import de.tum.cit.aet.hephaestus.platform.telemetry.metrics.CoreMetrics;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.sql.SQLTimeoutException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.stream.IntStream;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.MDC;
import tools.jackson.databind.json.JsonMapper;

/** The executor's last guard: an adapter that throws never turns a write that may exist into a retry. */
class ActionExecutorTest extends BaseUnitTest {
    private static final UUID ID = UUID.randomUUID();
    private final ActionStore store = mock(ActionStore.class);

    @Test
    void shouldEndUncertainWhenTheAdapterThrowsAfterTheFence() {
        when(store.beginWrite(eq(claim(false)), any(), any(), any())).thenReturn(true);

        ActionResult result = executor(attempt -> {
                    attempt.fence().beginWrite();
                    throw new IllegalStateException("socket closed");
                })
                .run(claim(false));

        assertThat(result).isEqualTo(new ActionResult.Uncertain(ActionStopReason.WRITE_UNCONFIRMED));
        verify(store).settle(eq(claim(false)), eq(result), any());
    }

    @Test
    void shouldPassAdditionalProofToTheStoreAndLeaveTheAttemptUnfencedOnRefusal() {
        BooleanSupplier proof = mock(BooleanSupplier.class);
        when(store.beginWrite(eq(claim(false)), any(), any(), any()))
                .thenAnswer(call -> call.<BooleanSupplier>getArgument(3).getAsBoolean());

        ActionResult result = executor(attempt -> {
                    assertThat(attempt.fence().beginWrite(proof)).isFalse();
                    throw new IllegalStateException("failed without writing");
                })
                .run(claim(false));

        assertThat(result).isEqualTo(new ActionResult.Retry(ActionExecutor.backoff(1)));
        verify(proof).getAsBoolean();
    }

    @Test
    void shouldEndWithdrawnWhenTheSourceRefusesWhateverTheAdapterReturns() {
        askTheSource();
        var adapter = mock(ActionAdapter.class);
        when(adapter.execute(any())).thenAnswer(call -> {
            assertThat(call.<ActionAttempt>getArgument(0).fence().beginWrite()).isFalse();
            return new ActionResult.Abandoned();
        });

        assertThat(executor(attempt -> new ActionResult.Done(null)).run(claim(false), adapter))
                .isEqualTo(new ActionResult.Cancelled(ActionStopReason.WITHDRAWN));
    }

    @Test
    void shouldTellTheAdapterAboutAWriteThatTheSameAttemptStarted() {
        askTheSource();
        var adapter = mock(ActionAdapter.class);
        when(adapter.sourceIsCurrent(any(), any(), anyBoolean())).thenReturn(true);
        when(adapter.execute(any())).thenAnswer(call -> {
            var fence = call.<ActionAttempt>getArgument(0).fence();
            assertThat(fence.beginWrite()).isTrue();
            assertThat(fence.beginWrite()).isTrue();
            return new ActionResult.Done(null);
        });

        assertThat(executor(attempt -> new ActionResult.Done(null)).run(claim(false), adapter))
                .isEqualTo(new ActionResult.Done(null));

        var order = inOrder(adapter);
        order.verify(adapter).sourceIsCurrent(any(), any(), eq(false));
        order.verify(adapter).sourceIsCurrent(any(), any(), eq(true));
    }

    /** The store asks the source as its transaction does. */
    private void askTheSource() {
        when(store.beginWrite(any(), any(), any(), any())).thenAnswer(call -> {
            if (!call.<BooleanSupplier>getArgument(2).getAsBoolean()) throw new ActionStore.SourceWithdrawn();
            return true;
        });
    }

    @Test
    void shouldRetryWhenTheAdapterThrowsBeforeAnyWrite() {
        try (var logs = new LogCapture(ActionExecutor.class)) {
            ActionResult result = executor(attempt -> {
                        throw new IllegalStateException(
                                "contact lookup failed for someone@example.com", new SQLTimeoutException());
                    })
                    .run(claim(false));

            assertThat(result).isEqualTo(new ActionResult.Retry(ActionExecutor.backoff(1)));
            verify(store).settle(eq(claim(false)), eq(result), any());
            assertThat(logs.events("action.attempt.failed"))
                    .as("the event names the action and the failure classes, never the provider's message")
                    .singleElement()
                    .satisfies(fields -> assertThat(fields)
                            .containsEntry("action.id", ID.toString())
                            .containsEntry("action.kind", "EMAIL")
                            .containsEntry("action.attempt", "1")
                            .containsEntry("error.type", IllegalStateException.class.getName())
                            .containsEntry("error.root_type", SQLTimeoutException.class.getName())
                            .doesNotContainKey("workspace.id")
                            .doesNotContainValue("contact lookup failed for someone@example.com"));
        }
    }

    @Test
    void shouldNameTheActionAndItsWorkspaceWhenItEndsUncertain() {
        var executor = executor(attempt -> new ActionResult.Uncertain(ActionStopReason.WRITE_UNCONFIRMED));
        when(store.settle(any(), any(), any()))
                .thenReturn(Optional.of(new ActionStore.Settled(
                        ID,
                        42L,
                        EmailAdapter.KIND,
                        "key",
                        Wanted.PRESENT,
                        ActionState.UNCERTAIN,
                        ActionStopReason.WRITE_UNCONFIRMED,
                        null)));

        try (var logs = new LogCapture(ActionExecutor.class)) {
            executor.run(claim(true));

            assertThat(logs.events("action.ended.uncertain"))
                    .singleElement()
                    .satisfies(fields -> assertThat(fields)
                            .containsEntry("action.id", ID.toString())
                            .containsEntry("workspace.id", "42")
                            .containsEntry("action.reason", "WRITE_UNCONFIRMED"));
        }
    }

    @Test
    void shouldShowEveryAlertedEndAtZeroFromTheStartSoItsFirstCountIsAnIncrease() {
        var meters = new SimpleMeterRegistry();
        new ActionExecutor(
                store,
                JsonMapper.builder().build(),
                WorkspaceSummaryFixtures.active(42L),
                adapters(attempt -> new ActionResult.Done(null)),
                meters);

        assertThat(meters.get(CoreMetrics.ACTION_ENDED).tag("kind", "EMAIL").counters())
                .as("no series for an end that no alert reads")
                .allSatisfy(series -> assertThat(series.count()).isZero())
                .extracting(series ->
                        series.getId().getTag("state") + " " + series.getId().getTag("reason"))
                .containsExactlyInAnyOrder(
                        "UNCERTAIN WRITE_UNCONFIRMED",
                        "UNCERTAIN LEASE_LOST_AFTER_WRITE",
                        "UNCERTAIN RESTORE_UNPROVEN",
                        "FAILED REJECTED",
                        "FAILED NOT_CONFIGURED",
                        "FAILED ATTEMPTS_EXHAUSTED");
    }

    @Test
    void shouldEndUncertainWhenAnEarlierAttemptMayHaveWritten() {
        ActionResult result = executor(attempt -> {
                    throw new IllegalStateException("readback failed");
                })
                .run(claim(true));

        assertThat(result).isEqualTo(new ActionResult.Uncertain(ActionStopReason.WRITE_UNCONFIRMED));
    }

    @Test
    void shouldReadBackAgainWhenAKindThatCanReadBackThrowsAfterTheFence() {
        ActionResult result = executor(attempt -> {
                    throw new IllegalStateException("socket closed");
                })
                .run(new ActionStore.Claim(
                        ID,
                        42L,
                        SlackMessageAdapter.CONSENT,
                        "key",
                        "v0:key",
                        "{}",
                        2,
                        7L,
                        true,
                        Seen.UNKNOWN,
                        null,
                        null));

        assertThat(result).isEqualTo(new ActionResult.Reread(ActionExecutor.backoff(2)));
    }

    @Test
    void shouldWaitForALimitWithoutSpendingAnAttemptWhenNothingWasWritten() {
        ActionResult result = executor(attempt -> {
                    throw new IllegalStateException(
                            new ThrottleException(Instant.now().plusSeconds(7200)));
                })
                .run(claim(false));

        assertThat(result)
                .isInstanceOfSatisfying(
                        ActionResult.Defer.class,
                        defer -> assertThat(defer.after())
                                .isBetween(Duration.ofSeconds(7190), Duration.ofSeconds(7201)));
    }

    @Test
    void shouldReadBackNoEarlierThanTheLimitEndsWhenAnEarlierAttemptMayHaveWritten() {
        ActionResult result = executor(attempt -> {
                    throw new ThrottleException(Instant.now().plusSeconds(7200));
                })
                .run(new ActionStore.Claim(
                        ID,
                        42L,
                        SlackMessageAdapter.CONSENT,
                        "key",
                        "v0:key",
                        "{}",
                        2,
                        7L,
                        true,
                        Seen.UNKNOWN,
                        null,
                        null));

        assertThat(result)
                .isInstanceOfSatisfying(
                        ActionResult.Reread.class,
                        reread -> assertThat(reread.after())
                                .isBetween(Duration.ofSeconds(7190), Duration.ofSeconds(7201)));
    }

    /** On one replica, a notice that waits for its provider holds one slot, and the next run claims another kind's action. */
    @Test
    void shouldRunAnotherKindsActionWhileANoticeAttemptStillWaits() throws Exception {
        var noticeWaits = new CountDownLatch(1);
        var executor = executor(
                attempt -> {
                    if (attempt.kind().equals(SlackMessageAdapter.NOTICE)) awaitQuietly(noticeWaits);
                    return new ActionResult.Done(null);
                },
                ActionExecutor.LEASE);
        when(store.claim(anyInt(), any()))
                .thenReturn(List.of(claim(SlackMessageAdapter.NOTICE)))
                .thenReturn(List.of(claim(SlackMessageAdapter.CONSENT)));

        var notice = executor.startDue();
        var announcement = executor.startDue();

        assertThat(announcement)
                .singleElement()
                .satisfies(
                        attempt -> assertThat(attempt.get(5, TimeUnit.SECONDS)).isEqualTo(new ActionResult.Done(null)));
        assertThat(notice)
                .singleElement()
                .satisfies(attempt -> assertThat(attempt).isNotDone());
        verify(store).claim(eq(ActionExecutor.SLOTS - 1), any());
        noticeWaits.countDown();
        assertThat(executor.awaitIdle(Duration.ofSeconds(5))).isTrue();
    }

    @Test
    void shouldNeverRunMoreAttemptsAtOnceThanItHasSlots() {
        var release = new CountDownLatch(1);
        var running = new AtomicInteger();
        var most = new AtomicInteger();
        var executor = executor(
                attempt -> {
                    most.accumulateAndGet(running.incrementAndGet(), Math::max);
                    awaitQuietly(release);
                    running.decrementAndGet();
                    return new ActionResult.Done(null);
                },
                ActionExecutor.LEASE);
        when(store.claim(anyInt(), any())).thenAnswer(call -> claims(call.getArgument(0)));

        assertThat(executor.startDue()).hasSize(ActionExecutor.SLOTS);
        assertThat(executor.startDue()).isEmpty();
        Awaitility.await().atMost(Duration.ofSeconds(5)).until(() -> running.get() == ActionExecutor.SLOTS);
        assertThat(executor.startDue()).isEmpty();

        release.countDown();
        assertThat(executor.awaitIdle(Duration.ofSeconds(5))).isTrue();
        assertThat(most.get()).isEqualTo(ActionExecutor.SLOTS);
        verify(store, times(1)).claim(anyInt(), any());
    }

    /**
     * A provider that holds a call past the lease keeps its thread, but not its slot: the reaper owns its action. The
     * slot comes back once, so the capacity stays {@link ActionExecutor#SLOTS} after the late attempts end.
     */
    @Test
    void shouldFreeTheSlotOfAnAttemptWhoseLeaseRanOutExactlyOnce() {
        var release = new CountDownLatch(1);
        var hanging = new AtomicInteger();
        var executor = executor(
                attempt -> {
                    hanging.incrementAndGet();
                    awaitQuietly(release);
                    hanging.decrementAndGet();
                    return new ActionResult.Done(null);
                },
                Duration.ofMillis(200));
        var limits = new CopyOnWriteArrayList<Integer>();
        when(store.claim(anyInt(), any())).thenAnswer(call -> {
            limits.add(call.getArgument(0));
            return claims(call.getArgument(0));
        });
        assertThat(executor.startDue()).hasSize(ActionExecutor.SLOTS);

        Awaitility.await()
                .atMost(Duration.ofSeconds(5))
                .until(() -> !executor.startDue().isEmpty());

        assertThat(hanging.get()).as("the late calls still run").isGreaterThanOrEqualTo(ActionExecutor.SLOTS);
        release.countDown();
        Awaitility.await().atMost(Duration.ofSeconds(5)).until(() -> hanging.get() == 0);
        assertThat(executor.awaitIdle(Duration.ofSeconds(5))).isTrue();
        executor.startDue();
        assertThat(limits.getLast()).isEqualTo(ActionExecutor.SLOTS);
    }

    /** Spring pauses an inactive test context through the lifecycle and resumes it: the executor claims again. */
    @Test
    void shouldClaimAgainWhenStartedAfterAStop() throws Exception {
        var executor = executor(attempt -> new ActionResult.Done(null));
        when(store.claim(anyInt(), any())).thenReturn(List.of(claim(SlackMessageAdapter.CONSENT)));

        executor.stop();
        assertThat(executor.startDue()).isEmpty();
        verify(store, never()).claim(anyInt(), any());
        executor.start();
        var resumed = executor.startDue();

        assertThat(resumed)
                .singleElement()
                .satisfies(
                        attempt -> assertThat(attempt.get(5, TimeUnit.SECONDS)).isEqualTo(new ActionResult.Done(null)));
    }

    @Test
    void shouldEndTheOtherStaleActionsAndStillClaimWhenOneDomainRowFails() {
        UUID failing = UUID.randomUUID();
        UUID ending = UUID.randomUUID();
        var executor = executor(attempt -> new ActionResult.Done(null));
        when(store.findStale(anyInt())).thenReturn(List.of(failing, ending));
        when(store.endStale(eq(failing), any())).thenThrow(new IllegalStateException("domain row refused"));
        when(store.endStale(eq(ending), any())).thenReturn(Optional.empty());
        when(store.claim(anyInt(), any())).thenReturn(List.of());

        executor.runDue();

        verify(store).endStale(eq(ending), any());
        verify(store).claim(anyInt(), any());
        verify(store, never()).deleteEnded(any());

        executor.deleteEnded();
        verify(store).deleteEnded(ActionExecutor.RETENTION);
    }

    /** An adapter's own records name the action; the caller's log context is back after the attempt. */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldNameTheActionInTheLogContextOfItsAttemptAndRestoreTheCallers(boolean failure) {
        var during = new AtomicReference<Map<String, String>>();
        MDC.put("workspace.id", "9");
        MDC.put("traceId", "0123456789abcdef0123456789abcdef");
        try {
            executor(attempt -> {
                        during.set(MDC.getCopyOfContextMap());
                        assertThat(OrganizationJobs.currentWorkspace()).contains(42L);
                        if (failure) throw new IllegalStateException("adapter failed");
                        return new ActionResult.Done(null);
                    })
                    .run(new ActionStore.Claim(
                            ID, 42L, EmailAdapter.KIND, "key", "v0:key", "{}", 3, 7L, false, Seen.NOTHING, null, null));

            assertThat(OrganizationJobs.currentWorkspace()).isEmpty();
            assertThat(during.get())
                    .containsEntry("action.id", ID.toString())
                    .containsEntry("action.kind", "EMAIL")
                    .containsEntry("action.attempt", "3")
                    .containsEntry("workspace.id", "42")
                    .containsEntry("traceId", "0123456789abcdef0123456789abcdef");
            assertThat(MDC.getCopyOfContextMap())
                    .isEqualTo(Map.of("workspace.id", "9", "traceId", "0123456789abcdef0123456789abcdef"));
        } finally {
            MDC.clear();
        }
    }

    /** An instance-level action has no workspace: it does not inherit the caller's. */
    @Test
    void shouldNotNameTheCallersWorkspaceForAnInstanceLevelAction() {
        var during = new AtomicReference<Map<String, String>>();
        MDC.put("workspace.id", "9");
        try {
            executor(attempt -> {
                        during.set(MDC.getCopyOfContextMap());
                        return new ActionResult.Done(null);
                    })
                    .run(claim(false));

            assertThat(during.get()).doesNotContainKey("workspace.id").containsEntry("action.id", ID.toString());
            assertThat(MDC.get("workspace.id")).isEqualTo("9");
        } finally {
            MDC.clear();
        }
    }

    private ActionExecutor executor(Function<ActionAttempt, ActionResult> execute) {
        return executor(execute, ActionExecutor.LEASE);
    }

    private ActionExecutor executor(Function<ActionAttempt, ActionResult> execute, Duration lease) {
        when(store.settle(any(), any(), any())).thenReturn(Optional.empty());
        return new ActionExecutor(
                store,
                JsonMapper.builder().build(),
                WorkspaceSummaryFixtures.active(42L),
                adapters(execute),
                new SimpleMeterRegistry(),
                lease);
    }

    private static List<ActionStore.Claim> claims(int count) {
        return IntStream.range(0, count).mapToObj(n -> claim(EmailAdapter.KIND)).toList();
    }

    private static ActionStore.Claim claim(ActionKind kind) {
        return new ActionStore.Claim(
                UUID.randomUUID(),
                kind.instanceLevel() ? null : 42L,
                kind,
                "key",
                "v0:key",
                "{}",
                1,
                7L,
                false,
                Seen.NOTHING,
                null,
                null);
    }

    private static void awaitQuietly(CountDownLatch latch) {
        try {
            latch.await();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private static List<ActionAdapter> adapters(Function<ActionAttempt, ActionResult> execute) {
        return ActionTestSupport.adapters(execute);
    }

    private static ActionStore.Claim claim(boolean writeStarted) {
        return new ActionStore.Claim(
                ID,
                null,
                EmailAdapter.KIND,
                "key",
                "v0:key",
                "{}",
                1,
                7L,
                writeStarted,
                writeStarted ? Seen.UNKNOWN : Seen.NOTHING,
                null,
                null);
    }
}
