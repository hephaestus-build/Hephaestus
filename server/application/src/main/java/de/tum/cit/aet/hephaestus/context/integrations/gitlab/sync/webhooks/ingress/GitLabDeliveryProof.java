package de.tum.cit.aet.hephaestus.context.integrations.gitlab.sync.webhooks.ingress;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnection.GroupFacts;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionEndedException.WorkspacePaused;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLocks;
import de.tum.cit.aet.hephaestus.context.connections.contract.Event;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventConnections;
import de.tum.cit.aet.hephaestus.context.connections.integrations.VerifiedJson;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.connection.GitLabServers;
import de.tum.cit.aet.hephaestus.context.sync.inbox.PayloadParsingException;
import de.tum.cit.aet.hephaestus.context.sync.inbox.ProviderEvent;
import de.tum.cit.aet.hephaestus.context.sync.inbox.ProviderEventProof;
import de.tum.cit.aet.hephaestus.context.sync.inbox.UnprovenDeliveryException;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace.WorkspaceStatus;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceEventScope;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceSummaryQuery;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true")
class GitLabDeliveryProof implements ProviderEventProof, EventConnections {
    private final ConnectionLocks locks;
    private final ActiveConnections sources;
    private final WorkspaceSummaryQuery workspaces;
    private final WorkspaceEventScope scope;
    private final GitLabServers servers;
    private final ObjectMapper mapper;
    private final TransactionTemplate transactions;

    private record Reference(long workspaceId, long connectionId, String serverUrl, long groupId, long lifecycle) {}

    private record Verified(Reference reference, String content, JsonNode payload) implements VerifiedJson {
        @Override
        public String toString() {
            return "GitLab delivery reference";
        }
    }

    @Override
    public boolean owns(String subject) {
        return GitLabWebhookRoute.owns(subject);
    }

    @Override
    public Event.@Nullable Connection prove(@Nullable Long workspaceId, ProviderEvent event) {
        if (!(event.details().sender() instanceof ProviderEvent.Webhook sender)) {
            throw new UnprovenDeliveryException();
        }
        if (!Objects.equals(workspaceId, sender.workspaceId())
                || servers.find(sender.serverUrl()).isEmpty()) return null;
        var reference = new Reference(
                sender.workspaceId(), sender.connectionId(), sender.serverUrl(), sender.groupId(), sender.lifecycle());
        if (!Boolean.TRUE.equals(transactions.execute(status -> stillActive(reference)))) return null;
        var route = new GitLabWebhookRoute(
                sender.connectionId(),
                sender.workspaceId(),
                sender.serverUrl(),
                sender.groupId(),
                sender.registration(),
                sender.hook(),
                sender.projectId());
        try {
            String content = event.contentAsText();
            var root = mapper.readTree(content);
            if (!root.isObject()) throw new PayloadParsingException("GitLab webhook payload cannot be parsed");
            return route.covers(root) ? new Verified(reference, content, root) : null;
        } catch (JacksonException failure) {
            throw new PayloadParsingException("GitLab webhook payload cannot be parsed", failure);
        }
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean holds(Event.Connection connection) {
        if (!(connection instanceof Verified verified))
            throw new IllegalArgumentException("Expected a proved delivery");
        return stillActive(verified.reference());
    }

    private boolean stillActive(Reference sender) {
        long workspaceId = sender.workspaceId();
        var held = locks.holdActive(workspaceId, IntegrationKind.GITLAB, sender.connectionId());
        if (held.isEmpty()) return false;
        var workspace = workspaces.findState(workspaceId).orElseThrow();
        if (WorkspaceStatus.SUSPENDED.name().equals(workspace.status())) throw new WorkspacePaused(workspaceId);
        // A replacement hook keeps the delivery. A reconnect changes the lifecycle even on the same row.
        return workspace.active()
                && scope.admitted(workspaceId).isPresent()
                && held.get().fencingToken().lifecycleGeneration() == sender.lifecycle()
                && sources.findActive(workspaceId, sender.connectionId())
                        .filter(source -> source.isAt(sender.serverUrl()))
                        .flatMap(GroupFacts::groupOf)
                        .filter(group -> group == sender.groupId())
                        .isPresent();
    }
}
