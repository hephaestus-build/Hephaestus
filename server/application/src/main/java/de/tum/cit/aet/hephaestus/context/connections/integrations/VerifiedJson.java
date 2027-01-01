package de.tum.cit.aet.hephaestus.context.connections.integrations;

import de.tum.cit.aet.hephaestus.context.connections.contract.Event;
import de.tum.cit.aet.hephaestus.platform.egress.provider.ParsedPayload;

/** A delivery proof and the exact payload checked by that proof. */
public interface VerifiedJson extends Event.Connection, ParsedPayload {}
