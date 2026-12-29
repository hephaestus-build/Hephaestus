package de.tum.cit.aet.hephaestus.reviews.step;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

/**
 * A step, as a reader of the review learns of it.
 *
 * @param path the place of the step; a run and a round of a loop have a number there, counted over the steps of the review, and in
 *     the other paths
 * @param practice the practice that the step checks: a practice of its run whose key in the package is the loop key of the
 *     step; null for every other step
 * @param endedAt null while the step runs, and when its attempt ended before the step
 * @param loopKey the readable key of the round; null when the step has none, and unless {@code content} is STORED
 * @param output the stored output, only of a single step that was asked for
 */
public record ReviewStepView(
        UUID id,
        UUID jobId,
        String path,
        @Nullable String parentPath,
        String name,
        @Nullable String label,
        ReviewStepKind kind,
        @Nullable CheckedPractice practice,
        int jobAttempt,
        UUID evidenceCopyId,
        String workflowDigest,
        State state,
        @Nullable ReviewStepReason reason,
        Instant startedAt,
        @Nullable Instant endedAt,
        Content content,
        @Nullable String loopKey,
        @Nullable JsonNode output,
        @Nullable String error) {

    /** @param name the name in the version that the review used */
    public record CheckedPractice(String slug, String name) {}

    /** {@link ReviewStepStatus}, and what became of an open step whose attempt or job ended. */
    @Schema(name = "ReviewStepState")
    public enum State {
        RUNNING,
        SUCCEEDED,
        FAILED,
        INTERRUPTED,
        CANCELLED
    }

    public enum Content {
        STORED,
        /** The step had contents, and Hephaestus deleted them. */
        EXPIRED,
        /** The step stored none. */
        NONE
    }
}
