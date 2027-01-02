package de.tum.cit.aet.hephaestus.mentoring.conversations;

import de.tum.cit.aet.hephaestus.context.connections.integrations.Observation.DirectMessage;

/** A personal session can receive a direct message only when a runtime is available. */
@FunctionalInterface
public interface DirectMessages {
    void receive(DirectMessage message);
}
