package de.tum.cit.aet.hephaestus.connections.integrations;

/** A version detects a change of authority. It does not confer authority. */
public record ConnectionVersion(long lifecycle, long credential) {}
