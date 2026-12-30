package de.tum.cit.aet.hephaestus.work.people;

import jakarta.validation.constraints.NotNull;
import org.jspecify.annotations.NonNull;

/** Whether the members of the workspace see a person or a place. */
public record VisibilityDTO(@NonNull @NotNull Boolean hidden) {}
