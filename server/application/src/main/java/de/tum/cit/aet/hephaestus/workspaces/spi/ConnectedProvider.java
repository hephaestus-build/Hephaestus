package de.tum.cit.aet.hephaestus.workspaces.spi;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/** Connection metadata for Workspaces. No answer reads a credential. */
public interface ConnectedProvider {
    /** All active repository sources with matching settings. */
    List<Provider> activeSources(long workspaceId);

    /**
     * What a list shows of each of these workspaces, by workspace ID, from one read of the connections. Each workspace
     * has an entry, also without a connection.
     *
     */
    Map<Long, Listing> findAll(Collection<Long> workspaceIds);

    /** The identity provider of the sole active repository source, once anything from that server was recorded. */
    Optional<Long> findIdentityProviderId(long workspaceId);

    /** When the connection to the provider was made. It keeps this time when it reconnects. */
    Optional<Instant> findConnectedAt(long workspaceId, long connectionId);

    /** Tools with a connection on record, including ones that have since disconnected. */
    List<RecordedSource> sourceStates(long workspaceId);

    record RecordedSource(long id, IntegrationKind kind, SourceState state, ProviderReference reference) {}

    enum SourceState {
        DISCONNECTED,
        STOPPED,
        ACTIVE
    }

    record TeamSource(
            long connectionId,
            IntegrationKind kind,
            String origin,
            String teamId,
            @Nullable String teamName) {}

    /** The connections that a member links an account to during onboarding, also those that ended. */
    List<LinkableConnection> findLinkable(long workspaceId);

    /** @param serverUrl the address of the server, the public one when the connection names none */
    record Provider(long connectionId, IntegrationKind kind, String serverUrl) {
        public boolean matches(GitProviderRegistry.ActorProfile actor) {
            var type = kind.scmProviderType();
            return type.name().equals(actor.providerType())
                    && type.sourceOrigin(serverUrl)
                            .filter(origin -> type.sourceOrigin(actor.serverUrl())
                                    .filter(origin::equals)
                                    .isPresent())
                            .isPresent();
        }
    }

    /**
     * @param scmKinds source-control tools with active, matching settings, including non-HTTPS servers
     * @param sites active HTTPS source-control origins for explicit browser grants
     * @param activitySources the workspace's repository sources, including HTTP servers without browser grants
     * @param linkHosts hosts of all active connections. Workspaces adds its own addresses.
     */
    record Listing(
            Set<String> linkHosts,
            Set<IntegrationKind> scmKinds,
            List<ProviderReference> sites,
            List<ProviderReference> activitySources,
            List<TeamSource> teamSources) {
        public @Nullable IntegrationKind soleScmKind() {
            return scmKinds.size() == 1 ? scmKinds.iterator().next() : null;
        }
    }

    /**
     * @param active whether the connection is active now
     * @param serverUrl the instance whose origin a login provider and an account link must match
     * @param teamId the provider account that an account link must name
     * @param teamName the name of the team, null for a tool that stores none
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
