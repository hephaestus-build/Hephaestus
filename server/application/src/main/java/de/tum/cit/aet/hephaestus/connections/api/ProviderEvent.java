package de.tum.cit.aet.hephaestus.connections.api;

import java.time.Instant;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * One provider delivery as the receiver verified and stored it: the subject it routes on, the headers the receiver
 * wrote, the payload bytes the provider signed, and when Hephaestus received it.
 */
@SuppressWarnings(
        "ArrayRecordComponent") // The payload is read once, by the handler that parses it; no caller compares events.
public record ProviderEvent(String subject, Map<String, String> headers, byte[] payload, Instant receivedAt) {

    /** Exact source namespace from the verified connection, retained after that connection is removed. */
    public static final String SOURCE_SERVER_URL = "Hephaestus-Source-Server-Url";

    /** Claims of the verified route of one connection. Only connection-scoped subjects carry these headers. */
    public static final String ROUTE_WORKSPACE = "Hephaestus-Route-Workspace";

    public static final String ROUTE_ORIGIN = "Hephaestus-Route-Origin";
    public static final String ROUTE_GROUP_ID = "Hephaestus-Route-Group-Id";
    public static final String ROUTE_GROUP_PATH = "Hephaestus-Route-Group-Path";

    /** The producer recorded by the receiver. Existing queued rows are legacy. */
    public static final String PRODUCER = "Hephaestus-Producer";

    public ProviderEvent {
        headers = Map.copyOf(headers);
    }

    /** A header the receiver wrote, or {@code null}. */
    public @Nullable String header(String name) {
        return headers.get(name);
    }
}
