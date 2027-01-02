package de.tum.cit.aet.hephaestus.reviews.runs;

import de.tum.cit.aet.hephaestus.reviews.review.model.ReviewCommand;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewRequest;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;
import tools.jackson.databind.JsonNode;

/**
 * The work version and comment answer that feedback of a review is delivered to. It keeps the stored comment answer
 * unparsed: delivery pins the item first, so a failed pin wins over an invalid command.
 */
@NamedInterface(name = "review", propagate = false)
public record DeliveryTarget(
        long itemId,
        @Nullable String itemVersion,
        @Nullable String baseVersion,
        ReviewOrigin origin,
        ReviewKind kind,
        JsonNode commentAnswer) {
    public DeliveryTarget {
        commentAnswer = commentAnswer.deepCopy();
    }

    @Override
    public JsonNode commentAnswer() {
        return commentAnswer.deepCopy();
    }

    /** The comment that the review answers. Throws {@link IllegalArgumentException} for an invalid command. */
    public Optional<ReviewRequest.CommentAnswer> command() {
        return ReviewCommand.parse(kind, origin, commentAnswer);
    }
}
