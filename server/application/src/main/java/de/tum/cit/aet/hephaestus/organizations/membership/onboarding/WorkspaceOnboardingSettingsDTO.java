package de.tum.cit.aet.hephaestus.organizations.membership.onboarding;

import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.util.List;
import org.jspecify.annotations.NonNull;

public record WorkspaceOnboardingSettingsDTO(
        @Schema(requiredMode = RequiredMode.REQUIRED) boolean enabled,
        @Schema(requiredMode = RequiredMode.REQUIRED) long revision,
        @NonNull @NotNull @Size(max = 20) List<@NotNull @Positive Long> requiredConnectionIds) {}
