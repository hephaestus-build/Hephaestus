package de.tum.cit.aet.hephaestus.context.actions.outbox;

import de.tum.cit.aet.hephaestus.platform.testmode.ConditionalOnEvaluation;
import de.tum.cit.aet.hephaestus.platform.testmode.EvaluationWork;
import java.util.ArrayList;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnEvaluation
@RequiredArgsConstructor
class ActionEvaluationWork implements EvaluationWork {

    private final AgentActionRepository repository;
    private final ActionScope scope;

    @Override
    public List<Item> items(List<Long> workspaceIds) {
        // Instance actions still run on a server that has no workspace roots.
        var found = new ArrayList<Item>();
        for (long workspace : workspaceIds) found.addAll(scope.in(workspace, () -> itemsOf(workspace)));
        found.addAll(scope.in(null, () -> itemsOf(null)));
        return List.copyOf(found);
    }

    private List<Item> itemsOf(@Nullable Long workspace) {
        return repository.findEvaluationWork(workspace).stream()
                .map(row -> new Item("agent_action", row.getId(), row.getState(), row.getFutureDueAt()))
                .toList();
    }
}
