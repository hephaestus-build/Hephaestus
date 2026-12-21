package de.tum.cit.aet.hephaestus.workspaces;

import de.tum.cit.aet.hephaestus.workspaces.addresses.PublicWorkspaceHostProperties;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceConnectionSummaries;
import java.net.URI;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Combines the instance's own addresses with the hosts of one workspace's active connections. */
@Component
public class ModelLinkHosts {
    private final WorkspaceConnectionSummaries connections;
    private final Set<String> ownHosts;

    ModelLinkHosts(
            WorkspaceConnectionSummaries connections,
            @Value("${hephaestus.webapp.url:}") String webappUrl,
            PublicWorkspaceHostProperties publicHosts) {
        this.connections = connections;
        var own = new HashSet<String>();
        try {
            var host = URI.create(webappUrl.trim()).getHost();
            if (host != null) own.add(host.toLowerCase(Locale.ROOT));
        } catch (IllegalArgumentException ignored) {
            // A malformed instance URL must not authorize any link.
        }
        if (publicHosts.enabled()) {
            own.add(publicHosts.baseDomain());
            own.add("." + publicHosts.baseDomain());
        }
        this.ownHosts = Set.copyOf(own);
    }

    /** Reads current connection hosts once for a single message. */
    public Set<String> forWorkspace(long workspaceId) {
        var listing = connections.listings(Set.of(workspaceId)).get(workspaceId);
        return listing == null ? ownHosts : withInstanceHosts(listing.providerHosts());
    }

    /** The workspace list has already read the provider hosts in one batch. */
    Set<String> withInstanceHosts(Set<String> providerHosts) {
        if (providerHosts.isEmpty()) return ownHosts;
        var hosts = new HashSet<>(ownHosts);
        hosts.addAll(providerHosts);
        return Set.copyOf(hosts);
    }
}
