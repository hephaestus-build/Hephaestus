package de.tum.cit.aet.hephaestus.mentor.contract;

import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import java.time.Instant;

public interface CommentDeliveryChecks {
    boolean hasCommentDeliveryState(long workspaceId, FeedbackState state, Instant since, Instant until);
}
