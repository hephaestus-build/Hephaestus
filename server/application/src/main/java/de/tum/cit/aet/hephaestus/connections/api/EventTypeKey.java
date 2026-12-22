package de.tum.cit.aet.hephaestus.connections.api;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import org.jspecify.annotations.NonNull;

/**
 * Two-axis key for the unified {@code IntegrationMessageHandlerRegistry}.
 *
 * <p>The {@code eventType} string may carry domain prefixes for kinds that need them
 * (e.g., {@code "repository.issues"}, {@code "organization.repositories"},
 * {@code "installation.created"} for GitHub). One key → at most one handler.
 */
public record EventTypeKey(
        @NonNull IntegrationKind kind, @NonNull String eventType) {
    /** Stable inbox key. Two providers can both handle the same event name. */
    public String handlerKey() {
        return kind.name() + "/" + eventType;
    }

    public EventTypeKey {
        if (kind == null) throw new IllegalArgumentException("kind must not be null");
        if (eventType == null || eventType.isBlank()) {
            throw new IllegalArgumentException("eventType must not be blank");
        }
    }
}
