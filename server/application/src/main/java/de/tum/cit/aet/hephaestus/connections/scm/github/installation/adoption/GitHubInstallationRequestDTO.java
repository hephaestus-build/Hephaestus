package de.tum.cit.aet.hephaestus.connections.scm.github.installation.adoption;

import de.tum.cit.aet.hephaestus.connections.provider.ProvisioningListener.AccountType;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

@Schema(description = "A GitHub App installation and an instance admin's decision on it")
public record GitHubInstallationRequestDTO(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long installationId,

        @Schema(
                description =
                        "Absent for a personal account whose adopted workspace was deleted, or whose person was erased")
        @Nullable
        String accountLogin,

        @NonNull AccountType accountKind,
        @NonNull GitHubInstallationRequestStatus status,
        @NonNull Instant receivedAt,
        @Nullable Instant decidedAt,

        @Schema(description = "The workspace that the adoption created; absent once that workspace is deleted")
        @Nullable
        String workspaceSlug) {}
