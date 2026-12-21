package de.tum.cit.aet.hephaestus.reviews.review;

import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;
import tools.jackson.databind.JsonNode;

/**
 * The composition record of a review: for each piece of its feedback, keyed by the piece's id, what the composer
 * recorded. The Mentor decodes a piece's record. {@code shown} tells whether today's routes show the review's content
 * ({@link TeamAudience#shown}).
 */
@NamedInterface(name = "review", propagate = false)
public record CompositionTrace(UUID id, @Nullable String itemVersion, boolean shown, JsonNode feedbackComposition) {
    public CompositionTrace {
        feedbackComposition = feedbackComposition.deepCopy();
    }

    @Override
    public JsonNode feedbackComposition() {
        return feedbackComposition.deepCopy();
    }

    /** The record of one piece, or a missing node when the review recorded none for it. */
    public JsonNode composition(UUID feedbackId) {
        return feedbackComposition.path(feedbackId.toString()).deepCopy();
    }
}
