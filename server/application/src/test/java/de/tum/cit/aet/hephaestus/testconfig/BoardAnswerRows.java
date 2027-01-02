package de.tum.cit.aet.hephaestus.testconfig;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * The answer and the Finding of a review of a board, as its admission stores them: one Workflow with one question, whose
 * answer "no" one Finding explains. Both cite one element. The caller holds a transaction.
 */
public final class BoardAnswerRows {
    private BoardAnswerRows() {}

    /** The id of the answer that {@link #store} gives this review. */
    public static UUID answerOf(UUID review) {
        return id("answer", review);
    }

    /** The id of the version of the Finding that {@link #store} gives this review. */
    public static UUID findingVersionOf(UUID review) {
        return id("finding-version", review);
    }

    public static UUID findingOf(UUID review) {
        return id("finding", review);
    }

    private static UUID id(String what, UUID review) {
        return UUID.nameUUIDFromBytes((what + review).getBytes(StandardCharsets.UTF_8));
    }

    /** @param words what the answer, the Finding and both quotes say */
    public static void store(
            JdbcClient jdbc,
            long workspace,
            UUID review,
            long item,
            String version,
            String element,
            String words,
            Instant at) {
        AnswerRows.store(
                jdbc,
                workspace,
                review,
                item,
                version,
                new AnswerRows.Said(answerOf(review), findingOf(review), findingVersionOf(review), List.of()),
                "node",
                element,
                words,
                at);
    }
}
