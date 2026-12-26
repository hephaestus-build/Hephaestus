package de.tum.cit.aet.hephaestus.mentor.context;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyKind;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.delivery.spi.NoteThreadState;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.reviews.spi.Currentness;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.work.evidence.CitationSide;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * One authorized history read. {@code publicationContext} names this exact response: preparation of a public piece
 * composed from it must send it back unchanged.
 */
@JsonInclude(JsonInclude.Include.ALWAYS)
public record PublicFeedbackSnapshot(
        Instant readAt, @Nullable String publicationContext, History history) {
    public record History(Item item, List<Entry> feedback) {
        public History {
            feedback = List.copyOf(feedback);
        }
    }

    /** The work the feedback is about, by the kind and the address that a reader compares with its own work. */
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record Item(String kind, @Nullable String url) {}

    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record Entry(
            UUID id,
            FeedbackDestination destination,
            FeedbackState state,
            Instant deliveredAt,
            @Nullable String itemVersion,
            @Nullable String body,
            boolean bodyUnavailable,
            Currentness currentness,
            boolean withdrawn,
            // The practices whose every note of this piece Hephaestus closed as fixed where it never reopens.
            List<String> closedPractices,
            List<Basis> basedOn,
            List<Copy> copies) {
        public Entry {
            closedPractices = List.copyOf(closedPractices);
            basedOn = List.copyOf(basedOn);
            copies = List.copyOf(copies);
            if (destination != FeedbackDestination.ON_WORK)
                throw new IllegalArgumentException("Public history requires ON_WORK");
        }
    }

    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record Basis(
            UUID resultId, String practiceSlug, @Nullable String practiceVersionId, ResultOutcome outcome) {}

    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record Copy(
            UUID id,
            FeedbackCopyKind kind,
            @Nullable String body,
            @Nullable String path,
            @Nullable Integer startLine,
            @Nullable Integer endLine,
            @Nullable CitationSide side,
            @Nullable String externalRef,
            @Nullable String externalUrl,
            Instant postedAt,
            FeedbackCopyState state,
            // Hephaestus closed this note's thread as fixed, and the provider never reopens it.
            boolean closedAsFixed,
            // The note's thread as the mirror of the provider last recorded it; null for a summary.
            @Nullable NoteThreadState threadState,
            // The problems this note cites, each with an identity, by practice; a summary cites none.
            List<Cite> cites) {
        public Copy {
            cites = List.copyOf(cites);
            if (state != FeedbackCopyState.POSTED && state != FeedbackCopyState.RETRACTED)
                throw new IllegalArgumentException("Public history requires a confirmed or retracted copy");
        }
    }

    /** One problem a note cites: its practice and the identity a comparison matches it by. */
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record Cite(String practiceSlug, String identity) {}
}
