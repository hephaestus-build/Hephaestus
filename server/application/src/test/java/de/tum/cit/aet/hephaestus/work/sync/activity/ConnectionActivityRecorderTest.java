package de.tum.cit.aet.hephaestus.work.sync.activity;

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

import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLocks;
import de.tum.cit.aet.hephaestus.connections.contract.Event;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.function.Consumer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.UnexpectedRollbackException;
import org.springframework.transaction.support.TransactionTemplate;

class ConnectionActivityRecorderTest extends BaseUnitTest {

    private static final long WORKSPACE_ID = 1L;
    private static final long CONNECTION_ID = 10L;
    private static final long OTHER_CONNECTION_ID = 20L;

    @Mock
    private ConnectionLocks locks;

    @Mock
    private ConnectionActivityRepository activityRepository;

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
        recorder = new ConnectionActivityRecorder(locks, activityRepository, clock, transactionTemplate);
    }

    @Test
    void recordEventProcessed_twoCallsWithinThrottleWindow_writesOnce() {
        when(locks.shareActive(WORKSPACE_ID, CONNECTION_ID)).thenReturn(true);

        recorder.recordEventProcessed(new Event.Processed(WORKSPACE_ID, "github", "push", CONNECTION_ID));
        clock.advance(Duration.ofSeconds(5)); // still inside the 15s throttle window
        recorder.recordEventProcessed(new Event.Processed(WORKSPACE_ID, "github", "push", CONNECTION_ID));

        verify(activityRepository, times(1)).upsertActivity(eq(CONNECTION_ID), eq(WORKSPACE_ID), any(), eq("push"));
    }

    @Test
    void recordEventProcessed_secondCallAfterThrottleWindow_writesAgain() {
        when(locks.shareActive(WORKSPACE_ID, CONNECTION_ID)).thenReturn(true);

        recorder.recordEventProcessed(new Event.Processed(WORKSPACE_ID, "github", "push", CONNECTION_ID));
        clock.advance(Duration.ofSeconds(16)); // past the 15s throttle window
        recorder.recordEventProcessed(new Event.Processed(WORKSPACE_ID, "github", "pull_request", CONNECTION_ID));

        verify(activityRepository, times(2)).upsertActivity(eq(CONNECTION_ID), eq(WORKSPACE_ID), any(), any());
    }

    @Test
    void shouldSkipAnEventWithoutProofOfItsConnection() {
        recorder.recordEventProcessed(new Event.Processed(WORKSPACE_ID, "github", "push", null));

        verifyNoInteractions(activityRepository);
    }

    @Test
    void recordEventProcessed_repositoryThrows_neverPropagates() {
        when(locks.shareActive(WORKSPACE_ID, CONNECTION_ID)).thenReturn(true);
        doThrow(new RuntimeException("boom"))
                .when(activityRepository)
                .upsertActivity(anyLong(), anyLong(), any(), any());

        assertThatCode(() -> recorder.recordEventProcessed(
                        new Event.Processed(WORKSPACE_ID, "github", "push", CONNECTION_ID)))
                .doesNotThrowAnyException();
    }

    @Test
    void recordEventProcessed_transactionCommitFails_neverPropagates() {
        doThrow(new UnexpectedRollbackException("commit failed"))
                .when(transactionTemplate)
                .executeWithoutResult(any());

        assertThatCode(() -> recorder.recordEventProcessed(
                        new Event.Processed(WORKSPACE_ID, "github", "push", CONNECTION_ID)))
                .doesNotThrowAnyException();
    }

    @Test
    void shouldThrottleEachConnectionSeparatelyWhenBothUseTheSameTool() {
        when(locks.shareActive(WORKSPACE_ID, CONNECTION_ID)).thenReturn(true);
        when(locks.shareActive(WORKSPACE_ID, OTHER_CONNECTION_ID)).thenReturn(true);

        recorder.recordEventProcessed(new Event.Processed(WORKSPACE_ID, "gitlab", "push", CONNECTION_ID));
        recorder.recordEventProcessed(new Event.Processed(WORKSPACE_ID, "gitlab", "push", OTHER_CONNECTION_ID));

        verify(activityRepository).upsertActivity(eq(CONNECTION_ID), eq(WORKSPACE_ID), any(), eq("push"));
        verify(activityRepository).upsertActivity(eq(OTHER_CONNECTION_ID), eq(WORKSPACE_ID), any(), eq("push"));
    }

    @Test
    void shouldSkipAnEventWhenItsConnectionIsNoLongerActive() {
        when(locks.shareActive(WORKSPACE_ID, CONNECTION_ID)).thenReturn(true, false);
        recorder.recordEventProcessed(new Event.Processed(WORKSPACE_ID, "github", "push", CONNECTION_ID));
        clock.advance(Duration.ofSeconds(16));
        recorder.recordEventProcessed(new Event.Processed(WORKSPACE_ID, "github", "push", CONNECTION_ID));

        verify(locks, times(2)).shareActive(WORKSPACE_ID, CONNECTION_ID);
        verify(activityRepository).upsertActivity(eq(CONNECTION_ID), eq(WORKSPACE_ID), any(), eq("push"));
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
