package de.tum.cit.aet.hephaestus.connections.provider.outline;

import org.jspecify.annotations.Nullable;

public record OutlineSource(
        long connectionId,
        long workspaceId,
        boolean active,
        @Nullable String serverUrl,
        @Nullable String origin,
        @Nullable String teamId) {
    /** The team ID, or an empty text when Outline named none. Stored identities use the same form. */
    public String providerTeamId() {
        return teamId == null ? "" : teamId;
    }
}
