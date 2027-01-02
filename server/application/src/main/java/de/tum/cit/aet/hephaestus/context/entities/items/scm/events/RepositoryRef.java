package de.tum.cit.aet.hephaestus.context.entities.items.scm.events;

import org.jspecify.annotations.NonNull;

/** Async domain events must contain immutable references rather than lazy JPA entities. */
public record RepositoryRef(
        @NonNull Long id,
        @NonNull String nameWithOwner,
        @NonNull String defaultBranch) {}
