package de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.item;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference.Visible;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SourceOccurrenceDTO;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

@Schema(name = "OutlineDocument")
public record OutlineDocumentDTO(
        @Nullable String text,
        @Nullable Visible author,
        @Nullable Instant publishedAt,
        @Nullable String collectionIcon,
        @Nullable String collectionColor,
        @NonNull List<OutlineCommentDTO> comments,
        @NonNull List<OutlineRevisionDTO> revisions,
        @NonNull List<SourceOccurrenceDTO> history) {
    @Schema(name = "OutlineComment")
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

    @Schema(name = "OutlineRevision")
    public record OutlineRevisionDTO(
            @NonNull String id,
            @NonNull Visible author,
            @NonNull Instant createdAt) {}
}
