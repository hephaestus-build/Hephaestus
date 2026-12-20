package de.tum.cit.aet.hephaestus.delivery.notification.preferences;

import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import jakarta.validation.constraints.NotNull;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

public record UpdateNotificationPreferencesDTO(
        @NotNull @NonNull @Schema(requiredMode = RequiredMode.REQUIRED)
        Boolean productFeedback,

        @NotNull @NonNull @Schema(requiredMode = RequiredMode.REQUIRED)
        Boolean workspaceAlerts,

        @Nullable
        @Schema(description = "Updates on your own product feedback. On by default. Absent keeps the saved choice.")
        Boolean productFeedbackUpdates) {}
