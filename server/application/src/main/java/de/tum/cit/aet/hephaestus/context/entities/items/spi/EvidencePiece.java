package de.tum.cit.aet.hephaestus.context.entities.items.spi;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.context.entities.items.evidence.CitationSide;
import io.swagger.v3.oas.annotations.media.DiscriminatorMapping;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/** One opened occurrence. The renderer treats every string as text. */
@Schema(
        oneOf = {
            EvidencePiece.Unavailable.class,
            EvidencePiece.Quote.class,
            EvidencePiece.Diff.class,
            EvidencePiece.Message.class,
            EvidencePiece.ReviewThread.class,
            EvidencePiece.Passage.class,
            EvidencePiece.Section.class,
            EvidencePiece.Header.class,
            EvidencePiece.Comment.class
        },
        discriminatorProperty = "kind",
        discriminatorMapping = {
            @DiscriminatorMapping(value = "UNAVAILABLE", schema = EvidencePiece.Unavailable.class),
            @DiscriminatorMapping(value = "QUOTE", schema = EvidencePiece.Quote.class),
            @DiscriminatorMapping(value = "DIFF", schema = EvidencePiece.Diff.class),
            @DiscriminatorMapping(value = "MESSAGE", schema = EvidencePiece.Message.class),
            @DiscriminatorMapping(value = "THREAD", schema = EvidencePiece.ReviewThread.class),
            @DiscriminatorMapping(value = "PASSAGE", schema = EvidencePiece.Passage.class),
            @DiscriminatorMapping(value = "SECTION", schema = EvidencePiece.Section.class),
            @DiscriminatorMapping(value = "HEADER", schema = EvidencePiece.Header.class),
            @DiscriminatorMapping(value = "COMMENT", schema = EvidencePiece.Comment.class)
        })
public sealed interface EvidencePiece {
    String kind();

    Unavailable UNAVAILABLE = new Unavailable("UNAVAILABLE");

    @Schema(name = "EvidenceTurnDTO")
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Turn(
            @NonNull ProviderReference message,
            @NonNull ProviderReference author,
            @NonNull String text,
            @Nullable Instant sentAt,
            @Nullable Boolean edited) {}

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
            String kind) implements EvidencePiece {}

    @Schema(name = "EvidenceQuoteDTO")
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Quote(
            @NonNull @Schema(allowableValues = "QUOTE") String kind,
            @NonNull String quote,
            @NonNull List<String> omissions)
            implements EvidencePiece {}

    @Schema(name = "EvidenceLineDTO")
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Line(
            @Nullable Integer oldLine,
            @Nullable Integer newLine,
            @NonNull String text,
            @Nullable String url) {}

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
            @Nullable String suggestion,
            @NonNull List<Line> lines,
            @Nullable ReviewThread thread,
            @Nullable String url)
            implements EvidencePiece {
        public Diff withThread(ReviewThread discussion) {
            return new Diff(
                    kind,
                    source,
                    version,
                    observedAt,
                    omissions,
                    path,
                    hunk,
                    side,
                    startLine,
                    endLine,
                    comment,
                    suggestion,
                    lines,
                    discussion,
                    url);
        }
    }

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
            implements EvidencePiece {}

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
            @Nullable Boolean resolved,
            @Nullable String path,
            @Nullable CitationSide side,
            @Nullable Integer line)
            implements EvidencePiece {}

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
            implements EvidencePiece {}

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
            implements EvidencePiece {}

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
            implements EvidencePiece {}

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
            implements EvidencePiece {}
}
