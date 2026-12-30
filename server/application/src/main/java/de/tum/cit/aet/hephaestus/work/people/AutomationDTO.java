package de.tum.cit.aet.hephaestus.work.people;

import jakarta.validation.constraints.NotNull;
import org.jspecify.annotations.NonNull;

public record AutomationDTO(@NonNull @NotNull Boolean automated) {}
