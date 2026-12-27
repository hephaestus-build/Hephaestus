package de.tum.cit.aet.hephaestus.connections.connection;

import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

/** Where a document came from. This value gives no permission to call the server. */
@NamedInterface(name = "connection", propagate = false)
public record DocumentServer(
        long connectionId,
        long workspaceId,
        boolean active,
        @Nullable String serverUrl,
        @Nullable String origin,
        @Nullable String teamId) {
    /** The team ID, or an empty text when the server named none. Stored identities use the same form. */
    public String providerTeamId() {
        return teamId == null ? "" : teamId;
    }
}
