package de.tum.cit.aet.hephaestus.context.sync.inbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionEndedException.WorkspacePaused;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventHandler;
import de.tum.cit.aet.hephaestus.platform.telemetry.logging.LogCapture;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.ProviderEvents;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.net.SocketException;
import java.sql.SQLException;
import java.sql.SQLTransientException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;
import org.assertj.core.api.InstanceOfAssertFactories;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataAccessResourceFailureException;

class ProviderEventConsumerLoggingTest extends BaseUnitTest {

    private static final String CANARY = "private-payload-canary@example.test";

    @ParameterizedTest
    @CsvSource({
        "1,53300,false",
        "2,53300,false",
        "1,private-payload-canary@example.test,false",
        "1,08006,true",
        "2,08001,true"
    })
    void shouldIdentifyAFailedEventAndItsApplicationCallSiteWithoutExposingDriverText(
            int attempt, String sqlState, boolean transportCause) {
        var sql = new SQLTransientException(CANARY, sqlState);
        var frames = new StackTraceElement[42];
        Arrays.fill(frames, new StackTraceElement("org.framework.Proxy", "invoke", "Proxy.java", 1));
        frames[40] =
                new StackTraceElement(ProviderEventStore.class.getName(), "fenceStep", "ProviderEventStore.java", 193);
        frames[41] =
                new StackTraceElement(ProviderEventDispatch.class.getName(), "claim", "ProviderEventDispatch.java", 42);
        sql.setStackTrace(frames);
        if (transportCause) {
            var socket = new SocketException(CANARY);
            socket.setStackTrace(frames);
            sql.initCause(socket);
        }
        var failure = new DataAccessResourceFailureException(CANARY, sql);
        var store = mock(ProviderEventStore.class);
        var failures = mock(ProviderEventErrorHandler.class);
        EventHandler handler = mock();
        when(handler.tool()).thenReturn("github");
        when(handler.eventName()).thenReturn("repository.message");
        when(handler.isEnabled()).thenReturn(true);
        var dispatcher = new ProviderEventHandlerResolver(
                new ProviderEventHandlerRegistry(List.of(handler)), EventTraceContexts.subjects());
        String subject = "github.private.repository.message";
        doThrow(failure).when(handler).handle(any(), any());
        var claimed = new ProviderEventStore.Claimed(
                1234L,
                41L,
                new ProviderEvent(subject, ProviderEvents.details(), new byte[0], Instant.EPOCH),
                attempt,
                0,
                7,
                null);
        var consumer = new ProviderEventConsumer(
                store,
                dispatcher,
                List.of(),
                StoredEventHandling.dispatchFor(store),
                failures,
                EventTraceContexts.none(),
                EventTraceContexts.messageMeters(),
                new ProviderEventNotifications(null),
                ProviderEventConsumerPropertiesFixture.defaults(),
                mock(ApplicationEventPublisher.class),
                Clock.systemUTC());
        Logger logger = (Logger) LoggerFactory.getLogger(ProviderEventConsumer.class);
        var appender = new ListAppender<ILoggingEvent>();
        appender.start();
        logger.addAppender(appender);
        try {
            consumer.handle(claimed);
        } finally {
            consumer.close();
            logger.detachAppender(appender);
            appender.stop();
        }

        assertThat(appender.list).hasSize(1);
        ILoggingEvent record = appender.list.getFirst();
        assertThat(record.getLevel()).isEqualTo(Level.WARN);
        assertThat(record.getFormattedMessage()).isEqualTo("Provider event handler failed");
        assertThat(record.getThrowableProxy()).isNull();
        var fields = record.getKeyValuePairs().stream().collect(Collectors.toMap(pair -> pair.key, pair -> pair.value));
        assertThat(fields)
                .containsEntry("event.name", "integration.event.attempt_failed")
                .containsEntry("integration.operation", "handle")
                .containsEntry("integration.route", "github.message")
                .containsEntry("integration.event.id", claimed.id())
                .containsEntry("workspace.id", claimed.workspaceId());
        assertThat(fields.toString()).doesNotContain(CANARY, subject);
        if (sqlState.matches("[A-Z0-9]{5}")) {
            assertThat(fields).containsEntry("db.response.status_code", sqlState);
        } else {
            assertThat(fields).doesNotContainKey("db.response.status_code");
        }
        if (attempt == 1) {
            assertThat(fields.get("error.stack_trace"))
                    .asInstanceOf(InstanceOfAssertFactories.LIST)
                    .hasSizeLessThanOrEqualTo(32)
                    .contains(frames[0].toString(), frames[40].toString(), frames[41].toString());
        } else {
            assertThat(fields).doesNotContainKey("error.stack_trace");
        }
        verify(failures).handleFailure(claimed, failure);
    }

    private static List<RuntimeException> pauses() {
        return List.of(new ProviderEventPausedException(), new WorkspacePaused(41L));
    }

    @ParameterizedTest
    @MethodSource("pauses")
    void shouldGiveAnEventBackWithoutAFailureWhenItsWorkspaceWasPausedAfterTheClaim(RuntimeException pause) {
        var store = mock(ProviderEventStore.class);
        var failures = mock(ProviderEventErrorHandler.class);
        var dispatcher = mock(ProviderEventHandlerResolver.class);
        EventHandler handler = mock();
        when(handler.tool()).thenReturn("github");
        when(handler.eventName()).thenReturn("message");
        String subject = "github.private.repository.message";
        when(dispatcher.dispatch(subject)).thenReturn(Optional.of(handler));
        doThrow(new IllegalStateException("wrapped", pause)).when(handler).handle(any(), any());
        when(store.release(1234L, 7)).thenReturn(true);
        var claimed = new ProviderEventStore.Claimed(
                1234L,
                41L,
                new ProviderEvent(subject, ProviderEvents.details(), new byte[0], Instant.EPOCH),
                1,
                0,
                7,
                null);
        var consumer = new ProviderEventConsumer(
                store,
                dispatcher,
                List.of(),
                StoredEventHandling.dispatchFor(store),
                failures,
                EventTraceContexts.none(),
                EventTraceContexts.messageMeters(),
                new ProviderEventNotifications(null),
                ProviderEventConsumerPropertiesFixture.defaults(),
                mock(ApplicationEventPublisher.class),
                Clock.systemUTC());
        try (var logs = new LogCapture(ProviderEventConsumer.class)) {
            consumer.handle(claimed);

            assertThat(logs.messagesAtLeast(Level.WARN)).isEmpty();
        } finally {
            consumer.close();
        }
        verify(store).release(1234L, 7);
        verifyNoInteractions(failures);
    }

    @Test
    void shouldIdentifyTheFailedEventAndItsSqlStateWithoutDriverText() {
        var store = mock(ProviderEventStore.class);
        var claimed = new ProviderEventStore.Claimed(
                2345L,
                41L,
                new ProviderEvent(
                        "github.private.repository.message", ProviderEvents.details(), new byte[0], Instant.EPOCH),
                100,
                99,
                7,
                null);
        when(store.dead(claimed.id(), claimed.leaseEpoch(), SQLException.class.getName(), Duration.ZERO))
                .thenReturn(true);
        var registry = new SimpleMeterRegistry();
        try (var logs = new LogCapture(ProviderEventErrorHandler.class)) {
            var handler = new ProviderEventErrorHandler(
                    ProviderEventConsumerPropertiesFixture.defaults(),
                    registry,
                    store,
                    Clock.systemUTC(),
                    EventTraceContexts.subjects());
            handler.handleFailure(claimed, new SQLException(CANARY, "23505"));
            var records = logs.events("integration.event.captured");
            assertThat(records).hasSize(1);
            assertThat(records.getFirst())
                    .containsEntry("integration.event.id", "2345")
                    .containsEntry("integration.operation", "capture-for-replay")
                    .containsEntry("integration.failed_reason", "unknown-budget")
                    .containsEntry("db.response.status_code", "23505");
            assertThat(records.toString())
                    .doesNotContain(CANARY, claimed.event().subject());
        }
    }

    @Test
    void shouldReportOnlyTheEventsThatAnExpiredLeaseEnded() {
        var properties = ProviderEventConsumerPropertiesFixture.defaults();
        var store = mock(ProviderEventStore.class);
        String subject = "github.private.repository.message";
        when(store.reapExpired(properties.retry().maxAttempts()))
                .thenReturn(List.of(
                        new ProviderEventStore.Reaped(1L, 41L, subject, 3, false),
                        new ProviderEventStore.Reaped(2L, 41L, subject, 10, true)));
        var registry = new SimpleMeterRegistry();
        var consumer = new ProviderEventConsumer(
                store,
                mock(ProviderEventHandlerResolver.class),
                List.of(),
                mock(ProviderEventDispatch.class),
                new ProviderEventErrorHandler(
                        properties, registry, store, Clock.systemUTC(), EventTraceContexts.subjects()),
                EventTraceContexts.none(),
                EventTraceContexts.messageMeters(),
                new ProviderEventNotifications(null),
                properties,
                mock(ApplicationEventPublisher.class),
                Clock.systemUTC());
        try (var logs = new LogCapture(ProviderEventErrorHandler.class)) {
            consumer.reap();

            var records = logs.events("integration.event.captured");
            assertThat(records).hasSize(1);
            assertThat(records.getFirst())
                    .containsEntry("integration.event.id", "2")
                    .containsEntry("workspace.id", "41")
                    .containsEntry("integration.route", "github.message")
                    .containsEntry("integration.failed_reason", "lease-expired");
            assertThat(records.toString()).doesNotContain(subject);
        } finally {
            consumer.close();
        }
        assertThat(registry.get(InboxMetricNames.FAILED_EVENTS)
                        .tag("kind", "github")
                        .counter()
                        .count())
                .isEqualTo(1);
    }

    @ParameterizedTest
    @CsvSource({"0,-1", "8,-1", "42,-1", "8,0", "42,2", "42,31", "42,32", "42,40", "80,40"})
    void shouldBoundFramesAndKeepTheFailureOriginAndApplicationCallSite(int size, int application) {
        var frames = new StackTraceElement[size];
        for (int index = 0; index < size; index++) {
            frames[index] = new StackTraceElement("org.framework.Proxy" + index, "invoke", "Proxy.java", index);
        }
        if (application >= 0) {
            frames[application] = new StackTraceElement(
                    ProviderEventStore.class.getName(), "fenceStep", "ProviderEventStore.java", 193);
        }
        var failure = new SQLException(CANARY);
        failure.setStackTrace(frames);
        var trace = ProviderEventErrorHandler.diagnosticFrames(failure);
        assertThat(trace).hasSizeLessThanOrEqualTo(32).noneMatch(frame -> frame.contains(CANARY));
        if (size == 0) {
            assertThat(trace).isEmpty();
            return;
        }
        assertThat(trace.getFirst()).isEqualTo(frames[0].toString());
        if (application >= 0) assertThat(trace).contains(frames[application].toString());
        if (application >= 32) {
            assertThat(trace)
                    .containsSubsequence(
                            frames[14].toString(),
                            "... " + (application - 15) + " framework frames omitted ...",
                            frames[application].toString());
        } else {
            assertThat(trace).noneMatch(frame -> frame.contains("framework frames omitted"));
        }
    }

    @Test
    void shouldUseTheFirstValidSqlStateInTheCauseChain() {
        var driver = new SQLException(CANARY, "08006", new SocketException(CANARY));
        var pool = new SQLException(CANARY, CANARY, driver);
        assertThat(ProviderEventErrorHandler.sqlState(pool)).isEqualTo("08006");
    }
}
