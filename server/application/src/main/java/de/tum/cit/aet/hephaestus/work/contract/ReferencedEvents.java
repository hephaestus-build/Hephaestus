package de.tum.cit.aet.hephaestus.work.contract;

import java.util.Set;
import java.util.UUID;

/** Which of the events of this workspace a review still names. */
public interface ReferencedEvents {
    Set<UUID> referenced(long workspaceId, Set<UUID> eventIds);
}
