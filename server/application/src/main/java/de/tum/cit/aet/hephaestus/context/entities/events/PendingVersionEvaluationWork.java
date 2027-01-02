package de.tum.cit.aet.hephaestus.context.entities.events;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.runtime.RuntimeRole;
import de.tum.cit.aet.hephaestus.platform.testmode.ConditionalOnEvaluation;
import de.tum.cit.aet.hephaestus.platform.testmode.EvaluationWork;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnEvaluation
@RequiredArgsConstructor
@OwnerScope.StoredOwnerOperation
class PendingVersionEvaluationWork implements EvaluationWork {
    private final ItemEventRepository events;
    private final ItemEventLedgerProperties properties;
    private final Clock clock;
    private final Environment environment;
    private final OwnerScope owners;

    @Override
    public List<Item> items(List<Long> workspaceIds) {
        if (!RuntimeRole.hasAgentRuntime(environment)) return List.of();
        var lapsed = clock.instant().minus(properties.pendingLapseAfter());
        var items = new ArrayList<Item>();
        for (long workspace : workspaceIds)
            owners.inWorkspaceJob(workspace, () -> {
                for (var row : events.pendingPins(workspace, lapsed))
                    items.add(new Item("item_event", row.getId(), row.getState(), row.getFutureDueAt()));
            });
        return items;
    }
}
