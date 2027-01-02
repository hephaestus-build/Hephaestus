package de.tum.cit.aet.hephaestus.context.connections.integrations;

import de.tum.cit.aet.hephaestus.context.connections.contract.Event;

/** A delivery proof and the exact payload checked by that proof. */
public interface VerifiedJson extends Event.Connection, ParsedPayload {}
