package de.tum.cit.aet.hephaestus.context.connections.connection;

import org.springframework.modulith.NamedInterface;

/**
 * An active connection whose row the caller's transaction holds.
 *
 * @param version the stored version of the row, which also moves when the configuration or a repository changes
 */
@NamedInterface(name = "connection", propagate = false)
public record LockedConnection(ConnectionFencingToken fencingToken, long version) {}
