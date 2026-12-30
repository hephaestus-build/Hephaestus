package de.tum.cit.aet.hephaestus.connections.integrations;

import de.tum.cit.aet.hephaestus.connections.contract.Event;
import de.tum.cit.aet.hephaestus.platform.provider.ParsedPayload;

/** A delivery proof and the exact payload checked by that proof. */
public interface VerifiedJson extends Event.Connection, ParsedPayload {}
