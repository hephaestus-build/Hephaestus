package de.tum.cit.aet.hephaestus.testconfig;

import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEvent;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;

/** Stored provider deliveries for handler tests. */
public final class ProviderEvents {
    private ProviderEvents() {}

    public static ProviderEvent event(String subject, byte[] payload) {
        return event(subject, payload, details());
    }

    public static ProviderEvent event(String subject, String payload) {
        return event(subject, payload.getBytes(StandardCharsets.UTF_8), details());
    }

    public static ProviderEvent event(String subject, byte[] payload, ProviderEvent.Details details) {
        return new ProviderEvent(subject, details, payload, Instant.now());
    }

    public static ProviderEvent.Details details(String... resources) {
        return new ProviderEvent.Details(null, null, List.of(resources), null, null, Map.of());
    }

    public static ProviderEvent.Details from(String server) {
        return new ProviderEvent.Details(server, null, List.of(), null, null, Map.of());
    }
}
