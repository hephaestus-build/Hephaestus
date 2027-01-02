package de.tum.cit.aet.hephaestus.context.sync.inbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationContext;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.ProviderEvents;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataAccessResourceFailureException;

class ProviderEventClaimersTest extends BaseUnitTest {

    private final ProviderEventConsumer consumer = mock(ProviderEventConsumer.class);
    private final ProviderEventNotifications notifications = new ProviderEventNotifications(null);
    private final ProviderEventClaimers claimers = new ProviderEventClaimers(
            consumer,
            notifications,
            ProviderEventConsumerPropertiesFixture.defaults(),
            StoredEventHandling.organizations(new OrganizationContext(1, "localhost", true)));

    @Test
    void shouldCountOnlyFailedClaimsAndFreeTheSlotWhenRecordingTheOutcomeFails() {
        var store = mock(ProviderEventStore.class);
        var dispatcher = mock(ProviderEventHandlerResolver.class);
        var keys = List.of(new EventTypeKey(IntegrationKind.GITHUB, "installation.installation"));
        when(dispatcher.claimableKeys()).thenReturn(keys);
        String subject = "github.?.?.installation";
        when(dispatcher.dispatch(subject))
                .thenReturn(Optional.of(StoredEventHandling.handler(keys.getFirst(), steps -> {})));
        var event = new ProviderEventStore.Claimed(
                12L,
                null,
                new ProviderEvent(subject, ProviderEvents.details(), new byte[0], Instant.EPOCH),
                1,
                0,
                3,
                null);
        var failure = new DataAccessResourceFailureException("database unavailable");
        when(store.claim(
                        any(),
                        eq(keys),
                        argThat(turn ->
                                turn.allowance() == 1 && turn.fullProvider().isEmpty()),
                        any()))
                .thenThrow(failure)
                .thenReturn(Optional.of(new ProviderEventStore.Assignment("github", event, true)))
                .thenReturn(Optional.empty());
        when(store.complete(12L, 3)).thenThrow(failure);
        var registry = new SimpleMeterRegistry();
        var clock = Clock.systemUTC();
        var worker = new ProviderEventConsumer(
                store,
                dispatcher,
                List.of(),
                StoredEventHandling.dispatchFor(store),
                mock(ProviderEventErrorHandler.class),
                EventTraceContexts.none(),
                new ProviderEventMetrics(registry, clock, EventTraceContexts.subjects()),
                notifications,
                ProviderEventConsumerPropertiesFixture.defaults(),
                mock(ApplicationEventPublisher.class),
                clock);
        try {
            assertThat(worker.claimAndHandle()).isFalse();
            assertThat(worker.claimAndHandle()).isTrue();
            assertThat(worker.claimAndHandle()).isFalse();
            assertThat(registry.get(InboxMetricNames.CLAIM_FAILURES).counter().count())
                    .isOne();
            verify(store).complete(12L, 3);
            // With two slots, a leaked GitHub reservation would exclude GitHub from the third call.
            verify(store, times(3))
                    .claim(
                            any(),
                            eq(keys),
                            argThat(turn ->
                                    turn.allowance() == 1 && turn.fullProvider().isEmpty()),
                            any());
        } finally {
            worker.close();
            registry.close();
        }
    }

    @Test
    void shouldClaimOnEachThreadUntilStoppedAndClaimAgainAfterARestart() throws InterruptedException {
        var claimed = new CountDownLatch(2);
        when(consumer.claimAndHandle()).thenAnswer(invocation -> {
            claimed.countDown();
            return false;
        });

        claimers.start();
        assertThat(claimed.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(claimers.isRunning()).isTrue();
        assertThat(claimers.alive()).isEqualTo(2);

        claimers.stop();
        assertThat(claimers.isRunning()).isFalse();
        assertThat(claimers.alive()).isZero();
        verify(consumer).stopping();

        var claimedAgain = new CountDownLatch(1);
        when(consumer.claimAndHandle()).thenAnswer(invocation -> {
            claimedAgain.countDown();
            return false;
        });
        claimers.start();
        try {
            assertThat(claimedAgain.await(5, TimeUnit.SECONDS)).isTrue();
        } finally {
            claimers.stop();
        }
    }

    @Test
    void shouldWakeAnIdleClaimerWhenThisServerQueuesAnEvent() throws InterruptedException {
        var looks = new AtomicInteger();
        when(consumer.claimAndHandle()).thenAnswer(invocation -> {
            looks.incrementAndGet();
            return false;
        });

        claimers.start();
        try {
            // Both claimers found nothing and wait for the idle poll.
            await().atMost(Duration.ofSeconds(5))
                    .until(() -> claimerThreads().size() == 2
                            && claimerThreads().stream()
                                    .allMatch(thread -> thread.getState() == Thread.State.TIMED_WAITING));
            int idle = looks.get();
            notifications.queued();
            // The notification ends both waits before the poll would.
            await().atMost(ProviderEventClaimers.IDLE_POLL.minusSeconds(1)).until(() -> looks.get() >= idle + 2);
        } finally {
            claimers.stop();
        }
    }

    private static List<Thread> claimerThreads() {
        return Thread.getAllStackTraces().keySet().stream()
                .filter(thread -> thread.getName().startsWith("provider-event-claimer-"))
                .toList();
    }
}
