package de.tum.cit.aet.hephaestus.workspaces.spi;

import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationKind;
import java.time.Instant;
import java.util.Collection;
import java.util.Map;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/**
 * What the workspace pages and lists show about the connections of a workspace. Connections implements it. It returns
 * display data and credential presence, and never reads or decrypts a credential.
 */
public interface WorkspaceConnectionSummaries {
    /** The display data of one workspace's source and Slack connections. */
    Summary of(long workspaceId);

    /** The source kind and the allowed link hosts of each listed workspace, from one read of the connections. */
    Map<Long, Listing> listings(Collection<Long> workspaceIds);

    record Summary(
            @Nullable IntegrationKind kind,
            @Nullable String serverUrl,
            @Nullable Long installationId,
            @Nullable Instant installationLinkedAt,
            boolean hasPersonalAccessToken,
            boolean hasSlackToken,
            @Nullable Long slackConnectionId,
            boolean gitlabWebhookRegistered) {}

    /**
     * @param sourceKind the kind of the workspace's active GitHub or GitLab connection, or null without one
     * @param linkHosts the hosts that a model-written link may point to in the workspace
     */
    record Listing(@Nullable IntegrationKind sourceKind, Set<String> linkHosts) {}
}
