package de.tum.cit.aet.hephaestus.connections.provider.github.installation;

import de.tum.cit.aet.hephaestus.connections.provider.github.WorkspaceSetup.AccountType;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

@Schema(description = "A GitHub App installation and an instance admin's decision on it")
public record GitHubInstallationDTO(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long installationId,

        @Schema(
                description =
                        "Absent for a personal account whose adopted workspace was deleted, or whose person was erased")
        @Nullable
        String accountLogin,

        @NonNull AccountType accountType,
        @NonNull GitHubInstallationStatus status,
        @NonNull Instant receivedAt,
        @Nullable Instant decidedAt,

        @Schema(description = "What an undecided installation waits for; absent once an instance admin decided on it")
        @Nullable
        GitHubInstallationWait waitsFor,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                description =
                        "Whether an adoption continues the workspace that the GitHub account already has, instead of creating one")
        boolean joinsWorkspace,

        @Schema(
                description =
                        "The workspace that the adoption created or continued; absent once that workspace is deleted")
        @Nullable
        String workspaceSlug) {}
