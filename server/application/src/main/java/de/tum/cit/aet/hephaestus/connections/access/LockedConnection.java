package de.tum.cit.aet.hephaestus.connections.access;

import de.tum.cit.aet.hephaestus.connections.ConnectionFencingToken;

/**
 * An active connection whose row the caller's transaction holds.
 *
 * @param version the stored version of the row, which also moves when the configuration or a repository changes
 */
public record LockedConnection(ConnectionFencingToken fencingToken, long version) {}
