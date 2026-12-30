package de.tum.cit.aet.hephaestus.work.evidence.pin;

import java.util.UUID;

interface EvidenceObjects {
    int MAX_BYTES = 16 * 1024 * 1024;

    String put(long workspaceId, UUID id, byte[] bytes);

    byte[] get(long workspaceId, UUID id, String version, int bytes);

    void erase(long workspaceId, UUID id);
}
