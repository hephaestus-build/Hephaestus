package de.tum.cit.aet.hephaestus.work.integrations.github.common;

import de.tum.cit.aet.hephaestus.connections.contract.Event;
import de.tum.cit.aet.hephaestus.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.connections.contract.github.GitHubResource;
import org.springframework.modulith.NamedInterface;

/** The events of the workspace that wait while the deletion of an item is handled. */
@NamedInterface(name = "github-common", propagate = false)
public interface GitHubWaitingEvents {
    /**
     * Ends the waiting events that have the words of the item, so none of them stores it later. The handler looks for
     * the stored item only after this: an event that is handled at the same moment either commits first or not at all.
     * Two deletions can each wait for the event of the other. PostgreSQL then ends one of them, and it runs again.
     */
    void end(Event delivery, GitHubResource item, EventSteps deletion);
}
