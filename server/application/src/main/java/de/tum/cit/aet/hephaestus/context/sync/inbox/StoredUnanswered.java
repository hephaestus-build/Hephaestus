package de.tum.cit.aet.hephaestus.context.sync.inbox;

import static de.tum.cit.aet.hephaestus.platform.persistence.TransactionCallbacks.afterCommit;

import de.tum.cit.aet.hephaestus.context.connections.contract.Unanswered;
import de.tum.cit.aet.hephaestus.context.connections.contract.UnansweredMessages;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class StoredUnanswered implements UnansweredMessages {
    private final ProviderEventRepository events;
    private final ProviderEventMetrics metrics;

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void record(long workspaceId, long eventId, Unanswered reason) {
        events.recordUnanswered(workspaceId, eventId, reason.name())
                .ifPresent(subject -> afterCommit(() -> metrics.unanswered(subject, reason)));
    }
}
