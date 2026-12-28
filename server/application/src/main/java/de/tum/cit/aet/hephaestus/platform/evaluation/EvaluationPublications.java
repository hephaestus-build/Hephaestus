package de.tum.cit.aet.hephaestus.platform.evaluation;

import de.tum.cit.aet.hephaestus.platform.events.EventPublicationStore;
import de.tum.cit.aet.hephaestus.work.item.Item;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnEvaluation
@RequiredArgsConstructor
class EvaluationPublications implements EvaluationWork {

    private final EventPublicationStore publications;

    @Override
    public List<Item> items(List<Long> workspaceIds) {
        return publications.incompleteIds().stream()
                .map(id -> new Item("event_publication", id, "INCOMPLETE", null))
                .toList();
    }
}
