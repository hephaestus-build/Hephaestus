package de.tum.cit.aet.hephaestus.connections.inbox;

import de.tum.cit.aet.hephaestus.platform.evaluation.ConditionalOnEvaluation;
import de.tum.cit.aet.hephaestus.platform.evaluation.EvaluationObservations;
import de.tum.cit.aet.hephaestus.platform.evaluation.EvaluationWork;
import de.tum.cit.aet.hephaestus.work.item.Item;
import java.util.List;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnEvaluation
class ProviderEventEvaluationWork implements EvaluationWork, ProviderEventNotifications.Observer {

    private final ProviderEventRepository repository;
    private final EvaluationObservations observer;

    ProviderEventEvaluationWork(ProviderEventRepository repository, EvaluationObservations observer) {
        this.repository = repository;
        this.observer = observer;
    }

    @Override
    public void changed() {
        observer.changed();
    }

    @Override
    @SuppressWarnings("try") // The pending call keeps the evaluation open until the handler returns.
    public void process(long eventId, Runnable handler) {
        try (var call = observer.beginCall(EvaluationObservations.CallKind.PROVIDER_EVENT, Long.toString(eventId))) {
            handler.run();
        }
    }

    @Override
    public List<Item> items(List<Long> workspaceIds) {
        // Installation events have no workspace. Use a nonmatching ID when there are no workspace roots,
        // so the bound workspace predicate stays valid and the inbox still reports installation events.
        var scope = workspaceIds.isEmpty() ? List.of(0L) : workspaceIds;
        return repository.findEvaluationWork(scope).stream()
                .map(row -> new Item("provider_event", row.getId(), row.getState(), null))
                .toList();
    }
}
