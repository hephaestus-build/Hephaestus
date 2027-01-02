package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.response;

import de.tum.cit.aet.hephaestus.reviews.checks.feedback.dto.FeedbackResponseDTO;

/** The wire form of a stored response. Reviews own that type, because a result shows the response too. */
public final class FeedbackResponses {
    private FeedbackResponses() {}

    public static FeedbackResponseDTO dto(FeedbackResponse response) {
        return FeedbackResponseDTO.stored(
                response.getId(),
                response.getResolution(),
                response.getUsefulness(),
                response.getComment(),
                response.isAdminsMayRead(),
                response.getCreatedAt());
    }
}
