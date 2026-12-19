package de.tum.cit.aet.hephaestus.workspaces;

import de.tum.cit.aet.hephaestus.accounts.core.auth.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSourceConnection;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

@Component
public class WorkspaceActorSelector {

    private final WorkspaceSourceConnection sourceConnection;
    private final GitProviderRegistry providers;

    public WorkspaceActorSelector(WorkspaceSourceConnection sourceConnection, GitProviderRegistry providers) {
        this.sourceConnection = sourceConnection;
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
        Set<Long> onConnectedInstance = sourceConnection
                .activeInstance(workspaceId)
                .map(instance -> memberIdsInLinkOrder.stream()
                        .filter(id -> providers
                                .actor(id)
                                .map(actor -> actor.providerType()
                                                .equals(instance.kind().name())
                                        && actor.serverUrl().equals(instance.serverUrl()))
                                .orElse(false))
                        .collect(Collectors.toSet()))
                .orElseGet(Set::of);
        return memberIdsInLinkOrder.stream()
                .filter(onConnectedInstance::contains)
                .findFirst()
                .or(() -> memberIdsInLinkOrder.stream().findFirst());
    }

    /**
     * The identity provider of the instance the workspace's active SCM connection reads from; empty
     * without a connection or before anything from that instance was recorded.
     */
    public Optional<Long> connectedProviderId(long workspaceId) {
        return sourceConnection.activeIdentityProviderId(workspaceId);
    }
}
