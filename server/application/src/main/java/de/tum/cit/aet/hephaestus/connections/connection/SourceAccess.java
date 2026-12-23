package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.connections.provider.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.platform.provider.SourceControlContract;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

/**
 * The active connection of a workspace and its personal access token, from the same read.
 *
 * @param bearer null for a GitHub App, which uses a token of its installation, and when no token is stored
 */
@SourceControlContract
@NamedInterface(name = "connection", propagate = false)
public record SourceAccess(
        SourceConnection source, @Nullable BearerToken bearer) {}
