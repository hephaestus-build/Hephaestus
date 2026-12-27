package de.tum.cit.aet.hephaestus.testconfig;

import de.tum.cit.aet.hephaestus.connections.inbox.EventAttempt;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEvent;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventHandler;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import org.springframework.transaction.support.TransactionOperations;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/**
 * The first attempt to handle an event that no inbox stored, so every step runs and none is recorded. A test of a retry
 * dispatches a stored event instead.
 */
public record TestEventAttempt(ProviderEvent stored, TransactionOperations transactions, boolean isTooLateToRespond)
        implements EventAttempt {
    private static final ObjectMapper MAPPER = JsonMapper.builder().build();

    /** Handles {@code payload} without a transaction. */
    public static <T> void handle(ProviderEventHandler<T> handler, T payload) {
        handler.handle(payload, receivedAt(Instant.now()));
    }

    /** Handles {@code payload} as that of an event that waited too long for a review or an answer. */
    public static <T> void handleTooLate(ProviderEventHandler<T> handler, T payload) {
        var attempt = receivedAt(Instant.now());
        handler.handle(payload, new TestEventAttempt(attempt.stored(), attempt.transactions(), true));
    }

    /** Handles {@code event} without a transaction, after it read the payload as the inbox does. */
    public static void handle(ProviderEventHandler<?> handler, ProviderEvent event) {
        handle(handler, event, TransactionOperations.withoutTransaction());
    }

    static <T> void handle(ProviderEventHandler<T> handler, ProviderEvent event, TransactionOperations transactions) {
        handler.handle(read(event, handler.payloadType()), new TestEventAttempt(event, transactions, false));
    }

    public static TestEventAttempt receivedAt(Instant receivedAt) {
        return receivedAt(receivedAt, TransactionOperations.withoutTransaction());
    }

    static TestEventAttempt receivedAt(Instant receivedAt, TransactionOperations transactions) {
        var event = new ProviderEvent(
                "test.event", ProviderEvents.details(), "{}".getBytes(StandardCharsets.UTF_8), receivedAt);
        return new TestEventAttempt(event, transactions, false);
    }

    private static <T> T read(ProviderEvent event, Class<T> type) {
        try {
            return MAPPER.readValue(event.payload(), type);
        } catch (JacksonException failure) {
            throw new IllegalArgumentException("The payload of the test event cannot be read", failure);
        }
    }

    @Override
    public void once(Runnable writes) {
        transactions.executeWithoutResult(status -> writes.run());
    }

    @Override
    public boolean claim(String step) {
        return true;
    }

    @Override
    public boolean completed(String step) {
        return false;
    }

    @Override
    public boolean isEvent() {
        return true;
    }

    @Override
    public Instant receivedAtOr(Instant fallback) {
        return stored.receivedAt();
    }

    @Override
    public boolean isLastCounted() {
        return false;
    }
}
