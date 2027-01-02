package de.tum.cit.aet.hephaestus.accounts.identities.apps;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

public interface AppRegistrations {
    record AppProviderDTO(
            @NonNull String kind,
            @NonNull List<String> serverUrls,
            @NonNull List<String> scopes,
            @NonNull List<String> optionalScopes,
            @NonNull Boolean signingSecret) {}

    record AppConnectionDTO(
            @NonNull Long workspaceId, @NonNull Long connectionId) {}

    record IntegrationAppDTO(
            @NonNull UUID id,
            @NonNull String kind,
            @NonNull String serverUrl,
            @NonNull String clientId,
            @Nullable String nativeAppId,
            @NonNull Instant clientSecretSetAt,
            @Nullable Instant signingSecretSetAt,
            @NonNull Boolean enabled,
            @NonNull Long version,

            @NonNull
            @Schema(description = "Active connections that use the app. The app cannot be removed while one does.")
            Long connectionCount,

            @NonNull
            @Schema(description = "Sign-in methods that use the app. The app cannot be removed while one does.")
            Long signInCount,

            @NonNull @Schema(description = "People whose linked account depends on the app.")
            Long linkedAccountCount,

            @NonNull List<AppConnectionDTO> connections,
            @NonNull List<String> scopes) {}

    record AppRegistrationsDTO(
            @NonNull List<AppProviderDTO> providers,
            @NonNull List<IntegrationAppDTO> apps) {}

    record RegisterAppDTO(
            @NonNull @NotBlank @Size(max = 10) String kind,
            @NonNull @NotBlank @Size(max = 512) String serverUrl,
            @NonNull @NotBlank @Size(max = 512) String clientId,

            @NonNull @NotBlank @Size(max = 4096) @Schema(accessMode = Schema.AccessMode.WRITE_ONLY)
            String clientSecret,

            @Nullable @Size(max = 128) String nativeAppId,

            @Nullable @Size(max = 4096) @Schema(accessMode = Schema.AccessMode.WRITE_ONLY)
            String signingSecret,

            @Nullable @Size(max = 12) Set<@NotBlank @Size(max = 128) String> optionalScopes) {
        @Override
        public String toString() {
            return "RegisterAppDTO";
        }
    }

    record UpdateAppDTO(
            @NonNull @NotNull @PositiveOrZero Long version,

            @Nullable @Size(max = 4096) @Schema(accessMode = Schema.AccessMode.WRITE_ONLY)
            String clientSecret,

            @Nullable @Size(max = 4096) @Schema(accessMode = Schema.AccessMode.WRITE_ONLY)
            String signingSecret,

            @Nullable Boolean enabled,
            @Nullable @Size(max = 12) Set<@NotBlank @Size(max = 128) String> optionalScopes) {
        @Override
        public String toString() {
            return "UpdateAppDTO";
        }
    }

    /** Serialize changes in the organization and hold the active workspace, if any, until commit. */
    interface Locks {
        boolean holdForChange(@Nullable Long workspaceId);
    }

    AppRegistrationsDTO list(long workspaceId);

    IntegrationAppDTO create(long workspaceId, RegisterAppDTO request);

    IntegrationAppDTO update(long workspaceId, UUID id, UpdateAppDTO request);

    void remove(long workspaceId, UUID id);

    /** Deletes the apps that the workspace registered, with their secrets. Its ended connections then name no app. */
    void eraseWorkspace(long workspaceId);
}
