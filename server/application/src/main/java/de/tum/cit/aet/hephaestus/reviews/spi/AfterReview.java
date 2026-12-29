package de.tum.cit.aet.hephaestus.reviews.spi;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiPredicate;
import java.util.function.Function;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

/** Writes feedback from the results a review has already saved. */
public interface AfterReview {
    int MAX_READERS = 100;

    /** Decides whether the completed measurements need a sandbox for feedback. */
    boolean wantsHandoff(Attempt attempt);

    /** Records when eligible feedback has no available model. The caller holds the review. */
    void modelUnavailable(long workspaceId, UUID reviewId);

    List<Reader> readers(Attempt attempt, Runnable requireAuthority);

    void check(Attempt attempt, UUID reader, JsonNode answer, Runnable requireAuthority);

    /** Holds the earlier feedback that a journal call is about to record. */
    boolean holdEarlierFeedback(long workspaceId, Collection<UUID> feedbackIds);

    /** The earlier feedback on the practice page or the work whose words this reader may still read. */
    Set<UUID> readableEarlierFeedback(long workspaceId, long accountId, Collection<UUID> feedbackIds);

    void store(
            Attempt attempt,
            Supplier<Submission> submission,
            BiPredicate<UUID, JsonNode> answered,
            Function<UUID, @Nullable String> failure,
            Runnable requireAuthority);

    record Attempt(UUID jobId, long workspaceId, int attempt, UUID runId) {}

    static UUID readerId(UUID review, long person, Place place) {
        return UUID.nameUUIDFromBytes((review + "/" + person + "/" + place).getBytes(StandardCharsets.UTF_8));
    }

    @Schema(name = "FeedbackPlace")
    enum Place {
        WORK,
        PAGE
    }

    @Schema(name = "FeedbackReader")
    record Reader(
            UUID id,
            String person,
            Place place,
            List<StoredResult> results,
            List<Said> said,

            @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable
            List<EarlierResult> earlier) {}

    @Schema(name = "FeedbackEarlierResult")
    record EarlierResult(
            UUID id,
            String practice,

            @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable
            String work,

            Instant at,
            String reason,
            List<Problem> problems) {}

    @Schema(name = "FeedbackSeenText")
    record Said(Instant at, String text) {}

    @Schema(name = "FeedbackPractice")
    record Practice(String key, String name, String text) {}

    @Schema(name = "FeedbackStoredResult")
    record StoredResult(
            UUID id,
            Practice practice,
            ResultOutcome outcome,
            String reason,
            List<Problem> problems,
            @Nullable Example example,

            @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable
            Boolean lineNotes) {}

    @Schema(name = "FeedbackStoredProblem")
    record Problem(String what, @Nullable String why, Severity severity, List<Evidence> evidence) {}

    @Schema(name = "FeedbackStoredEvidence")
    record Evidence(int index, @Nullable String path, int startLine, int endLine, String quote) {}

    @Schema(name = "FeedbackStoredExample")
    record Example(Evidence evidence, String note) {}

    @Schema(name = "FeedbackPiece")
    record Piece(
            UUID reader,

            @Schema(oneOf = {Nothing.class, WorkText.class, PageCards.class})
            JsonNode answer) {}

    sealed interface Submission permits Pieces, Failure {}

    @Schema(
            name = "FeedbackPieces",
            requiredProperties = {"pieces"})
    record Pieces(List<Piece> pieces) implements Submission {}

    @Schema(name = "FeedbackFailure")
    record Failure(String reason, String message, @Nullable String at) implements Submission {}

    @Schema(requiredProperties = {"failure"})
    record FailedSubmission(Failure failure) {}

    sealed interface Answer permits Nothing, WorkText, PageCards {}

    @Schema(
            name = "FeedbackNoText",
            requiredProperties = {"nothing"})
    record Nothing(boolean nothing) implements Answer {}

    @Schema(
            name = "FeedbackWorkText",
            requiredProperties = {"text", "results", "notes"})
    record WorkText(String text, List<UUID> results, List<Note> notes) implements Answer {}

    @Schema(name = "FeedbackLineNote")
    record Note(UUID result, int evidence, String text) {}

    @Schema(
            name = "FeedbackPageCards",
            requiredProperties = {"cards"})
    record PageCards(List<Card> cards) implements Answer {}

    @Schema(name = "FeedbackPageCard")
    record Card(
            String practice,
            String title,
            String text,
            @Nullable String nextStep,
            List<UUID> results) {}
}
