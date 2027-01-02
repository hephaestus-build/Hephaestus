package de.tum.cit.aet.hephaestus.context.connections.integrations;

import org.springframework.modulith.NamedInterface;

/** A version detects a change of authority. It does not confer authority. */
@NamedInterface(name = "integrations", propagate = false)
public record ConnectionVersion(long lifecycle, long credential) {}
