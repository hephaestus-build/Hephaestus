package de.tum.cit.aet.hephaestus.workspaces.spi;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * The Slack and Outline connections of a workspace that a member links an account to during onboarding. Connections
 * implements it. It returns projections and never a credential.
 */
public interface WorkspaceLinkableConnections {
    /** The workspace's Slack and Outline connections, in every state. */
    List<LinkableConnection> of(long workspaceId);

    /**
     * @param active whether the connection is active now
     * @param serverUrl the instance whose origin a login provider and an account link must match
     * @param teamId the team or instance key that an account link must name
     * @param teamName the Slack team name, null for Outline
     */
    record LinkableConnection(
            long id,
            IntegrationKind kind,
            boolean active,
            @Nullable String serverUrl,
            @Nullable String teamId,
            @Nullable String teamName,
            @Nullable String displayName) {}
}
