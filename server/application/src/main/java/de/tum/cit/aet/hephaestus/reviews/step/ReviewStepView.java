package de.tum.cit.aet.hephaestus.reviews.step;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

/**
 * One try of a step, as a reader of the review learns of it.
 *
 * @param path the place of the step; in the review of a person's own work, a round of a loop has a number there and in the
 *     other paths
 * @param outputDigest null while there is no output, and in the review of a person's own work
 * @param startedAt null in the review of a person's own work
 * @param loopKey the readable key of the round; null when the step has none, and unless {@code content} is STORED
 * @param output the stored output, only of a single step that was asked for
 */
public record ReviewStepView(
        UUID id,
        UUID jobId,
        String path,
        @Nullable String parentPath,
        String name,
        ReviewStepKind kind,
        int tryNumber,
        int jobAttempt,
        UUID evidenceCopyId,
        String workflowDigest,
        @Nullable String outputDigest,
        List<String> dependsOn,
        State state,
        @Nullable ReviewStepReason reason,
        @Nullable Instant startedAt,
        @Nullable Instant endedAt,
        Content content,
        @Nullable String loopKey,
        @Nullable JsonNode output,
        @Nullable String error) {

    /** {@link ReviewStepStatus}, and what became of a try whose job was cancelled. */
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
        NONE,
        /** The review is about a person's own work, and staff do not read its contents. */
        HIDDEN
    }
}
