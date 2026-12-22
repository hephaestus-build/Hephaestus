package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.connections.api.AuthMode;
import de.tum.cit.aet.hephaestus.connections.api.SourceControlContract;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

@NamedInterface(name = "api", propagate = false)
@SourceControlContract
public record GitHubSource(
        long connectionId,
        AuthMode authMode,
        @Nullable Long installationId,
        String serverUrl,
        @Nullable String instanceKey) {}
