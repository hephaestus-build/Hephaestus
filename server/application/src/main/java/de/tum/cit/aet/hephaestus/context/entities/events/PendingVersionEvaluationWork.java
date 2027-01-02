package de.tum.cit.aet.hephaestus.context.entities.events;

import de.tum.cit.aet.hephaestus.platform.runtime.RuntimeRole;
import de.tum.cit.aet.hephaestus.platform.testmode.ConditionalOnEvaluation;
import de.tum.cit.aet.hephaestus.platform.testmode.EvaluationWork;
import java.time.Clock;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnEvaluation
@RequiredArgsConstructor
class PendingVersionEvaluationWork implements EvaluationWork {
    private final ItemEventRepository events;
    private final ItemEventLedgerProperties properties;
    private final Clock clock;
    private final Environment environment;

    @Override
    public List<Item> items(List<Long> workspaceIds) {
        if (!RuntimeRole.hasAgentRuntime(environment)) return List.of();
        var now = clock.instant();
        return workspaceIds.stream()
                .flatMap(ws -> events.pendingPins(ws, now.minus(properties.pendingLapseAfter())).stream())
                .map(row -> new Item("item_event", row.getId(), row.getState(), row.getFutureDueAt()))
                .toList();
    }
}
