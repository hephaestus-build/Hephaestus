package de.tum.cit.aet.hephaestus.operations.installation.settings;

import jakarta.validation.constraints.NotNull;
import org.jspecify.annotations.NonNull;

/** The instance admin's view of the public usage page: whether it is on. */
public record PublicUsagePolicyDTO(@NonNull @NotNull Boolean allowed) {}
