package de.tum.cit.aet.hephaestus.connections.connection;

import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

@NamedInterface(name = "api", propagate = false)
public record OutlineSource(
        long connectionId,
        long workspaceId,
        boolean active,
        @Nullable String serverUrl,
        @Nullable String origin,
        @Nullable String teamId,
        boolean webhookRegistered) {}
