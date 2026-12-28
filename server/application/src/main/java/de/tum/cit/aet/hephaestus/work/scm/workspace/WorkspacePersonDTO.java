package de.tum.cit.aet.hephaestus.work.scm.workspace;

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
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean formerMember,
        @NonNull List<TeamNameDTO> teams) {
    public record TeamNameDTO(@NonNull Long id, @NonNull String name) {}
}
