package de.tum.cit.aet.hephaestus.operations.practices.research;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * Schema {@value #SCHEMA} version {@value #VERSION}: the file a research team receives. Every field is
 * one of:
 * <ul>
 *   <li>a closed vocabulary,</li>
 *   <li>a schema marker, an ordinal or the configured participant minimum,</li>
 *   <li>a UTC day,</li>
 *   <li>a per-export key, or</li>
 *   <li>public content shipped in the exporting release's bundled practice catalogue.</li>
 * </ul>
 * There is no participant-authored or model-written text, code, quote, citation, path, URL, commit
 * or source hash of a person's work, provider or database identifier, name, login or email.
 *
 * <p>ADR 0125 decisions 13 and 14 permit consented sequences, not figures about a review or a dataset.
 * A review can describe a single person. Even a label for why its figures are absent can reveal another
 * person's choice. The file names only participants with a result or feedback in it. The configured
 * {@code minimumParticipants} says which floor the release met.
 *
 * <p>A null is an honest "not recorded" or "withheld" and is always written out. It is never replaced
 * by a zero or an invented default.
 */
@JsonInclude(JsonInclude.Include.ALWAYS)
record ResearchDataset(
        String schema,
        int schemaVersion,
        String datasetId,
        String classification,
        String purpose,
        Research research,
        Window window,
        String cutoff,
        String useUntil,
        int minimumParticipants,
        List<String> limitations,
        List<Participant> participants,
        List<Standard> standards,
        List<Practice> practices,
        List<PracticeVersion> practiceVersions,
        List<Item> items,
        List<Review> reviews,
        List<Result> results,
        List<Problem> problems,
        List<Feedback> feedback) {

    static final String SCHEMA = "hephaestus.research-dataset";
    static final int VERSION = 3;
    static final String CLASSIFICATION = "PSEUDONYMOUS_PERSONAL_DATA";

    /** What the file deliberately does not contain or claim, so its absence is not read as "none happened". */
    static final List<String> LIMITATIONS = List.of(
            // Summaries, explanations, bodies, responses' comments, decision notes, mark reasons, evidence.
            "FREE_TEXT_EXCLUDED",
            // A Disagree reads as no resolution. Feedback that an answer or a personal setting held back reads as
            // NOT_SENT_AGAIN, as feedback that no person held back does. A practice that a personal setting held back
            // reads as ROLE_UNAVAILABLE.
            "DISAGREEMENTS_EXCLUDED",
            "REVIEW_FIGURES_AND_SUBJECTS_EXCLUDED",
            // evidenceVersion 0 was migrated: the capture contract was not established for it.
            "LEGACY_RESULTS_CAPTURE_CONTRACT_NOT_ESTABLISHED",
            // resultCoverageRecord marks a per-result capture record, not a population denominator.
            "RESULT_COVERAGE_IS_PER_RESULT_MARKER",
            // Standard content appears only where a version's review digest equals the exporting bundle's.
            "STANDARD_CONTENT_ONLY_FOR_EXPORTING_BUNDLE_MATCHES",
            // Keys are only stable inside this file; other values can still link files together.
            "KEYS_PER_EXPORT_NOT_ANONYMOUS",
            // A piece of feedback whose support lies partly outside the export is left out whole, and not counted.
            "FEEDBACK_WITHOUT_WHOLE_SUPPORT_OMITTED",
            // The file carries no totals for the whole dataset (ADR 0125 decision 14); count its rows.
            "NO_DATASET_TOTALS");

    @JsonInclude(JsonInclude.Include.ALWAYS)
    record Research(String organization, String noticeVersion) {}

    /** UTC days, {@code from} inclusive and {@code to} exclusive. */
    @JsonInclude(JsonInclude.Include.ALWAYS)
    record Window(String from, String to) {}

    @JsonInclude(JsonInclude.Include.ALWAYS)
    record Participant(String key) {}

    /**
     * A public curated standard as the exporting release ships it. {@code criteria} is the bundled
     * review criteria text. It is public catalogue content, never an instance's effective or custom
     * definition. Practice scripts are never included. {@code source} names where the text and digest
     * can be resolved.
     */
    @JsonInclude(JsonInclude.Include.ALWAYS)
    record Standard(String slug, String reviewDigest, String criteria, StandardSource source) {}

    @JsonInclude(JsonInclude.Include.ALWAYS)
    record StandardSource(
            String catalogResource,
            String releaseVersion,
            String releaseChannel,
            @Nullable String releaseCommit) {}

    /** {@code bundledSlug} only when the practice came from a slug the exporting bundle still carries. */
    @JsonInclude(JsonInclude.Include.ALWAYS)
    record Practice(String key, String origin, @Nullable String bundledSlug) {}

    /**
     * {@code reviewDefinition} is {@code MATCHES_EXPORTING_BUNDLE} when this version's review digest
     * equals the digest of the definition the exporting bundle ships under the practice's slug. Only
     * the review-relevant fields are digested: criteria, script, reads, reviewer, scope and scan. A
     * match therefore says nothing about name, description or guidance, which may have been changed.
     * Every other version is {@code NOT_MATCHED}. That covers custom versions and older shipped ones.
     * Their publicness is not inferred, and no digest or content is given.
     */
    @JsonInclude(JsonInclude.Include.ALWAYS)
    record PracticeVersion(
            String key,
            String practice,
            String reviewDefinition,
            @Nullable String standard) {}

    @JsonInclude(JsonInclude.Include.ALWAYS)
    record Item(String key, String kind) {}

    @JsonInclude(JsonInclude.Include.ALWAYS)
    record Review(
            String key,
            String kind,
            String origin,
            String status,
            String orderedDate,
            @Nullable String completedDate,
            List<ReviewPractice> practices) {}

    /**
     * One practice run of the review, as the review owner recorded it. {@code reason} is a recorded
     * code as staff read it, or {@code UNLISTED_CODE} when the stored value is not a code.
     */
    @JsonInclude(JsonInclude.Include.ALWAYS)
    record ReviewPractice(
            String practice,
            @Nullable String practiceVersion,
            String status,
            @Nullable String reason) {}

    /**
     * {@code proof} is one of:
     * <ul>
     *   <li>{@code LEGACY_CAPTURE_CONTRACT_NOT_ESTABLISHED}: evidenceVersion 0.</li>
     *   <li>{@code VERSION_IDENTITIES_RECORDED}: both the practice version and the item version are
     *       recorded.</li>
     *   <li>{@code VERSION_IDENTITIES_INCOMPLETE}: either one is missing.</li>
     * </ul>
     * Retained version and end markers are kept on legacy rows too. {@code currentness} {@code OPEN}
     * only means no end was recorded.
     */
    @JsonInclude(JsonInclude.Include.ALWAYS)
    record Result(
            String key,
            String participant,
            String review,
            String item,
            String practice,
            @Nullable String practiceVersion,
            boolean itemVersionRecorded,
            String outcome,
            @Nullable String severity,
            int evidenceVersion,
            String proof,
            String resultCoverageRecord,
            String currentness,
            String recordedDate,
            @Nullable String endedDate,
            @Nullable String endReason,
            @Nullable String mark) {}

    @JsonInclude(JsonInclude.Include.ALWAYS)
    record Problem(String key, String result, int position, String severity) {}

    /**
     * Present only when every basis reference is in this file. {@code basis} empty means none was
     * recorded, not that some was left out.
     */
    @JsonInclude(JsonInclude.Include.ALWAYS)
    record Feedback(
            String key,
            String participant,
            String review,
            @Nullable String item,
            String destination,
            String state,
            @Nullable String stopReason,
            String createdDate,
            @Nullable String deliveredDate,
            @Nullable String replaces,
            boolean replacesNotExported,
            List<Basis> basis,
            List<Decision> decisions,
            List<Response> responses) {}

    @JsonInclude(JsonInclude.Include.ALWAYS)
    record Basis(String result, @Nullable String problem) {}

    @JsonInclude(JsonInclude.Include.ALWAYS)
    record Decision(String action, String date) {}

    @JsonInclude(JsonInclude.Include.ALWAYS)
    record Response(@Nullable String resolution, @Nullable String usefulness, String date) {}
}
