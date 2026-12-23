package de.tum.cit.aet.hephaestus.operations.research.spi;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.With;
import org.jspecify.annotations.Nullable;

/**
 * The rows that the parts of one export return, with database identifiers. These identifiers never leave the server:
 * the export replaces every one of them with a per-export key. Each part adds the rows of its own module with the
 * redaction of its owner applied. Some rows and columns are only for the checks of the assembler, such as feedback
 * without its complete support, the slug of a practice that this release does not ship, and a review digest that does
 * not match. The file does not name them.
 *
 * @param bundled slug → the definition this release ships under that slug, from the bundled catalogue only
 */
@With
public record ResearchRows(
        List<ResultRow> results,
        List<ProblemRow> problems,
        List<ReviewRow> reviews,
        List<ReviewPracticeRow> reviewPractices,
        List<ItemRow> items,
        List<PracticeRow> practices,
        List<PracticeVersionRow> practiceVersions,
        List<FeedbackRow> feedback,
        List<BasisRow> basis,
        List<DecisionRow> decisions,
        List<ResponseRow> responses,
        Map<String, Standard> bundled) {

    /** The reason of a practice run when the stored one is not a code, or is one that staff do not read. */
    public static final String UNLISTED_CODE = "UNLISTED_CODE";

    /** The rows before the first part runs. */
    public static final ResearchRows NONE = new ResearchRows(
            List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
            List.of(), List.of(), Map.of());

    public ResearchRows {
        results = List.copyOf(results);
        problems = List.copyOf(problems);
        reviews = List.copyOf(reviews);
        reviewPractices = List.copyOf(reviewPractices);
        items = List.copyOf(items);
        practices = List.copyOf(practices);
        practiceVersions = List.copyOf(practiceVersions);
        feedback = List.copyOf(feedback);
        basis = List.copyOf(basis);
        decisions = List.copyOf(decisions);
        responses = List.copyOf(responses);
        bundled = Map.copyOf(bundled);
    }

    /**
     * {@code legacyCapture} is true for a migrated result: the capture contract was not established for it. Whatever
     * version or end marker it does retain is kept as retained, never cleared or invented.
     */
    public record ResultRow(
            UUID id,
            UUID reviewId,
            long practiceId,
            @Nullable Long practiceVersionId,
            long itemId,
            long developerId,
            String outcome,
            @Nullable String severity,
            short evidenceVersion,
            boolean legacyCapture,
            boolean itemVersionRecorded,
            boolean coverageRecorded,
            Instant recordedAt,
            @Nullable Instant endedAt,
            @Nullable String endReason,
            @Nullable String activeMark) {}

    public record ProblemRow(UUID id, UUID resultId, int position, String severity) {}

    public record ReviewRow(
            UUID id,
            String kind,
            String origin,
            String status,
            Instant orderedAt,
            @Nullable Instant completedAt) {}

    /** {@code reason} is a code that staff read on every review, {@link #UNLISTED_CODE}, or null. */
    public record ReviewPracticeRow(
            UUID reviewId,
            long practiceId,
            @Nullable Long practiceVersionId,
            String status,
            @Nullable String reason) {}

    public record ItemRow(long id, String kind) {}

    public record PracticeRow(long id, @Nullable String catalogSlug) {}

    public record PracticeVersionRow(long id, long practiceId, String reviewDigest) {}

    /** {@code stopReason} is the reason as the export names it, and null when this server does not know it. */
    public record FeedbackRow(
            UUID id,
            UUID reviewId,
            @Nullable Long itemId,
            long developerId,
            String destination,
            String state,
            @Nullable String stopReason,
            Instant createdAt,
            @Nullable Instant deliveredAt,
            @Nullable UUID replacesId) {}

    public record BasisRow(
            UUID feedbackId, UUID resultId, @Nullable UUID problemId, int ordinal) {}

    public record DecisionRow(UUID feedbackId, String action, Instant decidedAt) {}

    /** A disagreement carries no resolution: only the person sees it, and its existence too. */
    public record ResponseRow(
            UUID feedbackId,
            @Nullable String resolution,
            @Nullable String usefulness,
            Instant createdAt) {}

    /** The review digest and the public criteria of a definition that this release ships. */
    public record Standard(String reviewDigest, String criteria) {}
}
