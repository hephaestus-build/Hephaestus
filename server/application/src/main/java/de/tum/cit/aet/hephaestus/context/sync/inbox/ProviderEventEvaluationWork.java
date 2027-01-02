package de.tum.cit.aet.hephaestus.context.sync.inbox;

import de.tum.cit.aet.hephaestus.platform.testmode.ConditionalOnEvaluation;
import de.tum.cit.aet.hephaestus.platform.testmode.EvaluationObservations;
import de.tum.cit.aet.hephaestus.platform.testmode.EvaluationWork;
import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnEvaluation
class ProviderEventEvaluationWork implements EvaluationWork, ProviderEventNotifications.Observer {

    private final ProviderEventRepository repository;
    private final EvaluationObservations observer;
    private final InboxOwners owners;

    ProviderEventEvaluationWork(
            ProviderEventRepository repository, EvaluationObservations observer, InboxOwners owners) {
        this.owners = owners;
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
        var items = new ArrayList<Item>();
        for (long workspace : workspaceIds) items.addAll(owners.inTransaction(workspace, () -> read(workspace)));
        items.addAll(owners.inTransaction(null, () -> read(null)));
        return List.copyOf(items);
    }

    private List<Item> read(@Nullable Long workspace) {
        return repository.findEvaluationWork(workspace).stream()
                .map(row -> new Item("provider_event", row.getId(), row.getState(), null))
                .toList();
    }
}
