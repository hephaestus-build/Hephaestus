package de.tum.cit.aet.hephaestus.connections.connection;

import java.time.Instant;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

/**
 * The one problem of a connection that an admin acts on first.
 *
 * @param since when Hephaestus found it, or {@code null} when no record says so
 */
@NamedInterface(name = "connection", propagate = false)
public record ConnectionProblem(
        ConnectionProblemType type,
        ConnectionProblemAction action,
        @Nullable Instant since) {}
