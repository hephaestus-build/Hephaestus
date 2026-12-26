package de.tum.cit.aet.hephaestus.workspaces;

import de.tum.cit.aet.hephaestus.workspaces.spi.ConnectedProvider;
import java.net.URI;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Combines the instance's own host with the hosts of one workspace's active connections. */
@Component
public class ModelLinkHosts {
    private final ConnectedProvider provider;
    private final Set<String> ownHosts;

    ModelLinkHosts(ConnectedProvider provider, @Value("${hephaestus.webapp.url:}") String webappUrl) {
        this.provider = provider;
        var own = new HashSet<String>();
        try {
            var host = URI.create(webappUrl.trim()).getHost();
            if (host != null) own.add(host.toLowerCase(Locale.ROOT));
        } catch (IllegalArgumentException ignored) {
            // A malformed instance URL must not authorize any link.
        }
        this.ownHosts = Set.copyOf(own);
    }

    /** Reads current connection hosts once for a single message. */
    public Set<String> forWorkspace(long workspaceId) {
        var listing = provider.findAll(Set.of(workspaceId)).get(workspaceId);
        return listing == null ? ownHosts : withInstanceHosts(listing.linkHosts());
    }

    /** The workspace list has already read the hosts of the connections in one batch. */
    Set<String> withInstanceHosts(Set<String> linkHosts) {
        if (linkHosts.isEmpty()) return ownHosts;
        var hosts = new HashSet<>(ownHosts);
        hosts.addAll(linkHosts);
        return Set.copyOf(hosts);
    }
}
