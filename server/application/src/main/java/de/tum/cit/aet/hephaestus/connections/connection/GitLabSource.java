package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.connections.api.SourceControlContract;
import org.springframework.modulith.NamedInterface;

@NamedInterface(name = "api", propagate = false)
@SourceControlContract
public record GitLabSource(
        long connectionId,
        long groupId,
        String serverUrl,
        boolean webhookRegistered,
        boolean webhookFailed,
        boolean credentialRevoked) {}
