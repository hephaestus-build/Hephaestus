package de.tum.cit.aet.hephaestus.context.integrations.gitlab.sync.webhooks.ingress;

import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLocks;
import de.tum.cit.aet.hephaestus.context.connections.contract.Event;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventConnections;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.connection.GitLabInstanceProperties;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.connection.GitLabServers;
import de.tum.cit.aet.hephaestus.context.sync.inbox.ProviderEvent;
import de.tum.cit.aet.hephaestus.context.sync.inbox.ProviderEventProof;
import de.tum.cit.aet.hephaestus.context.sync.inbox.UnprovenDeliveryException;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceEventScope;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceSummaryQuery;
import de.tum.cit.aet.hephaestus.testconfig.ProviderEvents;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

public record GitLabProofFixture(ProviderEventProof proof, EventConnections holds) {
    public static final Class<? extends RuntimeException> UNPROVEN = UnprovenDeliveryException.class;

    public static GitLabWebhookRoute route(
            long connection, long workspace, String origin, long group, UUID registration, UUID hook) {
        return new GitLabWebhookRoute(connection, workspace, origin, group, registration, hook, null);
    }

    public record Sender(
            long workspace,
            String origin,
            long connection,
            long group,
            @Nullable Long project,
            long lifecycle) {}

    public Event.@Nullable Connection prove(@Nullable Long workspace, String body, @Nullable Sender sender) {
        var webhook = sender == null
                ? null
                : new ProviderEvent.Webhook(
                        sender.origin(),
                        sender.workspace(),
                        sender.connection(),
                        sender.group(),
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        sender.project(),
                        sender.lifecycle());
        var event = ProviderEvents.event(
                GitLabWebhookRoute.subject(sender == null ? 1 : sender.connection(), "issue"),
                body.getBytes(StandardCharsets.UTF_8),
                new ProviderEvent.Details(
                        null,
                        sender == null ? null : sender.origin(),
                        webhook,
                        List.of(),
                        Map.of(),
                        sender == null ? null : sender.connection()));
        return proof.prove(workspace, event);
    }

    public static Event.Connection reference(
            List<ProviderEventProof> proofs,
            String origin,
            long workspaceId,
            long connectionId,
            long group,
            long lifecycle) {
        return reference(proofs, origin, workspaceId, connectionId, group, lifecycle, "{}");
    }

    public static Event.Connection reference(
            List<ProviderEventProof> proofs,
            String origin,
            long workspaceId,
            long connectionId,
            long group,
            long lifecycle,
            String content) {
        var proof = proofs.stream()
                .filter(candidate -> candidate.owns(GitLabWebhookRoute.subject(connectionId, "issue")))
                .findFirst()
                .orElseThrow();
        var sender = new ProviderEvent.Webhook(
                origin, workspaceId, connectionId, group, UUID.randomUUID(), UUID.randomUUID(), null, lifecycle);
        var event = ProviderEvents.event(
                GitLabWebhookRoute.subject(connectionId, "issue"),
                content.getBytes(StandardCharsets.UTF_8),
                new ProviderEvent.Details(null, origin, sender, List.of(), Map.of(), connectionId));
        return Objects.requireNonNull(proof.prove(workspaceId, event));
    }

    public static GitLabProofFixture using(
            ConnectionLocks locks,
            ActiveConnections sources,
            WorkspaceSummaryQuery workspaces,
            WorkspaceEventScope scope,
            String serverUrl,
            ObjectMapper mapper,
            TransactionTemplate transactions) {
        var proof = new GitLabDeliveryProof(
                locks,
                sources,
                workspaces,
                scope,
                new GitLabServers(new GitLabInstanceProperties(serverUrl, List.of()), true),
                mapper,
                transactions);
        return new GitLabProofFixture(proof, proof);
    }
}
