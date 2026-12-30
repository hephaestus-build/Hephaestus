package de.tum.cit.aet.hephaestus.work.integrations.gitlab.workspace;

import de.tum.cit.aet.hephaestus.connections.contract.Event;
import de.tum.cit.aet.hephaestus.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.work.events.WorkEventHandling;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.modulith.NamedInterface;

/** Prepares what GitLab reports before the handler writes. */
@NamedInterface(name = "gitlab-common", propagate = false)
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
