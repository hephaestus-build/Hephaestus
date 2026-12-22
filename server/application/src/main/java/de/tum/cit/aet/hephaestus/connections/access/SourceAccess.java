package de.tum.cit.aet.hephaestus.connections.access;

import de.tum.cit.aet.hephaestus.connections.SourceConnection;
import de.tum.cit.aet.hephaestus.connections.access.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.platform.provider.SourceControlContract;
import org.jspecify.annotations.Nullable;

/**
 * The active connection of a workspace and its personal access token, from the same read.
 *
 * @param bearer null for a GitHub App, which uses a token of its installation, and when no token is stored
 */
@SourceControlContract
public record SourceAccess(
        SourceConnection source, @Nullable BearerToken bearer) {}
