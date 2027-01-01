package de.tum.cit.aet.hephaestus.context.evidence.pin;

import java.util.Optional;
import java.util.Set;
import java.util.UUID;

interface EvidenceObjects extends AutoCloseable {
    int MAX_BYTES = 16 * 1024 * 1024;

    String put(long workspaceId, UUID id, byte[] bytes);

    Optional<String> recover(long workspaceId, UUID id);

    byte[] get(long workspaceId, UUID id, String version, int bytes);

    Set<Long> captureWorkspaces();

    void erase(long workspaceId, UUID id);

    /** Only a store with a connection has something to close. */
    @Override
    default void close() {}
}
