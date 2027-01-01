package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace;

import de.tum.cit.aet.hephaestus.context.connections.contract.Event;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.context.sync.events.WorkEventHandling;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Autowired;

/** Prepares what GitLab reports before the handler writes. */
public abstract class GitLabEventHandling<T> extends WorkEventHandling<T> {
    private @Nullable GitLabEventPreparation preparation;

    @Autowired
    void configurePreparation(GitLabEventPreparation preparation) {
        this.preparation = preparation;
    }

    @Override
    public Answer handle(Event event, EventSteps steps) {
        return Objects.requireNonNull(preparation).prepare(event, steps, () -> super.handle(event, steps));
    }
}
