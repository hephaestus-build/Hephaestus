package de.tum.cit.aet.hephaestus.connections.inbox;

import java.time.Duration;

/** Keeps a component added to the record from rippling through every test that builds one. */
final class ProviderEventConsumerPropertiesFixture {

    private ProviderEventConsumerPropertiesFixture() {}

    static final Duration SHIPPED_HANDLER_TIMEOUT = Duration.ofMinutes(30);

    static ProviderEventConsumerProperties defaults() {
        return build(
                SHIPPED_HANDLER_TIMEOUT,
                new ProviderEventConsumerProperties.Poison(
                        10, Duration.ofSeconds(2), Duration.ofMinutes(5), Duration.ofHours(6)));
    }

    /** Poison backoff short enough that a retry finishes inside a test. */
    static ProviderEventConsumerProperties withFastPoisonBackoff() {
        return build(
                SHIPPED_HANDLER_TIMEOUT,
                new ProviderEventConsumerProperties.Poison(
                        10, Duration.ofMillis(1), Duration.ofSeconds(1), Duration.ofHours(6)));
    }

    /** The shipped defaults with a handler timeout that a test can wait out. */
    static ProviderEventConsumerProperties withHandlerTimeout(Duration handlerTimeout) {
        return build(handlerTimeout, defaults().poison());
    }

    /** The shipped defaults of a server that handles {@code claimers} events at once. */
    static ProviderEventConsumerProperties withClaimers(int claimers) {
        return build(SHIPPED_HANDLER_TIMEOUT, claimers, defaults().poison());
    }

    /** The fast backoff with a window for transient failures that a test can outlast. */
    static ProviderEventConsumerProperties withTransientWindow(Duration window) {
        return build(
                SHIPPED_HANDLER_TIMEOUT,
                new ProviderEventConsumerProperties.Poison(10, Duration.ofMillis(1), Duration.ofSeconds(1), window));
    }

    private static ProviderEventConsumerProperties build(
            Duration handlerTimeout, ProviderEventConsumerProperties.Poison poison) {
        return build(handlerTimeout, 2, poison);
    }

    private static ProviderEventConsumerProperties build(
            Duration handlerTimeout, int claimers, ProviderEventConsumerProperties.Poison poison) {
        return new ProviderEventConsumerProperties(
                handlerTimeout, claimers, Duration.ofDays(3), Duration.ofDays(30), poison);
    }
}
