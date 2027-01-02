package de.tum.cit.aet.hephaestus.context.connections.integrations;

import de.tum.cit.aet.hephaestus.context.connections.contract.Event;
import org.springframework.modulith.NamedInterface;

/** A delivery proof and the exact payload checked by that proof. */
@NamedInterface(name = "integrations", propagate = false)
public interface VerifiedJson extends Event.Connection, ParsedPayload {}
