package de.tum.cit.aet.hephaestus.work.integrations.gitlab;

import de.tum.cit.aet.hephaestus.connections.contract.Event;
import de.tum.cit.aet.hephaestus.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.connections.inbox.IntegrationEvents;
import de.tum.cit.aet.hephaestus.connections.integrations.Integration;
import de.tum.cit.aet.hephaestus.connections.integrations.Requests.Receiver;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.GitLabObservations.Change;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.pullrequest.GitLabMergeRequestProcessor.StoredVersion;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.pullrequest.dto.GitLabMergeRequestEventDTO;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

@Component
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true")
@RequiredArgsConstructor
public class GitLabDeliveries {
    private final GitLabSelection selection;
    private final Integration<?, ?, Change, ?> integration;
    private final IntegrationEvents.Routing routing;
    private final TransactionTemplate transactions;

    public void merge(Event event, GitLabMergeRequestEventDTO payload, StoredVersion stored, EventSteps steps) {
        if (event.workspaceId() == null || event.connectionId() == null || payload.project() == null
                || payload.objectAttributes() == null || payload.isConfidential()) return;
        var receiver = new Receiver(event.workspaceId(), event.connectionId());
        var subject = selection.merge(receiver, payload.project().id(), stored.nativeId(),
                payload.objectAttributes().authorId()).orElse(null);
        if (subject == null) return;
        var change = new Change(subject.id(), subject.actor(), stored, payload);
        GitLabDiffs.duringDelivery(() -> IntegrationEvents.deliver(integration, change, event, steps, transactions, routing));
    }
}
