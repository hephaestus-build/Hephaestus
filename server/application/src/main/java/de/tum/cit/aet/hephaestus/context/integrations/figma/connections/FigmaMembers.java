package de.tum.cit.aet.hephaestus.context.integrations.figma.connections;

import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Receiver;

/** Recheck a previously confirmed file for a personal read. This cannot grant access to another file. */
public interface FigmaMembers {
    boolean stillAllowed(Receiver receiver, long accountId, String fileKey);
}
