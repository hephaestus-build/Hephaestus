package de.tum.cit.aet.hephaestus.connections.spi;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.spi.ApiCredentialProvider.BearerToken;
import de.tum.cit.aet.hephaestus.connections.spi.InstallationTokenProvider.ScmConnection;
import org.jspecify.annotations.Nullable;

/** The active SCM connection and its personal access token, if any, from the same read. */
@SourceControlContract
public record ActiveScm(
        long connectionId,
        long credentialsGeneration,
        IntegrationKind kind,
        ScmConnection connection,
        @Nullable BearerToken bearer) {}
