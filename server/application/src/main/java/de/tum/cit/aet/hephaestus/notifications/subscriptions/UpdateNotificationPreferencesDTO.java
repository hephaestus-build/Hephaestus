package de.tum.cit.aet.hephaestus.notifications.subscriptions;

import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import jakarta.validation.constraints.NotNull;
import org.jspecify.annotations.NonNull;

public record UpdateNotificationPreferencesDTO(
        @NotNull @NonNull @Schema(requiredMode = RequiredMode.REQUIRED)
        Boolean workspaceAlerts) {}
