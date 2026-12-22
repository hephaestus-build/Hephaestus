package de.tum.cit.aet.hephaestus.connections.api;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.ApiCredentialProvider.BearerToken;
import de.tum.cit.aet.hephaestus.connections.api.InstallationTokenProvider.ScmConnection;
import org.jspecify.annotations.Nullable;

/** The active SCM connection and its personal access token, if any, from the same read. */
@SourceControlContract
public record ActiveScm(
        ConnectionGrant grant,
        ScmConnection connection,
        @Nullable BearerToken bearer) {
    public IntegrationKind kind() {
        return grant.kind();
    }

    public long connectionId() {
        return grant.connectionId();
    }

    public long credentialsGeneration() {
        return grant.credentialGeneration();
    }
}
