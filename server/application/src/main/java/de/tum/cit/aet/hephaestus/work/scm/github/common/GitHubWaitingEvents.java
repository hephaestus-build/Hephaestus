package de.tum.cit.aet.hephaestus.work.scm.github.common;

import de.tum.cit.aet.hephaestus.connections.contract.Event;
import de.tum.cit.aet.hephaestus.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.connections.provider.github.GitHubEventResources;
import org.springframework.modulith.NamedInterface;

/** The events of the workspace that wait while the deletion of an item is handled. */
@NamedInterface(name = "github-common", propagate = false)
public interface GitHubWaitingEvents {
    /**
     * Ends the waiting events that have the words of the item, so none of them stores it later. The handler looks for
     * the stored item only after this: an event that is handled at the same moment either commits first or not at all.
     * Two deletions can each wait for the event of the other. PostgreSQL then ends one of them, and it runs again.
     *
     * @param item the deleted item, as {@link GitHubEventResources} writes it
     */
    void end(Event delivery, String item, EventSteps deletion);
}
