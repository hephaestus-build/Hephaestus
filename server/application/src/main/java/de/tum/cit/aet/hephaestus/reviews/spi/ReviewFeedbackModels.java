package de.tum.cit.aet.hephaestus.reviews.spi;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

/** The model that a review kept for feedback, independent of later assignments. */
public interface ReviewFeedbackModels {
    /** Reviews whose jobs run only programs and kept no model for feedback. */
    List<UUID> reviewsWithoutFeedbackModel(long workspaceId, Collection<UUID> reviews);
}
