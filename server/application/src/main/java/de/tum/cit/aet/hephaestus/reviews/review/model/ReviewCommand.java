package de.tum.cit.aet.hephaestus.reviews.review.model;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewRequest;
import java.util.Optional;
import tools.jackson.databind.JsonNode;

/** Reads the comment answer that a review stores in its checks. A review row and a delivery target share it. */
public final class ReviewCommand {
    private ReviewCommand() {}

    /** Only the native comment id identifies a command for delivery. Earlier reviews have no such id. */
    public static Optional<ReviewRequest.CommentAnswer> parse(ReviewKind kind, ReviewOrigin origin, JsonNode stored) {
        var id = stored.path("commentId");
        if (id.isMissingNode()) return Optional.empty();
        if (kind != ReviewKind.ITEM
                || origin != ReviewOrigin.REQUEST
                || !id.isIntegralNumber()
                || !id.canConvertToLong()
                || id.longValue() <= 0) throw new IllegalArgumentException("Invalid review command");
        return Optional.of(new ReviewRequest.CommentAnswer(
                IntegrationKind.fromName(stored.path("kind").asString("")),
                id.longValue(),
                stored.path("thread").isString() ? stored.path("thread").asString() : null));
    }
}
