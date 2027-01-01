package de.tum.cit.aet.hephaestus.context.sync.inbox;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import java.time.Duration;
import java.time.temporal.ChronoUnit;
import org.hibernate.validator.constraints.time.DurationMin;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.boot.convert.DurationUnit;
import org.springframework.validation.annotation.Validated;

/**
 * How the server handles the provider events in its inbox, bound to {@code hephaestus.connections.inbox}.
 *
 * @param handlerTimeout Longest time that one provider event may take to handle. A handler that takes longer gives its
 *     event back, as a failed attempt that is retried and, after its attempts, kept as a failed event. The default leaves
 *     room for the first fetch of a large repository (estimated).
 * @param concurrency How many events one server handles at once, each of another scope. 0 claims none.
 * @param handledRetention How long a handled event stays, so a provider that sends it again finds it and it is not handled
 *     twice.
 * @param failedEventRetention How long a failed event stays for a replay, and how long an event waits for a new
 *     credential or for the resume of its workspace.
 * @param retry The limits for the retries of an event.
 */
@Validated
@ConfigurationProperties(prefix = "hephaestus.connections.inbox")
public record ProviderEventConsumerProperties(
        @DurationUnit(ChronoUnit.MINUTES) @DefaultValue("30m") @DurationMin(minutes = 1)
        Duration handlerTimeout,

        @DefaultValue("8") @PositiveOrZero int concurrency,

        @DurationUnit(ChronoUnit.DAYS) @DefaultValue("3d") @DurationMin(hours = 1)
        Duration handledRetention,

        @DurationUnit(ChronoUnit.DAYS) @DefaultValue("30d") @DurationMin(days = 1)
        Duration failedEventRetention,

        @DefaultValue @Valid Retry retry) {

    /**
     * @param maxAttempts Attempts of an event whose failure is not known to be operational, before it becomes a failed
     *     event.
     * @param baseDelay First wait after a failed attempt; it doubles with each attempt.
     * @param maxDelay Longest wait between two attempts.
     * @param transientWindow Time from the first transient failure until the next such failure ends the event as a failed event.
     *     An event that is handled later than this after it arrived starts no review and no answer. Work that a sync finds,
     *     and that the provider dates longer ago than this, starts no review.
     */
    public record Retry(
            @DefaultValue("10") @Positive int maxAttempts,

            @DurationUnit(ChronoUnit.SECONDS) @DefaultValue("2s") @DurationMin(seconds = 1)
            Duration baseDelay,

            @DurationUnit(ChronoUnit.MINUTES) @DefaultValue("5m") @DurationMin(seconds = 1)
            Duration maxDelay,

            @DurationUnit(ChronoUnit.HOURS) @DefaultValue("6h") @DurationMin(seconds = 1)
            Duration transientWindow) {
        public boolean isLastCountedAttempt(int failures) {
            return failures >= maxAttempts - 1;
        }
    }
}
