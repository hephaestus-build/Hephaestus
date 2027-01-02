package de.tum.cit.aet.hephaestus.context.queries.people;

import jakarta.validation.constraints.NotNull;
import org.jspecify.annotations.NonNull;

public record AutomationDTO(@NonNull @NotNull Boolean automated) {}
