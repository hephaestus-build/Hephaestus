package de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.item;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference.Visible;
import de.tum.cit.aet.hephaestus.context.queries.WorkCountDTO;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

@Schema(
        name = "OutlineInsights",
        description =
                "What happened to the documents that you may open and that match the filter. Each number has the query that lists exactly its documents")
public record OutlineInsightsDTO(
        @NonNull WorkCountDTO documents,

        @Nullable
        @Schema(
                description =
                        "Documents with an unresolved comment; absent if the filter asks for documents without one")
        WorkCountDTO unresolved,

        @NonNull @Schema(description = "Documents whose last edit was before quietSince")
        WorkCountDTO quiet,

        @NonNull LocalDate quietSince,
        @NonNull Instant asOf,

        @NonNull @Schema(description = "The collections with a matching document, by name")
        List<OutlineCollectionDTO> collections,

        @NonNull
        @Schema(
                description =
                        "Days in UTC with a publication or a saved revision that you may see, oldest first. An edit without a saved revision shows only in lastEditedAt")
        List<OutlineDayDTO> days) {

    @Schema(name = "OutlineCollectionSummary")
    public record OutlineCollectionDTO(
            @NonNull String collectionId,
            @NonNull Visible reference,
            @NonNull WorkCountDTO documents,

            @Nullable @Schema(description = "Absent as in the total")
            WorkCountDTO unresolved,

            @NonNull WorkCountDTO quiet,
            @NonNull Instant lastEditedAt) {}

    @Schema(name = "OutlineDay")
    public record OutlineDayDTO(
            @NonNull LocalDate day,

            @NonNull @Schema(description = "Documents with a publication or a saved revision on this day")
            WorkCountDTO documents) {}

    @Schema(name = "OutlineDocumentRow")
    public record OutlineDocumentRowDTO(
            @NonNull String id,
            @NonNull Visible reference,

            @Nullable @Schema(description = "Absent if you can open the document but not its collection")
            String collectionId,

            @Nullable
            @Schema(description = "The document that contains it; absent at the top, and if you may not open that one")
            String parentDocumentId,

            @Nullable Visible author,
            @NonNull Instant publishedAt,

            @NonNull @Schema(description = "The last edit, also if its author is not shown")
            Instant lastEditedAt,

            @Nullable @Schema(description = "Absent if the last edit has no author that you may see")
            Visible lastEditedBy,

            @Schema(
                    requiredMode = Schema.RequiredMode.REQUIRED,
                    description = "Revisions that match the filter and whose author you may see")
            int revisions,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            int unresolvedComments,

            @Nullable @Schema(description = "When the oldest unresolved comment was written")
            Instant unresolvedSince) {}
}
