package de.tum.cit.aet.hephaestus.operations.research.spi;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * The rows that the parts of one export return, with database identifiers. These identifiers never leave the server:
 * the export replaces every one of them with a per-export key. Each part adds the rows of its own module with the
 * redaction of its owner applied. Some rows and columns are only for the checks of the assembler, such as feedback
 * without its complete support, the slug of a practice that this release does not ship, and a review digest that does
 * not match. The file does not name them.
 */
public final class ResearchRows {

    private List<ResultRow> results = List.of();
    private List<ProblemRow> problems = List.of();
    private List<ReviewRow> reviews = List.of();
    private List<ReviewPracticeRow> reviewPractices = List.of();
    private List<ItemRow> items = List.of();
    private List<PracticeRow> practices = List.of();
    private List<PracticeVersionRow> practiceVersions = List.of();
    private List<FeedbackRow> feedback = List.of();
    private List<BasisRow> basis = List.of();
    private List<DecisionRow> decisions = List.of();
    private List<ResponseRow> responses = List.of();
    private Map<String, Standard> bundled = Map.of();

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

    /** {@code reason} is the code that a person on staff may see, or null. */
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

    public List<ResultRow> results() {
        return results;
    }

    public ResearchRows results(List<ResultRow> rows) {
        results = List.copyOf(rows);
        return this;
    }

    public List<ProblemRow> problems() {
        return problems;
    }

    public ResearchRows problems(List<ProblemRow> rows) {
        problems = List.copyOf(rows);
        return this;
    }

    public List<ReviewRow> reviews() {
        return reviews;
    }

    public ResearchRows reviews(List<ReviewRow> rows) {
        reviews = List.copyOf(rows);
        return this;
    }

    public List<ReviewPracticeRow> reviewPractices() {
        return reviewPractices;
    }

    public ResearchRows reviewPractices(List<ReviewPracticeRow> rows) {
        reviewPractices = List.copyOf(rows);
        return this;
    }

    public List<ItemRow> items() {
        return items;
    }

    public ResearchRows items(List<ItemRow> rows) {
        items = List.copyOf(rows);
        return this;
    }

    public List<PracticeRow> practices() {
        return practices;
    }

    public ResearchRows practices(List<PracticeRow> rows) {
        practices = List.copyOf(rows);
        return this;
    }

    public List<PracticeVersionRow> practiceVersions() {
        return practiceVersions;
    }

    public ResearchRows practiceVersions(List<PracticeVersionRow> rows) {
        practiceVersions = List.copyOf(rows);
        return this;
    }

    public List<FeedbackRow> feedback() {
        return feedback;
    }

    public ResearchRows feedback(List<FeedbackRow> rows) {
        feedback = List.copyOf(rows);
        return this;
    }

    public List<BasisRow> basis() {
        return basis;
    }

    public ResearchRows basis(List<BasisRow> rows) {
        basis = List.copyOf(rows);
        return this;
    }

    public List<DecisionRow> decisions() {
        return decisions;
    }

    public ResearchRows decisions(List<DecisionRow> rows) {
        decisions = List.copyOf(rows);
        return this;
    }

    public List<ResponseRow> responses() {
        return responses;
    }

    public ResearchRows responses(List<ResponseRow> rows) {
        responses = List.copyOf(rows);
        return this;
    }

    /** Slug → the definition this release ships under that slug, from the bundled catalogue only. */
    public Map<String, Standard> bundled() {
        return bundled;
    }

    public ResearchRows bundled(Map<String, Standard> standards) {
        bundled = Map.copyOf(standards);
        return this;
    }
}
