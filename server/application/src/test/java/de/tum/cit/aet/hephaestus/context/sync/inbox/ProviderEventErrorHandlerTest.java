package de.tum.cit.aet.hephaestus.context.sync.inbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderReply;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.ProviderEvents;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.net.ConnectException;
import java.net.MalformedURLException;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.sql.SQLRecoverableException;
import java.sql.SQLTransientConnectionException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.HttpHeaders;
import org.springframework.web.reactive.function.client.WebClientResponseException;

class ProviderEventErrorHandlerTest extends BaseUnitTest {
    private final ProviderEventStore store = mock(ProviderEventStore.class);
    private final ProviderEventErrorHandler handler = new ProviderEventErrorHandler(
            ProviderEventConsumerPropertiesFixture.defaults(),
            new SimpleMeterRegistry(),
            store,
            Clock.systemUTC(),
            EventTraceContexts.subjects());

    @ParameterizedTest
    @ValueSource(longs = {1, 10, 100, 10000, Long.MAX_VALUE})
    void shouldNeverDropTransientFailuresWhenDeliveryCountGrows(long deliveries) {
        ProviderEventStore.Claimed message = claimed(deliveries);
        handler.handleFailure(message, new DataAccessResourceFailureException("database unavailable"));
        verify(store).retry(eq(1L), eq(1), any(Duration.class), eq(ProviderEventStore.RetryKind.TRANSIENT));
        verify(store, never()).dead(anyLong(), anyInt(), anyString(), any(Duration.class));
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 15, 60})
    void shouldKeepRetryingWhenDatabaseOutageLastsMinutes(int minutes) {
        long elapsed = 0;
        long deliveries = 1;
        while (elapsed < Duration.ofMinutes(minutes).toMillis()) {
            ProviderEventStore.Claimed message = claimed(deliveries);
            handler.handleFailure(message, new DataAccessResourceFailureException("offline"));
            var delay = ArgumentCaptor.forClass(Duration.class);
            verify(store).retry(eq(1L), eq(1), delay.capture(), eq(ProviderEventStore.RetryKind.TRANSIENT));
            clearInvocations(store);
            elapsed += delay.getValue().toMillis();
            deliveries++;
        }
        verify(store, never()).dead(anyLong(), anyInt(), anyString(), any(Duration.class));
    }

    @Test
    void shouldRetryProviderOutage() {
        ProviderEventStore.Claimed message = claimed(100);
        handler.handleFailure(message, new ConnectException("provider unavailable"));
        verify(store).retry(eq(1L), eq(1), any(Duration.class), eq(ProviderEventStore.RetryKind.TRANSIENT));
        verify(store, never()).dead(anyLong(), anyInt(), anyString(), any(Duration.class));
    }

    @Test
    void shouldNotCountAChangedConnectionOrASuspendedWorkspaceAsALockWait() {
        handler.handleFailure(claimed(100), new IllegalStateException("handler", new ConnectionEndedException(42L)));
        verify(store).retry(eq(1L), eq(1), any(Duration.class), eq(ProviderEventStore.RetryKind.TRANSIENT));
        verify(store, never()).dead(anyLong(), anyInt(), anyString(), any(Duration.class));
    }

    @ParameterizedTest
    @MethodSource("connectionPoolFailures")
    void shouldRetryJdbcConnectionFailuresWithoutSqlState(SQLException failure) {
        ProviderEventStore.Claimed message = claimed(100);
        handler.handleFailure(message, failure);
        verify(store).retry(eq(1L), eq(1), any(Duration.class), eq(ProviderEventStore.RetryKind.TRANSIENT));
        verify(store, never()).dead(anyLong(), anyInt(), anyString(), any(Duration.class));
    }

    private static Stream<SQLException> connectionPoolFailures() {
        return Stream.of(
                new SQLTransientConnectionException("pool unavailable"),
                new SQLRecoverableException("connection unavailable"));
    }

    @ParameterizedTest
    @MethodSource("unclassifiedIoFailures")
    void shouldCaptureUnclassifiedIoFailuresWhenBudgetIsExhausted(IOException failure) {
        ProviderEventStore.Claimed message = claimed(100);
        handler.handleFailure(message, failure);
        verify(store).dead(eq(1L), eq(1), anyString(), any(Duration.class));
        verify(store, never()).retry(anyLong(), anyInt(), any(Duration.class), any(ProviderEventStore.RetryKind.class));
    }

    private static Stream<IOException> unclassifiedIoFailures() {
        return Stream.of(
                new IOException("unknown I/O failure"),
                new FileNotFoundException(),
                new MalformedURLException(),
                new CharacterCodingException());
    }

    @ParameterizedTest
    @ValueSource(longs = {1, 9})
    void shouldRetryUnknownFailureBeforeItsBudgetIsExhausted(long deliveries) {
        ProviderEventStore.Claimed message = claimed(deliveries);
        handler.handleFailure(message, new IllegalStateException("unknown"));
        verify(store).retry(eq(1L), eq(1), any(Duration.class), eq(ProviderEventStore.RetryKind.UNKNOWN));
        verify(store, never()).dead(anyLong(), anyInt(), anyString(), any(Duration.class));
    }

    @Test
    void shouldNotSpendTheBudgetOnOperationalRetriesWhenAnUnknownFailureFollows() {
        ProviderEventStore.Claimed message = new ProviderEventStore.Claimed(
                1L, 42L, ProviderEvents.event("github.acme.repo.issues", "{}"), 50, 0, 1, null);
        handler.handleFailure(message, new IllegalStateException("unknown"));
        verify(store).retry(eq(1L), eq(1), any(Duration.class), eq(ProviderEventStore.RetryKind.UNKNOWN));
        verify(store, never()).dead(anyLong(), anyInt(), anyString(), any(Duration.class));
    }

    @Test
    void shouldCaptureUnknownFailureAtTheBudgetBeforeTermination() {
        ProviderEventStore.Claimed message = claimed(10);
        var failure = new IllegalStateException("unknown");
        handler.handleFailure(message, failure);
        verify(store).dead(1L, 1, IllegalStateException.class.getName(), Duration.ZERO);
    }

    @Test
    void shouldFindParsingFailureInTheCauseChain() {
        ProviderEventStore.Claimed message = claimed(1);
        var failure = new IllegalStateException("wrapper", new PayloadParsingException("invalid JSON"));
        handler.handleFailure(message, failure);
        verify(store).dead(eq(1L), eq(1), anyString(), any(Duration.class));
    }

    @Test
    void shouldHoldADeliveryWithoutAProofOfItsRegistrationAtItsFirstAttempt() {
        handler.handleFailure(claimed(1), new UnprovenDeliveryException());

        verify(store).dead(1L, 1, UnprovenDeliveryException.class.getName(), Duration.ZERO);
        verify(store, never()).retry(anyLong(), anyInt(), any(Duration.class), any(ProviderEventStore.RetryKind.class));
    }

    @ParameterizedTest
    @ValueSource(ints = {403, 408, 429, 503})
    void shouldRetryWrappedProviderOutagesAndConfirmedRateLimits(int status) {
        var headers = new HttpHeaders();
        headers.set("X-RateLimit-Remaining", "0");
        var response =
                WebClientResponseException.create(status, "provider", headers, new byte[0], StandardCharsets.UTF_8);
        ProviderEventStore.Claimed message = claimed(100);
        handler.handleFailure(message, new IllegalStateException("wrapper", response));
        verify(store).retry(eq(1L), eq(1), any(Duration.class), eq(ProviderEventStore.RetryKind.TRANSIENT));
        verify(store, never()).dead(anyLong(), anyInt(), anyString(), any(Duration.class));
    }

    @Test
    void shouldEndAProviderFailureThatOutlastsItsWindow() {
        var registry = new SimpleMeterRegistry();
        var atNoon = new ProviderEventErrorHandler(
                ProviderEventConsumerPropertiesFixture.defaults(),
                registry,
                store,
                Clock.fixed(NOON, ZoneOffset.UTC),
                EventTraceContexts.subjects());
        when(store.dead(anyLong(), anyInt(), anyString(), any(Duration.class))).thenReturn(true);
        var badGateway = badGateway();

        atNoon.handleFailure(failingSince(NOON.minus(Duration.ofHours(6))), badGateway);

        verify(store).dead(1L, 1, badGateway.getClass().getName(), Duration.ZERO);
        verify(store, never()).retry(anyLong(), anyInt(), any(Duration.class), any(ProviderEventStore.RetryKind.class));
        assertThat(registry.get(InboxMetricNames.FAILED_EVENTS).counter().count())
                .isEqualTo(1);
    }

    @Test
    void shouldRetryAProviderFailureInsideItsWindow() {
        var atNoon = new ProviderEventErrorHandler(
                ProviderEventConsumerPropertiesFixture.defaults(),
                new SimpleMeterRegistry(),
                store,
                Clock.fixed(NOON, ZoneOffset.UTC),
                EventTraceContexts.subjects());

        atNoon.handleFailure(failingSince(NOON.minus(Duration.ofHours(6)).plusSeconds(1)), badGateway());

        verify(store).retry(eq(1L), eq(1), any(Duration.class), eq(ProviderEventStore.RetryKind.TRANSIENT));
        verify(store, never()).dead(anyLong(), anyInt(), anyString(), any(Duration.class));
    }

    /** No attempt could succeed inside the window, so the event ends without one and keeps the time for a replay. */
    @ParameterizedTest
    @MethodSource("limitsPastTheWindow")
    void shouldEndAnEventWhoseProviderLimitOutlastsItsWindow(Duration failingFor, Instant until, Duration wait) {
        atNoon().handleFailure(failingSince(NOON.minus(failingFor)), new ProviderReply.ThrottleException(until));

        verify(store).dead(1L, 1, ProviderReply.ThrottleException.class.getName(), wait);
        verify(store, never()).retry(anyLong(), anyInt(), any(Duration.class), any(ProviderEventStore.RetryKind.class));
    }

    private static Stream<Arguments> limitsPastTheWindow() {
        return Stream.of(
                Arguments.of(Duration.ZERO, NOON.plus(Duration.ofHours(7)), Duration.ofHours(7)),
                Arguments.of(Duration.ofHours(5), NOON.plus(Duration.ofHours(2)), Duration.ofHours(2)),
                Arguments.of(Duration.ofHours(6), NOON.plus(Duration.ofHours(1)), Duration.ofHours(1)),
                // At the end of the window, not after it.
                Arguments.of(Duration.ofHours(5), NOON.plus(Duration.ofHours(1)), Duration.ofHours(1)),
                // A time that no provider means.
                Arguments.of(Duration.ZERO, Instant.MAX, Duration.ofDays(1)));
    }

    @Test
    void shouldRetryAnEventWhoseProviderLimitEndsJustInsideItsWindow() {
        var until = NOON.plus(Duration.ofHours(1)).minusSeconds(1);

        atNoon().handleFailure(
                        failingSince(NOON.minus(Duration.ofHours(5))), new ProviderReply.ThrottleException(until));

        var delay = ArgumentCaptor.forClass(Duration.class);
        verify(store).retry(eq(1L), eq(1), delay.capture(), eq(ProviderEventStore.RetryKind.TRANSIENT));
        assertThat(delay.getValue()).isGreaterThanOrEqualTo(Duration.between(NOON, until));
        verify(store, never()).dead(anyLong(), anyInt(), anyString(), any(Duration.class));
    }

    private ProviderEventErrorHandler atNoon() {
        return new ProviderEventErrorHandler(
                ProviderEventConsumerPropertiesFixture.defaults(),
                new SimpleMeterRegistry(),
                store,
                Clock.fixed(NOON, ZoneOffset.UTC),
                EventTraceContexts.subjects());
    }

    private static final Instant NOON = Instant.parse("2026-12-20T12:00:00Z");

    private static WebClientResponseException badGateway() {
        return WebClientResponseException.create(
                502, "provider", new HttpHeaders(), new byte[0], StandardCharsets.UTF_8);
    }

    private static ProviderEventStore.Claimed failingSince(Instant since) {
        return new ProviderEventStore.Claimed(
                1L, 42L, ProviderEvents.event("github.acme.repo.issues", "{}"), 80, 0, 1, since);
    }

    @Test
    void shouldBoundRetryDelayDuringStorm() {
        for (int attempt : new int[] {0, 1, 9, 100, Integer.MAX_VALUE}) {
            long upper = Math.min(300000L, 2000L << Math.min(30, attempt));
            assertThat(ProviderEventErrorHandler.exponentialBackoffMillis(attempt, 2000, 300000))
                    .isBetween(upper / 2, upper);
        }
    }

    private static ProviderEventStore.Claimed claimed(long attempt) {
        return new ProviderEventStore.Claimed(
                1L,
                42L,
                ProviderEvents.event("github.acme.repo.issues", "{}"),
                (int) Math.min(attempt, Integer.MAX_VALUE),
                // Every earlier attempt failed for an unknown reason.
                (int) Math.min(attempt - 1, Integer.MAX_VALUE),
                1,
                null);
    }
}
