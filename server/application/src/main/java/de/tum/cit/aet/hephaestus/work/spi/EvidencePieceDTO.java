package de.tum.cit.aet.hephaestus.work.spi;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.work.evidence.CitationSide;
import io.swagger.v3.oas.annotations.media.DiscriminatorMapping;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/** One opened occurrence. The renderer treats every string as text. */
@Schema(
        oneOf = {
            EvidencePieceDTO.Unavailable.class,
            EvidencePieceDTO.Quote.class,
            EvidencePieceDTO.Diff.class,
            EvidencePieceDTO.Message.class,
            EvidencePieceDTO.ReviewThread.class,
            EvidencePieceDTO.Passage.class,
            EvidencePieceDTO.Section.class,
            EvidencePieceDTO.Header.class,
            EvidencePieceDTO.Comment.class
        },
        discriminatorProperty = "kind",
        discriminatorMapping = {
            @DiscriminatorMapping(value = "UNAVAILABLE", schema = EvidencePieceDTO.Unavailable.class),
            @DiscriminatorMapping(value = "QUOTE", schema = EvidencePieceDTO.Quote.class),
            @DiscriminatorMapping(value = "DIFF", schema = EvidencePieceDTO.Diff.class),
            @DiscriminatorMapping(value = "MESSAGE", schema = EvidencePieceDTO.Message.class),
            @DiscriminatorMapping(value = "THREAD", schema = EvidencePieceDTO.ReviewThread.class),
            @DiscriminatorMapping(value = "PASSAGE", schema = EvidencePieceDTO.Passage.class),
            @DiscriminatorMapping(value = "SECTION", schema = EvidencePieceDTO.Section.class),
            @DiscriminatorMapping(value = "HEADER", schema = EvidencePieceDTO.Header.class),
            @DiscriminatorMapping(value = "COMMENT", schema = EvidencePieceDTO.Comment.class)
        })
public sealed interface EvidencePieceDTO {
    String kind();

    Unavailable UNAVAILABLE = new Unavailable("UNAVAILABLE");

    @Schema(name = "EvidenceTurnDTO")
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Turn(
            @NonNull ProviderReference message,
            @NonNull ProviderReference author,
            @NonNull String text,
            @Nullable Instant sentAt) {}

    @Schema(name = "EvidenceNodeDTO")
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Node(
            @NonNull ProviderReference element,
            @Nullable String text,
            @Nullable String parentId,
            @Nullable String fromId,
            @Nullable String toId) {}

    @Schema(name = "EvidenceUnavailableDTO")
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Unavailable(
            @NonNull @Schema(allowableValues = "UNAVAILABLE")
            String kind) implements EvidencePieceDTO {}

    @Schema(name = "EvidenceQuoteDTO")
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Quote(
            @NonNull @Schema(allowableValues = "QUOTE") String kind,
            @NonNull String quote,
            @NonNull List<String> omissions)
            implements EvidencePieceDTO {}

    @Schema(name = "EvidenceDiffDTO")
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Diff(
            @NonNull @Schema(allowableValues = "DIFF") String kind,
            @NonNull ProviderReference source,
            @Nullable String version,
            @Nullable Instant observedAt,
            @NonNull List<String> omissions,
            @NonNull String path,
            @NonNull String hunk,
            @NonNull CitationSide side,
            @NonNull Integer startLine,
            @NonNull Integer endLine,
            @Nullable Turn comment,
            @Nullable String suggestion)
            implements EvidencePieceDTO {}

    @Schema(name = "EvidenceMessageDTO")
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Message(
            @NonNull @Schema(allowableValues = "MESSAGE") String kind,
            @NonNull ProviderReference source,
            @Nullable String version,
            @Nullable Instant observedAt,
            @NonNull List<String> omissions,
            @NonNull List<Turn> turns,
            @NonNull Integer selected)
            implements EvidencePieceDTO {}

    @Schema(name = "EvidenceThreadDTO")
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record ReviewThread(
            @NonNull @Schema(allowableValues = "THREAD") String kind,
            @NonNull ProviderReference source,
            @Nullable String version,
            @Nullable Instant observedAt,
            @NonNull List<String> omissions,
            @NonNull List<Turn> turns,
            @NonNull Integer selected,
            @Nullable Boolean resolved)
            implements EvidencePieceDTO {}

    @Schema(name = "EvidencePassageDTO")
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Passage(
            @NonNull @Schema(allowableValues = "PASSAGE") String kind,
            @NonNull ProviderReference source,
            @Nullable String version,
            @Nullable Instant observedAt,
            @NonNull List<String> omissions,
            @NonNull List<String> headings,
            @NonNull String text,
            @NonNull String quote)
            implements EvidencePieceDTO {}

    @Schema(name = "EvidenceSectionDTO")
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Section(
            @NonNull @Schema(allowableValues = "SECTION") String kind,
            @NonNull ProviderReference source,
            @Nullable String version,
            @Nullable Instant observedAt,
            @NonNull List<String> omissions,
            @NonNull List<Node> nodes,
            @NonNull String selectedId)
            implements EvidencePieceDTO {}

    @Schema(name = "EvidenceHeaderDTO")
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Header(
            @NonNull @Schema(allowableValues = "HEADER") String kind,
            @NonNull ProviderReference source,
            @Nullable String version,
            @Nullable Instant observedAt,
            @NonNull List<String> omissions,
            @Nullable ProviderReference base,
            @Nullable ProviderReference head,
            @NonNull List<ProviderReference> checks)
            implements EvidencePieceDTO {}

    @Schema(name = "EvidenceCommentDTO")
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Comment(
            @NonNull @Schema(allowableValues = "COMMENT") String kind,
            @NonNull ProviderReference source,
            @Nullable String version,
            @Nullable Instant observedAt,
            @NonNull List<String> omissions,
            @NonNull String text,
            @Nullable Instant sentAt)
            implements EvidencePieceDTO {}
}
