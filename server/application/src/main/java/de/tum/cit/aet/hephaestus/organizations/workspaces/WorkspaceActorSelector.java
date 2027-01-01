package de.tum.cit.aet.hephaestus.organizations.workspaces;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ConnectedProvider;
import java.util.List;
import java.util.Optional;
import org.springframework.stereotype.Component;

@Component
public class WorkspaceActorSelector {

    private final ConnectedProvider provider;
    private final GitProviderRegistry providers;

    public WorkspaceActorSelector(ConnectedProvider provider, GitProviderRegistry providers) {
        this.provider = provider;
        this.providers = providers;
    }

    /**
     * @param memberIdsInLinkOrder the account's actors that are members of the workspace, in
     *     linking order
     */
    public Optional<Long> select(long workspaceId, List<Long> memberIdsInLinkOrder) {
        if (memberIdsInLinkOrder.size() <= 1) {
            return memberIdsInLinkOrder.stream().findFirst();
        }
        var sources = provider.activeSources(workspaceId);
        if (sources.isEmpty()) return memberIdsInLinkOrder.stream().findFirst();
        var actors = providers.actors(memberIdsInLinkOrder);
        var matches = memberIdsInLinkOrder.stream()
                .filter(id -> {
                    var actor = actors.get(id);
                    return actor != null && sources.stream().anyMatch(source -> source.matches(actor));
                })
                .toList();
        if (matches.size() == 1) return Optional.of(matches.getFirst());
        // Link order cannot tell which of several connected identities the request means.
        return sources.size() == 1 ? memberIdsInLinkOrder.stream().findFirst() : Optional.empty();
    }

    /**
     * The identity provider of the instance the workspace's active SCM connection reads from; empty
     * without a connection or before anything from that instance was recorded.
     */
    public Optional<Long> connectedServerId(long workspaceId) {
        return provider.findIdentityServerId(workspaceId);
    }
}
