package de.tum.cit.aet.hephaestus.work.spi;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference.Visible;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

@Schema(name = "OutlineDetail")
public record DocumentDetailDTO(
        @Nullable String text,
        @Nullable Visible author,
        @Nullable Instant publishedAt,
        @Nullable String revision,
        @Nullable String collectionIcon,
        @Nullable String collectionColor,
        @NonNull List<DocumentCommentDTO> comments,
        @NonNull List<DocumentRevisionDTO> revisions) {
    @Schema(name = "OutlineComment")
    public record DocumentCommentDTO(
            @NonNull String id,
            @Nullable String parent,
            @NonNull Visible author,
            @NonNull Instant createdAt,
            @NonNull Instant updatedAt,
            @NonNull String body,
            @Nullable String anchor,
            @Nullable Instant resolvedAt,
            @Nullable Visible resolver) {}

    @Schema(name = "OutlineRevision")
    public record DocumentRevisionDTO(
            @NonNull String id,
            @NonNull Visible author,
            @NonNull Instant createdAt) {}
}
