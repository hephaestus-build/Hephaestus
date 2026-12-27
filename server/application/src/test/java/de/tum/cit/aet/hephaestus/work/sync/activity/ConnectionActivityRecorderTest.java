package de.tum.cit.aet.hephaestus.work.sync.activity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionAccessRestoredEvent;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycleEvent;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLocks;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.sync.SyncStateChangedEvent;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Optional;
import java.util.function.Consumer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.UnexpectedRollbackException;
import org.springframework.transaction.support.TransactionTemplate;

class ConnectionActivityRecorderTest extends BaseUnitTest {

    private static final long WORKSPACE_ID = 1L;
    private static final long CONNECTION_ID = 10L;
    private static final long OTHER_CONNECTION_ID = 20L;

    @Mock
    private ActiveConnections connections;

    @Mock
    private ConnectionLocks locks;

    @Mock
    private ConnectionActivityRepository activityRepository;

    @Mock
    private ApplicationEventPublisher eventPublisher;

    @Mock
    private TransactionTemplate transactionTemplate;

    private MutableClock clock;
    private ConnectionActivityRecorder recorder;

    @BeforeEach
    void setUp() {
        clock = new MutableClock(Instant.parse("2026-07-14T10:00:00Z"), ZoneId.of("UTC"));
        lenient()
                .doAnswer(invocation -> {
                    Consumer<TransactionStatus> action = invocation.getArgument(0);
                    action.accept(mock(TransactionStatus.class));
                    return null;
                })
                .when(transactionTemplate)
                .executeWithoutResult(any());
        recorder = new ConnectionActivityRecorder(
                connections, locks, activityRepository, eventPublisher, clock, transactionTemplate);
    }

    @Test
    void recordEventProcessed_twoCallsWithinThrottleWindow_writesOnce() {
        stubActiveConnection(WORKSPACE_ID, IntegrationKind.GITHUB, CONNECTION_ID);

        recorder.recordEventProcessed(WORKSPACE_ID, IntegrationKind.GITHUB, "push");
        clock.advance(Duration.ofSeconds(5)); // still inside the 15s throttle window
        recorder.recordEventProcessed(WORKSPACE_ID, IntegrationKind.GITHUB, "push");

        verify(activityRepository, times(1)).upsertActivity(eq(CONNECTION_ID), eq(WORKSPACE_ID), any(), eq("push"));
        verify(eventPublisher, times(1)).publishEvent(any(SyncStateChangedEvent.class));
    }

    @Test
    void recordEventProcessed_secondCallAfterThrottleWindow_writesAgain() {
        stubActiveConnection(WORKSPACE_ID, IntegrationKind.GITHUB, CONNECTION_ID);

        recorder.recordEventProcessed(WORKSPACE_ID, IntegrationKind.GITHUB, "push");
        clock.advance(Duration.ofSeconds(16)); // past the 15s throttle window
        recorder.recordEventProcessed(WORKSPACE_ID, IntegrationKind.GITHUB, "pull_request");

        verify(activityRepository, times(2)).upsertActivity(eq(CONNECTION_ID), eq(WORKSPACE_ID), any(), any());
    }

    @Test
    void recordEventProcessed_noActiveConnection_noOp() {
        when(connections.findActiveId(WORKSPACE_ID, IntegrationKind.GITHUB)).thenReturn(Optional.empty());

        recorder.recordEventProcessed(WORKSPACE_ID, IntegrationKind.GITHUB, "push");

        verifyNoInteractions(activityRepository);
        verifyNoInteractions(eventPublisher);
    }

    @Test
    void recordEventProcessed_repositoryThrows_neverPropagates() {
        stubActiveConnection(WORKSPACE_ID, IntegrationKind.GITHUB, CONNECTION_ID);
        doThrow(new RuntimeException("boom"))
                .when(activityRepository)
                .upsertActivity(anyLong(), anyLong(), any(), any());

        assertThatCode(() -> recorder.recordEventProcessed(WORKSPACE_ID, IntegrationKind.GITHUB, "push"))
                .doesNotThrowAnyException();
    }

    @Test
    void recordEventProcessed_transactionCommitFails_neverPropagates() {
        doThrow(new UnexpectedRollbackException("commit failed"))
                .when(transactionTemplate)
                .executeWithoutResult(any());

        assertThatCode(() -> recorder.recordEventProcessed(WORKSPACE_ID, IntegrationKind.GITHUB, "push"))
                .doesNotThrowAnyException();
    }

    @Test
    void invalidate_forcesReResolutionOfConnectionIdOnNextCall() {
        stubActiveConnection(WORKSPACE_ID, IntegrationKind.GITHUB, CONNECTION_ID);
        recorder.recordEventProcessed(WORKSPACE_ID, IntegrationKind.GITHUB, "push");
        verify(connections, times(1)).findActiveId(WORKSPACE_ID, IntegrationKind.GITHUB);

        var ended =
                new ConnectionLifecycleEvent.Deactivated(CONNECTION_ID, WORKSPACE_ID, IntegrationKind.GITHUB, 2, true);
        var active = new ConnectionAccessRestoredEvent(
                OTHER_CONNECTION_ID, WORKSPACE_ID, IntegrationKind.GITHUB, 1, true, clock.instant());
        recorder.onDeactivated(ended);
        recorder.onActivated(active);
        recorder.onActivated(active);
        recorder.onDeactivated(ended);
        stubActiveConnection(WORKSPACE_ID, IntegrationKind.GITHUB, OTHER_CONNECTION_ID);
        clock.advance(Duration.ofSeconds(16)); // past the throttle window so the write isn't swallowed

        recorder.recordEventProcessed(WORKSPACE_ID, IntegrationKind.GITHUB, "push");

        verify(connections, times(2)).findActiveId(WORKSPACE_ID, IntegrationKind.GITHUB);
        ArgumentCaptor<Long> connectionIdCaptor = ArgumentCaptor.forClass(Long.class);
        verify(activityRepository, times(2))
                .upsertActivity(connectionIdCaptor.capture(), eq(WORKSPACE_ID), any(), any());
        assertThat(connectionIdCaptor.getAllValues()).containsExactly(CONNECTION_ID, OTHER_CONNECTION_ID);
    }

    private void stubActiveConnection(long workspaceId, IntegrationKind kind, long connectionId) {
        when(connections.findActiveId(workspaceId, kind)).thenReturn(Optional.of(connectionId));
        when(locks.shareActive(workspaceId, connectionId)).thenReturn(true);
    }

    @Test
    void shouldDiscardTheCachedConnectionWhenItIsNoLongerActive() {
        stubActiveConnection(WORKSPACE_ID, IntegrationKind.GITHUB, CONNECTION_ID);
        when(locks.shareActive(WORKSPACE_ID, CONNECTION_ID)).thenReturn(true, false);
        recorder.recordEventProcessed(WORKSPACE_ID, IntegrationKind.GITHUB, "push");
        clock.advance(Duration.ofSeconds(16));
        recorder.recordEventProcessed(WORKSPACE_ID, IntegrationKind.GITHUB, "push");

        verify(locks, times(2)).shareActive(WORKSPACE_ID, CONNECTION_ID);
        verify(activityRepository).upsertActivity(eq(CONNECTION_ID), eq(WORKSPACE_ID), any(), eq("push"));
        verify(eventPublisher).publishEvent(any(SyncStateChangedEvent.class));
    }

    /** Mutable {@link Clock} test double — advances only when {@link #advance(Duration)} is called. */
    private static final class MutableClock extends Clock {

        private Instant instant;
        private final ZoneId zone;

        MutableClock(Instant instant, ZoneId zone) {
            this.instant = instant;
            this.zone = zone;
        }

        @Override
        public ZoneId getZone() {
            return zone;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return new MutableClock(instant, zone);
        }

        @Override
        public Instant instant() {
            return instant;
        }

        void advance(Duration duration) {
            instant = instant.plus(duration);
        }
    }
}
