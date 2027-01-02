package de.tum.cit.aet.hephaestus.context.queries.people;

import jakarta.validation.constraints.NotNull;
import org.jspecify.annotations.NonNull;

/** Whether the members of the workspace see something, such as a person or a team. */
public record VisibilityDTO(@NonNull @NotNull Boolean hidden) {}
