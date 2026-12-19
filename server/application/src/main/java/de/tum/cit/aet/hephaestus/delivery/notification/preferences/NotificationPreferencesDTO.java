package de.tum.cit.aet.hephaestus.delivery.notification.preferences;

import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import org.jspecify.annotations.NonNull;

public record NotificationPreferencesDTO(
        @Schema(requiredMode = RequiredMode.REQUIRED) boolean productFeedback,

        @Schema(requiredMode = RequiredMode.REQUIRED, description = "The account has an active verified email address")
        boolean emailAvailable,

        @Schema(
                requiredMode = RequiredMode.REQUIRED,
                description = "This instance has an email transport and sender configured")
        boolean deliveryConfigured,

        @Schema(requiredMode = RequiredMode.REQUIRED) boolean workspaceAlerts,

        @NonNull String etag,

        @Schema(requiredMode = RequiredMode.REQUIRED) boolean productFeedbackUpdates) {}
