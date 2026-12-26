package de.tum.cit.aet.hephaestus.connections.connection;

import java.time.Instant;
import org.springframework.modulith.NamedInterface;

/** A repository that an installation reaches, as the provider showed it at {@code observedAt}. */
@NamedInterface(name = "connection", propagate = false)
public record FirstRepository(long id, String nameWithOwner, String name, boolean isPrivate, Instant observedAt) {}
