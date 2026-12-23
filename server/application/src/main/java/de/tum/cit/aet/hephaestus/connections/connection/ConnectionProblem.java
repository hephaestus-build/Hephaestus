package de.tum.cit.aet.hephaestus.connections.connection;

import java.time.Instant;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

/**
 * The one problem of a connection that an admin acts on first.
 *
 * @param since when Hephaestus found it, or {@code null} when no record says so
 * @param projectIds the projects at the provider that have the problem. Empty when the whole connection has it
 */
@NamedInterface(name = "connection", propagate = false)
public record ConnectionProblem(
        ConnectionProblemType type,
        ConnectionProblemAction action,
        @Nullable Instant since,
        Set<Long> projectIds) {}
