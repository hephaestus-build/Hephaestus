package de.tum.cit.aet.hephaestus.connections.inbox;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderReply;
import de.tum.cit.aet.hephaestus.platform.errors.TransientFailures;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.time.ControlledClock;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.spi.LoggingEventBuilder;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.stereotype.Component;

/**
 * Decides what happens to an event after a failed attempt. A proven operational failure retries with backoff within a
 * time limit; a payload that does not parse, a delivery without a proof of its registration, or an unknown failure that
 * used its attempts, becomes a failed event that keeps its payload for a replay. An unknown failure under a refused
 * credential waits for a working one. Every other event that is retried stays at the head of its scope while it waits,
 * so its scope keeps its order.
 */
@Component
@ConditionalOnServerRole
public class ProviderEventErrorHandler {

    private static final Logger log = LoggerFactory.getLogger(ProviderEventErrorHandler.class);
    private static final String UNKNOWN_KIND_TAG = "unknown";

    /** Prevent shift and multiplication overflow during a long outage. */
    private static final int MAX_EXPONENT = 30;

    /** A replayed event holds its scope while it waits, so a wrong header must not hold it for longer. */
    private static final Duration LONGEST_PROVIDER_WAIT = Duration.ofDays(1);

    private static final int MAX_DIAGNOSTIC_FRAMES = 32;
    private static final int ORIGIN_FRAMES = 15;
    private static final int APPLICATION_FRAMES = MAX_DIAGNOSTIC_FRAMES - ORIGIN_FRAMES - 1;

    private final ProviderEventConsumerProperties properties;
    private final MeterRegistry meterRegistry;
    private final ProviderEventStore store;
    private final Clock clock;
    private final Map<String, Counter> retryCounters = new ConcurrentHashMap<>();
    private final Map<String, Counter> failedEventCounters = new ConcurrentHashMap<>();

    public ProviderEventErrorHandler(
            ProviderEventConsumerProperties properties,
            MeterRegistry meterRegistry,
            ProviderEventStore store,
            Clock clock) {
        this.properties = properties;
        this.meterRegistry = meterRegistry;
        this.store = store;
        // The window starts at a database timestamp, so an evaluation's scenario time must not end it.
        this.clock = ControlledClock.operationalClock(clock);
    }

    /** True when a failed attempt scheduled a retry. A lost lease records nothing. */
    public boolean handleFailure(ProviderEventStore.Claimed claimed, Throwable failure) {
        String subject = claimed.event().subject();
        FailureKind kind = classify(failure);
        // Only a new credential or the end of the suspension helps, so no further attempt is made and none is counted.
        if (kind == FailureKind.UNKNOWN && store.waitForCredential(claimed.id(), claimed.leaseEpoch())) {
            log.atInfo()
                    .addKeyValue("event.name", "integration.event.credential_wait")
                    .addKeyValue("integration.event.id", claimed.id())
                    .addKeyValue("integration.route", ProviderEvent.routeLabel(subject))
                    .addKeyValue("workspace.id", claimed.workspaceId())
                    .log("Provider event waits until the provider accepts requests of its connection");
            return false;
        }
        var budget = properties.retry();
        Instant now = clock.instant();
        Instant windowEnd =
                Objects.requireNonNullElse(claimed.transientSince(), now).plus(budget.transientWindow());
        Duration providerWait = kind == FailureKind.TRANSIENT ? providerWait(failure, now) : Duration.ZERO;
        String reason = switch (kind) {
            case PERMANENT -> "parse";
            case UNPROVEN -> "registration-unproven";
            case UNKNOWN -> budget.isLastCountedAttempt(claimed.failures()) ? "unknown-budget" : null;
            case BUSY, TRANSIENT -> {
                if (!now.isBefore(windowEnd)) yield "transient-window";
                // No attempt can succeed inside the window, so none is made.
                yield now.plus(providerWait).isBefore(windowEnd) ? null : "provider-limit";
            }
        };
        if (reason != null) {
            Throwable diagnostic = diagnosticCause(failure);
            String errorClass =
                    diagnostic instanceof PayloadParsingException unreadable && unreadable.reportedClass() != null
                            ? Objects.requireNonNull(unreadable.reportedClass())
                            : diagnostic.getClass().getName();
            if (store.dead(claimed.id(), claimed.leaseEpoch(), errorClass, providerWait)) {
                var captured = captured(reason, claimed.id(), claimed.workspaceId(), subject, claimed.attempt())
                        .addKeyValue("error.type", failure.getClass().getName())
                        .addKeyValue("error.root_type", errorClass)
                        .addKeyValue("error.stack_trace", diagnosticFrames(diagnostic));
                String state = sqlState(failure);
                if (state != null) captured = captured.addKeyValue("db.response.status_code", state);
                captured.log("Failed event stored for replay");
                failedEventCounter(subject).increment();
            }
            return false;
        }
        var retry = switch (kind) {
            case UNKNOWN -> ProviderEventStore.RetryKind.UNKNOWN;
            case BUSY -> ProviderEventStore.RetryKind.BUSY;
            case TRANSIENT -> ProviderEventStore.RetryKind.TRANSIENT;
            case PERMANENT, UNPROVEN -> throw new IllegalStateException("Cannot retry a permanent failure");
        };
        if (!store.retry(claimed.id(), claimed.leaseEpoch(), providerWait.plus(backoff(claimed)), retry)) return false;
        retryCounter(subject).increment();
        return true;
    }

    /** How long the provider still refuses this credential; zero when the failure is not a rate limit. */
    private static Duration providerWait(Throwable failure, Instant now) {
        Instant until = null;
        var throttle = ProviderReply.causeOf(failure, ProviderReply.ThrottleException.class);
        var refusal = ProviderReply.refusalOf(failure);
        if (throttle != null) {
            until = throttle.until();
        } else if (refusal != null
                && ProviderReply.classify(ProviderReply.signalOf(refusal), now)
                        instanceof ProviderReply.Throttled throttled) {
            until = throttled.until();
        }
        if (until == null || !until.isAfter(now)) return Duration.ZERO;
        Duration wait = Duration.between(now, until);
        return wait.compareTo(LONGEST_PROVIDER_WAIT) < 0 ? wait : LONGEST_PROVIDER_WAIT;
    }

    /** Reports an event that the reaper ended: its lease expired, so no handler outcome reports it. */
    void leaseExpired(ProviderEventStore.Reaped event) {
        captured("lease-expired", event.id(), event.workspaceId(), event.subject(), event.attempt())
                .log("Event with an expired lease stored for replay");
        failedEventCounter(event.subject()).increment();
    }

    private static LoggingEventBuilder captured(
            String reason, long eventId, @Nullable Long workspaceId, String subject, int attempt) {
        return log.atError()
                .addKeyValue("event.name", "integration.event.captured")
                .addKeyValue("integration.failed_reason", reason)
                .addKeyValue("integration.operation", "capture-for-replay")
                .addKeyValue("integration.event.id", eventId)
                .addKeyValue("integration.route", ProviderEvent.routeLabel(subject))
                .addKeyValue("workspace.id", workspaceId)
                .addKeyValue("integration.delivery", attempt);
    }

    private Duration backoff(ProviderEventStore.Claimed claimed) {
        // The attempt is 1-based, so the first retry waits the base delay.
        return Duration.ofMillis(exponentialBackoffMillis(
                claimed.attempt() - 1,
                properties.retry().baseDelay().toMillis(),
                properties.retry().maxDelay().toMillis()));
    }

    /**
     * Whether the handler lost a lock to another write: it waited past the session's {@code lock_timeout}, lost a
     * deadlock, or found a {@code NOWAIT} row taken.
     */
    static boolean isLockContention(Throwable failure) {
        Throwable cause = failure;
        for (int depth = 0; depth < 16 && cause != null; depth++) {
            if (cause instanceof PessimisticLockingFailureException) return true;
            if (cause instanceof SQLException sql
                    && ("55P03".equals(sql.getSQLState()) || "40P01".equals(sql.getSQLState()))) return true;
            cause = cause.getCause();
        }
        return false;
    }

    static Throwable diagnosticCause(Throwable failure) {
        Throwable diagnostic = failure;
        // Bound traversal even when a failure has a cyclic or unusually deep cause chain.
        for (int depth = 0; depth < 16 && diagnostic.getCause() != null; depth++) {
            diagnostic = Objects.requireNonNull(diagnostic.getCause());
        }
        return diagnostic;
    }

    /** Keep the failure origin and the application call site when framework proxies fill the frame budget. */
    static List<String> diagnosticFrames(Throwable diagnostic) {
        StackTraceElement[] frames = diagnostic.getStackTrace();
        int application = IntStream.range(0, frames.length)
                .filter(index -> frames[index].getClassName().startsWith("de.tum.cit.aet.hephaestus."))
                .findFirst()
                .orElse(frames.length);
        if (application >= MAX_DIAGNOSTIC_FRAMES && application < frames.length) {
            return Stream.concat(
                            Stream.concat(
                                    Arrays.stream(frames, 0, ORIGIN_FRAMES).map(StackTraceElement::toString),
                                    Stream.of(
                                            "... " + (application - ORIGIN_FRAMES) + " framework frames omitted ...")),
                            Arrays.stream(frames, application, frames.length)
                                    .limit(APPLICATION_FRAMES)
                                    .map(StackTraceElement::toString))
                    .toList();
        }
        return Arrays.stream(frames)
                .limit(MAX_DIAGNOSTIC_FRAMES)
                .map(StackTraceElement::toString)
                .toList();
    }

    /** A transport cause can sit below the JDBC exception that supplies the SQLSTATE. */
    static @Nullable String sqlState(Throwable failure) {
        Throwable cause = failure;
        for (int depth = 0; depth < 16; depth++) {
            if (cause instanceof SQLException sql) {
                String state = sql.getSQLState();
                if (state != null && state.matches("[A-Z0-9]{5}")) return state;
            }
            Throwable nested = cause.getCause();
            if (nested == null) break;
            cause = nested;
        }
        return null;
    }

    private enum FailureKind {
        PERMANENT,
        BUSY,
        UNPROVEN,
        TRANSIENT,
        UNKNOWN
    }

    private static FailureKind classify(Throwable failure) {
        if (diagnosticCause(failure) instanceof ProviderEventBusyException || isLockContention(failure))
            return FailureKind.BUSY;
        Set<Throwable> seen = new HashSet<>();
        for (Throwable cause = failure; cause != null && seen.add(cause); cause = cause.getCause()) {
            if (cause instanceof PayloadParsingException) return FailureKind.PERMANENT;
            if (cause instanceof UnprovenDeliveryException) return FailureKind.UNPROVEN;
            // The connection changed under the handler, or its workspace is suspended. The next attempt starts with the
            // connection of then. Nothing holds a lock, so this is not a lock wait.
            if (cause instanceof ConnectionEndedException) return FailureKind.TRANSIENT;
        }
        return TransientFailures.isTransient(failure) ? FailureKind.TRANSIENT : FailureKind.UNKNOWN;
    }

    private Counter retryCounter(String subject) {
        String kindTag = kindTag(subject);
        return retryCounters.computeIfAbsent(
                kindTag,
                k -> Counter.builder(InboxMetricNames.RETRY).tag("kind", k).register(meterRegistry));
    }

    private Counter failedEventCounter(String subject) {
        String kindTag = kindTag(subject);
        return failedEventCounters.computeIfAbsent(
                kindTag,
                k -> Counter.builder(InboxMetricNames.FAILED_EVENTS)
                        .tag("kind", k)
                        .register(meterRegistry));
    }

    /** Equal jitter keeps retries dispersed and bounds the minimum delay during a storm. */
    static long exponentialBackoffMillis(int attempt, long baseMs, long maxMs) {
        int clampedExponent = Math.max(0, Math.min(attempt, MAX_EXPONENT));
        long cap = baseMs > (maxMs >> clampedExponent) ? maxMs : baseMs * (1L << clampedExponent);
        return ThreadLocalRandom.current().nextLong(Math.max(1, cap / 2), Math.max(2, cap + 1));
    }

    static String kindTag(@Nullable String subject) {
        return ProviderEvent.toolOf(subject).map(IntegrationKind::path).orElse(UNKNOWN_KIND_TAG);
    }
}
