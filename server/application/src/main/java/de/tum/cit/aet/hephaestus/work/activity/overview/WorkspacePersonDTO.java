package de.tum.cit.aet.hephaestus.work.activity.overview;

import de.tum.cit.aet.hephaestus.work.activity.overview.dto.ActivityContributorKind;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.DirectoryWorkDTO;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

public record WorkspacePersonDTO(
        @NonNull String id,
        @NonNull String name,
        @Nullable String login,
        @Nullable String avatarUrl,
        @Nullable String profileUrl,
        @Nullable Long workAuthorId,
        @Nullable ActivityContributorKind workKind,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean formerMember,
        @NonNull List<TeamNameDTO> teams,
        @Nullable DirectoryWorkDTO work) {
    public record TeamNameDTO(@NonNull Long id, @NonNull String name) {}
}
