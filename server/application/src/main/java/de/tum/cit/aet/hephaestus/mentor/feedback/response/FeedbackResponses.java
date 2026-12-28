package de.tum.cit.aet.hephaestus.mentor.feedback.response;

import de.tum.cit.aet.hephaestus.reviews.feedback.dto.FeedbackResponseDTO;

/** The wire form of a stored response. Reviews own that type, because a result shows the response too. */
public final class FeedbackResponses {
    private FeedbackResponses() {}

    public static FeedbackResponseDTO dto(FeedbackResponse response) {
        return new FeedbackResponseDTO(
                response.getResolution(),
                response.getUsefulness(),
                response.getComment() == null ? response.getRatingNote() : response.getComment(),
                response.getCreatedAt(),
                response.getAnswerId(),
                response.getAnsweredAt(),
                response.getRatedAt(),
                response.getRatingNote());
    }
}
