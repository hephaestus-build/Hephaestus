package de.tum.cit.aet.hephaestus.context.connections.contract;

import java.time.Instant;

/** A repository that an installation reaches, as the provider showed it at {@code observedAt}. */
public record FirstRepository(long id, String nameWithOwner, String name, boolean isPrivate, Instant observedAt) {}
