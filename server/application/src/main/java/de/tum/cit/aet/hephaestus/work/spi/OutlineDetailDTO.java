package de.tum.cit.aet.hephaestus.work.spi;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference.Visible;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

public record OutlineDetailDTO(
        @Nullable String text,
        @Nullable Visible author,
        @Nullable Instant publishedAt,
        @Nullable String revision,
        @Nullable String collectionIcon,
        @Nullable String collectionColor,
        @NonNull List<OutlineCommentDTO> comments,
        @NonNull List<OutlineRevisionDTO> revisions) {
    public record OutlineCommentDTO(
            @NonNull String id,
            @Nullable String parent,
            @NonNull Visible author,
            @NonNull Instant createdAt,
            @NonNull Instant updatedAt,
            @NonNull String body,
            @Nullable String anchor,
            @Nullable Instant resolvedAt,
            @Nullable Visible resolver) {}

    public record OutlineRevisionDTO(
            @NonNull String id,
            @NonNull Visible author,
            @NonNull Instant createdAt) {}
}
